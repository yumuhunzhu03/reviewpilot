package com.yumu.reviewpilot.service;

import com.yumu.reviewpilot.domain.Finding;
import com.yumu.reviewpilot.domain.JobStatus;
import com.yumu.reviewpilot.domain.LlmCallLog;
import com.yumu.reviewpilot.domain.ReviewFile;
import com.yumu.reviewpilot.domain.ReviewJob;
import com.yumu.reviewpilot.domain.SourceType;
import com.yumu.reviewpilot.github.GitHubPullRequest;
import com.yumu.reviewpilot.github.GitHubPullRequestClient;
import com.yumu.reviewpilot.github.PullRequestRef;
import com.yumu.reviewpilot.repository.FindingRepository;
import com.yumu.reviewpilot.repository.LlmCallLogRepository;
import com.yumu.reviewpilot.repository.ReviewFileRepository;
import com.yumu.reviewpilot.repository.ReviewJobRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Comparator;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class ReviewJobService {

    private final ReviewJobRepository jobRepository;
    private final ReviewFileRepository fileRepository;
    private final FindingRepository findingRepository;
    private final LlmCallLogRepository llmCallLogRepository;
    private final GitHubPullRequestClient gitHubClient;
    private final ReviewJobProcessor processor;
    private final com.yumu.reviewpilot.config.SecurityProperties access;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final org.springframework.transaction.support.TransactionTemplate tx;
    private final com.yumu.reviewpilot.config.ReviewLimits limits;
    private final com.yumu.reviewpilot.llm.OpenAiCompatibleLlmReviewer reviewer;
    private final com.yumu.reviewpilot.diff.DiffParser parser;

    public ReviewJobService(ReviewJobRepository jobRepository,
                            ReviewFileRepository fileRepository,
                            FindingRepository findingRepository,
                            LlmCallLogRepository llmCallLogRepository,
                            GitHubPullRequestClient gitHubClient,
                            ReviewJobProcessor processor, com.yumu.reviewpilot.config.SecurityProperties access,org.springframework.jdbc.core.JdbcTemplate jdbc,org.springframework.transaction.PlatformTransactionManager manager,com.yumu.reviewpilot.config.ReviewLimits limits,com.yumu.reviewpilot.llm.OpenAiCompatibleLlmReviewer reviewer,com.yumu.reviewpilot.diff.DiffParser parser) {
        this.jobRepository = jobRepository;
        this.fileRepository = fileRepository;
        this.findingRepository = findingRepository;
        this.llmCallLogRepository = llmCallLogRepository;
        this.gitHubClient = gitHubClient;
        this.processor = processor;
        this.access = access;this.jdbc=jdbc;this.tx=new org.springframework.transaction.support.TransactionTemplate(manager);this.limits=limits;this.reviewer=reviewer;this.parser=parser;
    }

    public ReviewJob submitLocalDiff(String sourceRef,String diffText){return submitLocalDiff(sourceRef,diffText,false);}
    public ReviewJob submitLocalDiff(String sourceRef,String diffText,boolean useModel) {
        if(useModel&&(!access.allowsModel(null,true)||!reviewer.isConfigured()))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"Local model transfer must be independently enabled");
        String safe=validateDiff(diffText);
        String hash=sha256((useModel?"local-model:":"local:")+safe);
        ReviewJob saved=tx.execute(status->{
            lockSubmission();
            // Separate explicit model consent from rules-only jobs; legacy local
            // jobs cannot acquire model permission through idempotent reuse.
            ReviewJob existing=jobRepository.findByDiffHash(hash).orElseGet(()->useModel?null:jobRepository.findByDiffHash(sha256(diffText)).filter(x->x.getSourceType()==SourceType.LOCAL_DIFF&&!x.isLocalModelRequested()).orElse(null));
            if(existing!=null)return reuse(existing);
            ensureAdmission();
            ReviewJob job=new ReviewJob(SourceType.LOCAL_DIFF,sourceRef,hash,safe);
            if(useModel)job.requestLocalModel();
            return jobRepository.saveAndFlush(job);
        });
        processor.processAsync(saved.getId());
        return saved;
    }
    private String validateDiff(String diffText){
        if(diffText.getBytes(StandardCharsets.UTF_8).length>2_000_000)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE,"Diff exceeds byte limit");
        String safe=com.yumu.reviewpilot.config.SecretRedactor.redact(diffText);
        if(safe.getBytes(StandardCharsets.UTF_8).length>4_000_000)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE,"Redacted diff exceeds byte limit");
        parser.parse(safe);
        return safe;
    }

    public ReviewJob submitGitHubPullRequest(String pullRequestUrl){return submitGitHubPullRequest(pullRequestUrl,false);}
    public ReviewJob submitGitHubPullRequest(String pullRequestUrl,boolean automatic){
        PullRequestRef ref=PullRequestRef.parse(pullRequestUrl);
        access.requireAllowed(ref.repositoryFullName());
        GitHubPullRequest pr=gitHubClient.fetch(ref);
        if(automatic&&(!"open".equals(pr.state())||pr.draft()))return null;
        String safe=validateDiff(pr.diffText());
        String repo=pr.repositoryFullName().toLowerCase(java.util.Locale.ROOT);
        access.requireAllowed(repo);
        if(pr.headSha()==null||pr.headSha().isBlank()||pr.baseSha()==null||pr.baseSha().isBlank())
            throw new IllegalArgumentException("PR revision missing");
        String hash=sha256("pr:"+repo+":"+pr.number()+":"+pr.headSha()+":"+pr.baseSha());
        ReviewJob saved=tx.execute(status->{
            lockSubmission();
            ReviewJob existing=jobRepository.findByDiffHash(hash).orElseGet(()->jobRepository.findFirstByRepositoryFullNameIgnoreCaseAndPullRequestNumberAndHeadShaAndBaseShaOrderByCreatedAtDesc(repo,pr.number(),pr.headSha(),pr.baseSha()).orElse(null));
            if(existing!=null)return reuse(existing);ensureAdmission();return jobRepository.saveAndFlush(ReviewJob.githubPullRequest(repo,pr.number(),pr.url(),pr.title(),pr.headSha(),pr.baseSha(),hash,safe));
        });
        processor.processAsync(saved.getId());
        return saved;
    }

    private void lockSubmission(){jdbc.queryForObject("SELECT id FROM review_submit_lock WHERE id=1 FOR UPDATE",Integer.class);}
    private ReviewJob reuse(ReviewJob existing) {
        if(existing.getStatus()==JobStatus.FAILED&&!existing.isArchived()) {ensureActiveCapacity();existing.resetForRetry();return jobRepository.saveAndFlush(existing);}
        return existing;
    }

    @Transactional(readOnly = true)
    public ReviewJob getJob(UUID id) {
        ReviewJob job = jobRepository.findById(id).orElseThrow(() -> new ReviewJobNotFoundException(id));
        access.requireAllowed(job.getRepositoryFullName());
        return job;
    }

    @Transactional(readOnly = true)
    public List<ReviewFile> getFiles(UUID jobId) {
        return fileRepository.findByJobIdOrderByNewPathAscOldPathAsc(jobId);
    }

    @Transactional(readOnly = true)
    public List<Finding> getFindings(UUID jobId) {
        return findingRepository.findByJobId(jobId).stream()
                .sorted(Comparator
                        .comparingInt((Finding f) -> f.getSeverity().rank()).reversed()
                        .thenComparing(f -> f.getFilePath() == null ? "" : f.getFilePath())
                        .thenComparing(f -> f.getLineNumber() == null ? Integer.MAX_VALUE : f.getLineNumber())
                        .thenComparing(Finding::getRuleId))
                .toList();
    }

    @Transactional(readOnly = true)
    public LlmCallLog getLlmCallLog(UUID jobId) {
        return llmCallLogRepository.findFirstByJobIdOrderByCreatedAtDesc(jobId).orElse(null);
    }

    @Transactional(readOnly = true)
    public Page<com.yumu.reviewpilot.api.ReviewJobSummary> listJobs(Pageable requested) {
        if(requested.getPageNumber()>10000)throw new IllegalArgumentException("Page offset too large");
        var sort=requested.getSort().filter(item->java.util.Set.of("createdAt","updatedAt","id","status").contains(item.getProperty())).toList();
        if(sort.size()!=requested.getSort().stream().count())throw new IllegalArgumentException("Unsupported sort field");
        var ordering=org.springframework.data.domain.Sort.by(sort);
        if(ordering.isUnsorted())ordering=org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC,"createdAt");
        if(ordering.getOrderFor("id")==null)ordering=ordering.and(org.springframework.data.domain.Sort.by("id"));
        Pageable page=org.springframework.data.domain.PageRequest.of(requested.getPageNumber(),Math.min(100,requested.getPageSize()),ordering);
        return access.allowed().isEmpty()?jobRepository.findLocalSummaries(page):jobRepository.findVisibleSummaries(access.allowed(),page);
    }
    @Transactional
    public com.yumu.reviewpilot.api.ReviewJobResponse detail(UUID id){
        ReviewJob job=jobRepository.readJob(id).orElseThrow(()->new ReviewJobNotFoundException(id));
        access.requireAllowed(job.getRepositoryFullName());
        return com.yumu.reviewpilot.api.ReviewJobResponse.from(job,getFiles(id),getFindings(id),getLlmCallLog(id));
    }
    public ReviewJob retryModel(UUID id){
        ReviewJob saved=tx.execute(status->{
            lockSubmission();
            ReviewJob job=jobRepository.lockJob(id).orElseThrow(()->new ReviewJobNotFoundException(id));
            access.requireAllowed(job.getRepositoryFullName());
            if(job.isArchived()||!access.allowsModel(job.getRepositoryFullName(),job.isLocalModelRequested())||!reviewer.isConfigured())
                throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"Model retry is not approved or is disabled");
            LlmCallLog latest=getLlmCallLog(id);
            if(latest==null||latest.getStatus()!=com.yumu.reviewpilot.domain.LlmCallStatus.FAILED)throw new IllegalStateException("No failed model review to retry");
            if(java.util.EnumSet.of(com.yumu.reviewpilot.domain.WritebackStatus.QUEUED,com.yumu.reviewpilot.domain.WritebackStatus.SENDING,com.yumu.reviewpilot.domain.WritebackStatus.UNCERTAIN).contains(job.getWritebackStatus()))throw new IllegalStateException("Resolve pending write-back first");
            ensureActiveCapacity();job.resetPartial();return jobRepository.saveAndFlush(job);
        });
        processor.processAsync(id);return saved;
    }
    @Transactional
    public void archive(UUID id){
        ReviewJob job=jobRepository.lockJob(id).orElseThrow(()->new ReviewJobNotFoundException(id));
        access.requireAllowed(job.getRepositoryFullName());
        job.archive();findingRepository.deleteByJobId(id);fileRepository.deleteByJobId(id);
    }
    private void ensureActiveCapacity(){
        if(jobRepository.countByStatusIn(java.util.List.of(JobStatus.PENDING,JobStatus.RUNNING))>=limits.activeJobs)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,"Review queue is full");
    }
    private void ensureAdmission(){
        ensureActiveCapacity();
        if(jobRepository.countByArchivedFalse()>=limits.storedJobs||jobRepository.count()>=limits.totalIdentityRows)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,"Review storage limit reached; archive settled reviews");
    }

    static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }
}
