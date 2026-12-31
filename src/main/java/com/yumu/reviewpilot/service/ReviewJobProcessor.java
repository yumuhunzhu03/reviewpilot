package com.yumu.reviewpilot.service;

import com.yumu.reviewpilot.diff.DiffParser;
import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.domain.Finding;
import com.yumu.reviewpilot.domain.FindingSource;
import com.yumu.reviewpilot.domain.LlmCallLog;
import com.yumu.reviewpilot.domain.LlmCallStatus;
import com.yumu.reviewpilot.domain.ReviewFile;
import com.yumu.reviewpilot.domain.ReviewJob;
import com.yumu.reviewpilot.llm.LlmReviewException;
import com.yumu.reviewpilot.llm.LlmReviewResult;
import com.yumu.reviewpilot.llm.OpenAiCompatibleLlmReviewer;
import com.yumu.reviewpilot.repository.FindingRepository;
import com.yumu.reviewpilot.repository.LlmCallLogRepository;
import com.yumu.reviewpilot.repository.ReviewFileRepository;
import com.yumu.reviewpilot.repository.ReviewJobRepository;
import com.yumu.reviewpilot.rule.FindingDraft;
import com.yumu.reviewpilot.rule.RuleEngine;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReviewJobProcessor {

    private static final Logger log = LoggerFactory.getLogger(ReviewJobProcessor.class);

    private final ReviewJobRepository jobRepository;
    private final ReviewFileRepository fileRepository;
    private final FindingRepository findingRepository;
    private final LlmCallLogRepository llmCallLogRepository;
    private final DiffParser diffParser;
    private final RuleEngine ruleEngine;
    private final OpenAiCompatibleLlmReviewer llmReviewer;
    private final WritebackService writebackService;
    private final com.yumu.reviewpilot.config.SecurityProperties access;
    private final java.util.concurrent.Executor executor;
    private final org.springframework.transaction.support.TransactionTemplate tx;
    private final StoredSecretScrubber scrubber;

    public ReviewJobProcessor(ReviewJobRepository jobRepository,
                              ReviewFileRepository fileRepository,
                              FindingRepository findingRepository,
                              LlmCallLogRepository llmCallLogRepository,
                              DiffParser diffParser,
                              RuleEngine ruleEngine,
                              OpenAiCompatibleLlmReviewer llmReviewer,
                              WritebackService writebackService, com.yumu.reviewpilot.config.SecurityProperties access,@org.springframework.beans.factory.annotation.Qualifier("reviewTaskExecutor") java.util.concurrent.Executor executor,org.springframework.transaction.PlatformTransactionManager manager,StoredSecretScrubber scrubber) {
        this.jobRepository = jobRepository;
        this.fileRepository = fileRepository;
        this.findingRepository = findingRepository;
        this.llmCallLogRepository = llmCallLogRepository;
        this.diffParser = diffParser;
        this.ruleEngine = ruleEngine;
        this.llmReviewer = llmReviewer;
        this.writebackService = writebackService;this.access=access;this.executor=executor;this.tx=new org.springframework.transaction.support.TransactionTemplate(manager);this.scrubber=scrubber;
    }

    private final java.util.Set<UUID> dispatched=java.util.concurrent.ConcurrentHashMap.newKeySet();
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=500)
    public void recover() {
        if(!scrubber.isReady())return;
        for(UUID id:jobRepository.recoverable(java.time.Instant.now(),org.springframework.data.domain.PageRequest.of(0,20))) processAsync(id);
    }
    public void processAsync(UUID id) {
        if(dispatched.size()>=4 || !dispatched.add(id))return;
        try {executor.execute(()->{try{process(id);}finally{dispatched.remove(id);}});}
        catch(java.util.concurrent.RejectedExecutionException e){dispatched.remove(id);}
    }
    public void process(UUID id) {
        String owner=UUID.randomUUID().toString();
        var now=java.time.Instant.now();
        if(tx.execute(status->jobRepository.claim(id,owner,now,now.plusSeconds(3600)))!=1)return;
        try {
            // No DB transaction or connection held during model calls.
            ReviewJob snapshot=jobRepository.findById(id).orElseThrow();
            access.requireAllowed(snapshot.getRepositoryFullName());
            ParsedDiff parsed=diffParser.parse(snapshot.getDiffText());
            List<FindingDraft> allRules=ruleEngine.review(parsed);
            List<FindingDraft> rules=allRules.stream().limit(com.yumu.reviewpilot.config.ReviewLimits.RULE_FINDINGS).toList();
            List<Finding> findings=new ArrayList<>(rules.stream().map(draft->toFinding(snapshot,draft,FindingSource.RULE)).toList());
            LlmCallLog call=runLlmStage(snapshot,parsed,rules,findings);
            Boolean completed=tx.execute(status->{
                ReviewJob job=jobRepository.lockJob(id).orElseThrow();
                if(!job.ownsLease(owner))return false;
                fileRepository.deleteByJobId(id);
                fileRepository.saveAll(parsed.files().stream().map(file->new ReviewFile(job,file.oldPath(),file.newPath(),file.changeType(),file.additions(),file.deletions(),file.hunks().size(),file.binary())).toList());
                llmCallLogRepository.save(call);
                findingRepository.deleteByJobId(id);
                findingRepository.saveAll(findings);
                job.setOmittedRuleFindings(allRules.size()-rules.size());
                if(call.getStatus()==LlmCallStatus.FAILED)job.markPartial("Model review failed; rules report only. Retry explicitly when capacity/budget is available.");
                else job.markCompleted();
                job.clearLease();
                if(job.getStatus()==com.yumu.reviewpilot.domain.JobStatus.COMPLETED)writebackService.prepareAutomatic(id);
                return true;
            });
            // Outbox dispatcher sends only after transaction commits.
        } catch(com.yumu.reviewpilot.llm.LlmSlotUnavailableException busy) {
            tx.executeWithoutResult(status->{
                ReviewJob job=jobRepository.lockJob(id).orElseThrow();
                if(job.ownsLease(owner))job.defer(java.time.Instant.now().plusSeconds(2));
            });
        } catch(RuntimeException ex) {
            log.warn("Review job {} failed: {}",id,sanitize(ex.getMessage()));
            tx.executeWithoutResult(status->{
                ReviewJob job=jobRepository.lockJob(id).orElseThrow();
                if(job.ownsLease(owner)){job.markFailed(sanitize(ex.getMessage()));job.clearLease();}
            });
        }
    }

    /**
     * Runs the LLM stage and appends its findings. LLM failures degrade
     * gracefully: the job still completes with the deterministic rule
     * findings, and the failure is recorded in the call log.
     */
    private LlmCallLog runLlmStage(ReviewJob job, ParsedDiff parsed,
                                   List<FindingDraft> ruleFindings, List<Finding> findings) {
        if (!llmReviewer.isConfigured() || !access.allowsModel(job.getRepositoryFullName(),job.isLocalModelRequested())) {
            if(job.isLocalModelRequested())return new LlmCallLog(job,LlmCallStatus.FAILED,llmReviewer.model(),llmReviewer.promptVersion(),null,null,null,0,0,"Local model transfer disabled or consent revoked before execution");
            return new LlmCallLog(job, LlmCallStatus.SKIPPED, llmReviewer.model(),
                    llmReviewer.promptVersion(), null, null, null, 0, 0,
                    "LLM disabled or repository not approved for model transfer");
        }
        try {
            LlmReviewResult result = llmReviewer.review(parsed,"job-"+job.getId());
            int merged=0;
            for(FindingDraft draft:result.findings()){
                if(com.yumu.reviewpilot.rule.FindingMerge.coveredByRule(ruleFindings,draft)){merged++;continue;}
                findings.add(toFinding(job,draft,FindingSource.LLM));
            }
            LlmCallLog call=new LlmCallLog(job,LlmCallStatus.SUCCEEDED,result.model(),result.promptVersion(),result.promptTokens(),result.completionTokens(),result.latencyMs(),result.attempts(),result.droppedFindings()+merged,null);
            call.breakdown(result.invalidFindings(),result.duplicateFindings(),result.cappedFindings(),merged);
            return call;
        } catch (com.yumu.reviewpilot.llm.LlmSlotUnavailableException busy) { throw busy; } catch (LlmReviewException ex) {
            log.warn("LLM review failed for job {}: {}", job.getId(), sanitize(ex.getMessage()));
            return new LlmCallLog(job, LlmCallStatus.FAILED, llmReviewer.model(),
                    llmReviewer.promptVersion(), null, null, null,
                    ex.attempts(), 0, sanitize(ex.getMessage()));
        }
    }

    private static Finding toFinding(ReviewJob job, FindingDraft draft, FindingSource source) {
        return new Finding(
                job,
                draft.ruleId(),
                source,
                draft.severity(),
                draft.filePath(),
                draft.lineNumber(),
                draft.title(),
                draft.message(),
                draft.evidence(),
                draft.suggestion());
    }

    private static String sanitize(String message) {
        if (message == null || message.isBlank()) {
            return "Review processing failed";
        }
        String singleLine = com.yumu.reviewpilot.config.SecretRedactor.redact(message).replaceAll("\\s+", " ").trim();
        return singleLine.length() <= 500 ? singleLine : singleLine.substring(0, 500);
    }
}
