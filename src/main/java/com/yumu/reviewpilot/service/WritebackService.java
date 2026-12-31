package com.yumu.reviewpilot.service;

import com.yumu.reviewpilot.config.GitHubProperties;
import com.yumu.reviewpilot.domain.JobStatus;
import com.yumu.reviewpilot.domain.ReviewJob;
import com.yumu.reviewpilot.domain.SourceType;
import com.yumu.reviewpilot.domain.WritebackStatus;
import com.yumu.reviewpilot.github.GitHubPullRequestClient;
import com.yumu.reviewpilot.github.PullRequestRef;
import com.yumu.reviewpilot.repository.FindingRepository;
import com.yumu.reviewpilot.repository.LlmCallLogRepository;
import com.yumu.reviewpilot.repository.ReviewJobRepository;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the review report back to the pull request as a comment.
 * Write-back is dry-run by default: the Markdown preview is stored on the
 * job and nothing is posted until {@code REVIEWPILOT_WRITEBACK_ENABLED=true}
 * and a {@code GITHUB_TOKEN} with write access are configured. A job that
 * already posted its comment is never posted twice.
 */
@Service
public class WritebackService {

    private static final Logger log = LoggerFactory.getLogger(WritebackService.class);

    private final GitHubProperties properties;
    private final ReviewJobRepository jobRepository;
    private final FindingRepository findingRepository;
    private final LlmCallLogRepository llmCallLogRepository;
    private final GitHubPullRequestClient gitHubClient;
    private final ReportMarkdownRenderer renderer;
    private final com.yumu.reviewpilot.config.SecurityProperties access;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final org.springframework.transaction.support.TransactionTemplate tx;
    private final StoredSecretScrubber scrubber;
    @org.springframework.beans.factory.annotation.Value("${reviewpilot.github.auto-writeback-enabled:false}") private boolean autoEnabled;

    public WritebackService(GitHubProperties properties,
                            ReviewJobRepository jobRepository,
                            FindingRepository findingRepository,
                            LlmCallLogRepository llmCallLogRepository,
                            GitHubPullRequestClient gitHubClient,
                            ReportMarkdownRenderer renderer, com.yumu.reviewpilot.config.SecurityProperties access,org.springframework.jdbc.core.JdbcTemplate jdbc,org.springframework.transaction.PlatformTransactionManager manager,StoredSecretScrubber scrubber) {
        this.properties = properties;
        this.jobRepository = jobRepository;
        this.findingRepository = findingRepository;
        this.llmCallLogRepository = llmCallLogRepository;
        this.gitHubClient = gitHubClient;
        this.renderer = renderer; this.access=access;this.jdbc=jdbc;this.tx=new org.springframework.transaction.support.TransactionTemplate(manager);this.scrubber=scrubber;
    }

    public ReviewJob writeback(UUID id) {
        ReviewJob prepared=tx.execute(status->prepare(id,true));
        if(prepared.getWritebackStatus()==WritebackStatus.QUEUED) deliver(id);
        else if(prepared.getWritebackStatus()==WritebackStatus.UNCERTAIN) reconcile(id);
        return jobRepository.findById(id).orElseThrow();
    }

