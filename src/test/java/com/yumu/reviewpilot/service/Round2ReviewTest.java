package com.yumu.reviewpilot.service;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.yumu.reviewpilot.domain.*;
import com.yumu.reviewpilot.llm.*;
import com.yumu.reviewpilot.repository.ReviewJobRepository;
import com.yumu.reviewpilot.github.GitHubPullRequestClient;
import java.util.UUID;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(properties={"reviewpilot.security.local-model-enabled=true","reviewpilot.security.allowed-repositories=octo/a","reviewpilot.security.model-repositories=octo/a","reviewpilot.github.writeback-enabled=false"})
class Round2ReviewTest {
    @Autowired ReviewJobService service;
    @Autowired ReviewJobRepository jobs;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @MockitoBean OpenAiCompatibleLlmReviewer reviewer;
    @MockitoBean GitHubPullRequestClient github;

    static String diff(String value){return "diff --git a/A.java b/A.java\n--- a/A.java\n+++ b/A.java\n@@ -1 +1 @@\n-old\n+"+value+"\n";}
    static LlmReviewResult ok(){return new LlmReviewResult(List.of(),"mock","fixture",20,2,1,1,0);}
    private ReviewJob waitFor(UUID id,JobStatus expected)throws Exception{
        for(int i=0;i<200;i++){
            ReviewJob job=jobs.findById(id).orElseThrow();
            if(job.getStatus()==expected)return job;
            if(job.getStatus()==JobStatus.FAILED)throw new AssertionError(job.getErrorMessage());
            Thread.sleep(50);
        }
        throw new AssertionError("Review did not reach "+expected);
    }
    @Test void localConsentMustBeExplicitAndSeparateFromRulesJob()throws Exception{
        when(reviewer.isConfigured()).thenReturn(true);
        when(reviewer.review(any(),anyString())).thenReturn(ok());
        String code=diff("consent-fixture");
        var rules=service.submitLocalDiff("fixture",code);
        waitFor(rules.getId(),JobStatus.COMPLETED);
        assertThat(service.getLlmCallLog(rules.getId()).getStatus()).isEqualTo(LlmCallStatus.SKIPPED);
        verify(reviewer,never()).review(any(),anyString());
        var approved=service.submitLocalDiff("fixture",code,true);
        assertThat(approved.getId()).isNotEqualTo(rules.getId());
        waitFor(approved.getId(),JobStatus.COMPLETED);
        assertThat(service.getLlmCallLog(approved.getId()).getStatus()).isEqualTo(LlmCallStatus.SUCCEEDED);
        verify(reviewer).review(any(),eq("job-"+approved.getId()));
    }
    @Test void persistedLocalModelIntentDoesNotCallRevokedProvider()throws Exception{
        when(reviewer.isConfigured()).thenReturn(false);
        ReviewJob job=new ReviewJob(SourceType.LOCAL_DIFF,"fixture","r".repeat(64),diff("revoked-fixture"));
        job.requestLocalModel();UUID id=jobs.saveAndFlush(job).getId();
        waitFor(id,JobStatus.PARTIAL);
        verify(reviewer,never()).review(any(),anyString());
        assertThat(service.getLlmCallLog(id).getStatus()).isEqualTo(LlmCallStatus.FAILED);
    }
    @Test void busySlotDefersRatherThanFinishingRulesOnly()throws Exception{
        when(reviewer.isConfigured()).thenReturn(true);
        when(reviewer.review(any(),anyString())).thenThrow(new LlmSlotUnavailableException()).thenReturn(ok());
        UUID id=service.submitLocalDiff("fixture",diff("busy-slot-fixture"),true).getId();
        waitFor(id,JobStatus.COMPLETED);
        verify(reviewer,times(2)).review(any(),eq("job-"+id));
        assertThat(service.getLlmCallLog(id).getStatus()).isEqualTo(LlmCallStatus.SUCCEEDED);
    }
    @Test void modelFailurePartialAndExplicitRetryKeepsSameJobAndScope()throws Exception{
        when(reviewer.isConfigured()).thenReturn(true);
        when(reviewer.review(any(),anyString())).thenThrow(new LlmReviewException("synthetic failure",1)).thenReturn(ok());
        UUID id=service.submitLocalDiff("fixture",diff("// TODO retry-fixture"),true).getId();
        waitFor(id,JobStatus.PARTIAL);
        assertThat(service.getFindings(id)).isNotEmpty();
        assertThat(service.getLlmCallLog(id).getStatus()).isEqualTo(LlmCallStatus.FAILED);
        assertThat(service.submitLocalDiff("fixture",diff("// TODO retry-fixture"),true).getId()).isEqualTo(id);
        assertThat(jobs.findById(id).orElseThrow().getStatus()).isEqualTo(JobStatus.PARTIAL);
        service.retryModel(id);
        waitFor(id,JobStatus.COMPLETED);
        assertThat(service.getLlmCallLog(id).getStatus()).isEqualTo(LlmCallStatus.SUCCEEDED);
        verify(reviewer,times(2)).review(any(),eq("job-"+id));
    }
    @Test void unquotedSecretNeverReachesModelOrStoredDiffAndRulesCatchIt()throws Exception{
        String marker="SYNTHETIC"+"LOCAL"+"VALUE";
        when(reviewer.isConfigured()).thenReturn(true);
        when(reviewer.review(any(),anyString())).thenAnswer(inv->{
            com.yumu.reviewpilot.diff.ParsedDiff d=inv.getArgument(0);
            assertThat(d.files().getFirst().hunks().getFirst().lines().toString()).contains("REDACTED").doesNotContain(marker);
            return ok();
        });
        UUID id=service.submitLocalDiff("fixture",diff("export DB_PASSWORD="+marker),true).getId();
        waitFor(id,JobStatus.COMPLETED);
        String stored=jdbc.queryForObject("SELECT diff_text FROM review_job WHERE id=?",String.class,id);
        assertThat(stored).contains("REDACTED").doesNotContain(marker);
        assertThat(service.getFindings(id)).anySatisfy(f->{assertThat(f.getRuleId()).isEqualTo("secret-leak");assertThat(f.getEvidence()).doesNotContain(marker);});
    }
    @Test void capsRulesAndKeepsOmittedCount()throws Exception{
        StringBuilder d=new StringBuilder("diff --git a/L.java b/L.java\n--- a/L.java\n+++ b/L.java\n@@ -1 +1,521 @@\n old\n");
        for(int i=0;i<520;i++)d.append("+// TODO fixture ").append(i).append('\n');
        UUID id=service.submitLocalDiff("fixture",d.toString()).getId();
        var job=waitFor(id,JobStatus.COMPLETED);
        assertThat(service.getFindings(id)).hasSize(500);
        assertThat(job.getOmittedRuleFindings()).isGreaterThanOrEqualTo(20);
    }
}