    // Called within the short review-completion transaction. The queue is committed
    // before any provider POST; dry-run preview is visible with COMPLETED.
    @Transactional
    public ReviewJob prepareAutomatic(UUID id) {return prepare(id,autoEnabled);}
    private ReviewJob prepare(UUID id,boolean allowSend) {
        ReviewJob job=jobRepository.lockJob(id).orElseThrow(()->new ReviewJobNotFoundException(id));
        access.requireAllowed(job.getRepositoryFullName());
        if(job.isArchived())throw new IllegalStateException("Archived review cannot be written back");
        if(job.getSourceType()!=SourceType.GITHUB_PR || job.getRepositoryFullName()==null || job.getPullRequestNumber()==null){job.markWritebackSkipped();return job;}
        if(job.getStatus()!=JobStatus.COMPLETED)throw new IllegalStateException("Review job is not completed yet");
        if(java.util.EnumSet.of(WritebackStatus.SENT,WritebackStatus.QUEUED,WritebackStatus.SENDING,WritebackStatus.UNCERTAIN).contains(job.getWritebackStatus()))return job;
        if(job.getWritebackStatus()==WritebackStatus.FAILED){job.markWritebackUncertain();return job;}
        String markdown=renderer.render(job,findingRepository.findByJobId(id),llmCallLogRepository.findFirstByJobIdOrderByCreatedAtDesc(id).orElse(null));
        if(!allowSend||!properties.writebackEnabled()||!properties.hasToken()){job.markWritebackDryRun(markdown);return job;}
        job.markWritebackQueued(markdown);
        int requeued=jdbc.update("UPDATE writeback_outbox SET state='QUEUED',updated_at=? WHERE job_key=? AND state='SKIPPED'",java.sql.Timestamp.from(java.time.Instant.now()),id.toString());
        if(requeued==0)jdbc.update("INSERT INTO writeback_outbox(job_key,state,updated_at) VALUES(?,?,?)",id.toString(),"QUEUED",java.sql.Timestamp.from(java.time.Instant.now()));
        return job;
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=1000)
    public void recover() {
        if(!scrubber.isReady())return;
        if(!properties.writebackEnabled()||!properties.hasToken())return;
        var ids=jdbc.queryForList("SELECT job_key FROM writeback_outbox WHERE state='QUEUED' ORDER BY updated_at LIMIT 1",String.class);
        for(String id:ids)deliver(UUID.fromString(id));
        // Crash after claim is ambiguous: never blindly repost.
        var stale=jdbc.queryForList("SELECT job_key FROM writeback_outbox WHERE state='SENDING' AND updated_at<? ORDER BY updated_at LIMIT 1",String.class,java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(300)));
        for(String id:stale)reconcile(UUID.fromString(id));
    }

    private void deliver(UUID id) {
        if(!properties.writebackEnabled()||!properties.hasToken())return;
        ReviewJob snapshot=tx.execute(status->{
            ReviewJob job=jobRepository.lockJob(id).orElseThrow();
            if(!access.allows(job.getRepositoryFullName())){job.markWritebackSkipped();jdbc.update("UPDATE writeback_outbox SET state='SKIPPED',updated_at=? WHERE job_key=? AND state='QUEUED'",java.sql.Timestamp.from(java.time.Instant.now()),id.toString());return null;}
            int changed=jdbc.update("UPDATE writeback_outbox SET state='SENDING',updated_at=? WHERE job_key=? AND state='QUEUED'",java.sql.Timestamp.from(java.time.Instant.now()),id.toString());
            if(changed!=1)return null;
            job.markWritebackSending();return job;
        });
        if(snapshot==null)return;
        try {
            if(!gitHubClient.matchesCurrentRevision(ref(snapshot),snapshot.getHeadSha(),snapshot.getBaseSha())){
                skipBeforeSend(id,"PR revision changed, closed, or draft; report retained locally");return;
            }
        }catch(RuntimeException checkFailed){skipBeforeSend(id,"Current PR revision could not be verified; no comment sent");return;}
        try {
            String url=gitHubClient.createPullRequestComment(ref(snapshot),snapshot.getCommentPreview());
            if(url==null||url.isBlank())throw new IllegalStateException("Comment identifier missing");
            finish(id,url);
        }catch(RuntimeException e){
            log.warn("Write-back outcome uncertain for job {}",id);
            finish(id,null);
        }
    }

    private void skipBeforeSend(UUID id,String reason){
        tx.executeWithoutResult(status->{
            ReviewJob job=jobRepository.lockJob(id).orElseThrow();
            if(job.getWritebackStatus()!=WritebackStatus.SENDING)return;
            job.markWritebackSkipped(reason);
            jdbc.update("UPDATE writeback_outbox SET state='SKIPPED',updated_at=? WHERE job_key=? AND state='SENDING'",java.sql.Timestamp.from(java.time.Instant.now()),id.toString());
        });
    }
    private void finish(UUID id,String url) {
        tx.executeWithoutResult(status->{
            ReviewJob job=jobRepository.lockJob(id).orElseThrow();
            if(job.getWritebackStatus()==WritebackStatus.SENT)return;
            if(url==null){job.markWritebackUncertain();jdbc.update("UPDATE writeback_outbox SET state='UNCERTAIN',updated_at=? WHERE job_key=?",java.sql.Timestamp.from(java.time.Instant.now()),id.toString());}
            else {job.markWritebackSent(url,job.getCommentPreview());jdbc.update("UPDATE writeback_outbox SET state='SENT',updated_at=? WHERE job_key=?",java.sql.Timestamp.from(java.time.Instant.now()),id.toString());}
        });
    }
    private void reconcile(UUID id) {
        ReviewJob job=jobRepository.findById(id).orElseThrow();
        if(!properties.writebackEnabled()||!properties.hasToken()||!access.allows(job.getRepositoryFullName()))return;
        // Search only comments written by this token's authenticated user.
        // No matching comment is NOT proof that the original POST failed.
        try {
            String marker="<!-- reviewpilot:job="+id+" head="+(job.getHeadSha()==null?"":job.getHeadSha())+" -->";
            var match=gitHubClient.findOwnComment(ref(job),marker);
            if(match.isPresent())finish(id,match.get());
            else finish(id,null);
        }catch(RuntimeException ignored){finish(id,null);}
    }
    private static PullRequestRef ref(ReviewJob job){String[] p=job.getRepositoryFullName().split("/",2);return new PullRequestRef(p[0],p[1],job.getPullRequestNumber());}

    private static String sanitize(String message) {
        if (message == null || message.isBlank()) {
            return "Write-back failed";
        }
        String singleLine = com.yumu.reviewpilot.config.SecretRedactor.redact(message).replaceAll("\\s+", " ").trim();
        return singleLine.length() <= 500 ? singleLine : singleLine.substring(0, 500);
    }
}
