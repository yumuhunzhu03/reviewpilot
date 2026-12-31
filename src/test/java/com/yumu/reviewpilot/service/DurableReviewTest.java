package com.yumu.reviewpilot.service;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.yumu.reviewpilot.domain.*;
import com.yumu.reviewpilot.github.*;
import com.yumu.reviewpilot.repository.*;
import java.util.*;
import java.time.*;
import java.util.concurrent.*;
@SpringBootTest(properties={"reviewpilot.security.allowed-repositories=octo/a,octo/b","reviewpilot.github.writeback-enabled=true","reviewpilot.github.auto-writeback-enabled=false","reviewpilot.github.token=synthetic-only","reviewpilot.llm.enabled=false"})
class DurableReviewTest{
 @Autowired ReviewJobService service;
 @Autowired ReviewJobRepository jobs;
 @Autowired WritebackService writeback;
 @Autowired org.springframework.transaction.PlatformTransactionManager manager;
 @MockitoBean GitHubPullRequestClient github;
 static final String DIFF="diff --git a/F.java b/F.java\n--- a/F.java\n+++ b/F.java\n@@ -1 +1 @@\n-old\n+new\n";
 private ReviewJob await(UUID id)throws Exception{
  for(int i=0;i<100;i++){ReviewJob j=jobs.findById(id).orElseThrow();if(j.getStatus()==JobStatus.COMPLETED)return j;if(j.getStatus()==JobStatus.FAILED)throw new AssertionError(j.getErrorMessage());Thread.sleep(50);}
  throw new AssertionError("No review completion");
 }
 @Test void prIdentityIncludesRepoPrAndBase() throws Exception{
  var base=new java.util.concurrent.atomic.AtomicReference<>("initial-base");
  when(github.fetch(any(PullRequestRef.class))).thenAnswer(inv->{PullRequestRef p=inv.getArgument(0);return new GitHubPullRequest(p.repositoryFullName(),p.number(),p.canonicalUrl(),"fixture","open","fixture-head",base.get(),DIFF);});
  List<UUID> ids=new ArrayList<>();
  ids.add(service.submitGitHubPullRequest("https://github.com/octo/a/pull/1").getId());
  try(var pool=Executors.newFixedThreadPool(6)){
   List<Callable<UUID>> calls=java.util.stream.IntStream.range(0,12).mapToObj(i->(Callable<UUID>)()->service.submitGitHubPullRequest("https://github.com/octo/b/pull/1").getId()).toList();
   var results=new HashSet<UUID>();for(var f:pool.invokeAll(calls))results.add(f.get());
   assertThat(results).hasSize(1);ids.addAll(results);
  }
  ids.add(service.submitGitHubPullRequest("https://github.com/octo/a/pull/2").getId());
  base.set("new-base");
  ids.add(service.submitGitHubPullRequest("https://github.com/octo/a/pull/1").getId());
  assertThat(new HashSet<>(ids)).hasSize(4);
  for(UUID id:ids)await(id);
 }
 @Test void recoversPersistedPendingAndExpiredClaim()throws Exception{
  ReviewJob a=jobs.saveAndFlush(new ReviewJob(SourceType.LOCAL_DIFF,"fixture","b".repeat(64),DIFF));
  ReviewJob b=jobs.saveAndFlush(new ReviewJob(SourceType.LOCAL_DIFF,"fixture","c".repeat(64),DIFF));
  new org.springframework.transaction.support.TransactionTemplate(manager).executeWithoutResult(s->jobs.claim(b.getId(),"dead-worker",Instant.now().minusSeconds(1000),Instant.now().minusSeconds(500)));
  await(a.getId());await(b.getId());
 }
 @Test void concurrentWritebackSendsAtMostOnceAndUncertainNeverReposts()throws Exception{
  ReviewJob job=ReviewJob.githubPullRequest("octo/a",99,"https://github.com/octo/a/pull/99","fixture","h","b","d".repeat(64),DIFF);
  job.markRunning();job.markCompleted();job=jobs.saveAndFlush(job);UUID id=job.getId();
  when(github.matchesCurrentRevision(any(),any(),any())).thenReturn(true);
  when(github.createPullRequestComment(any(),any())).thenAnswer(inv->{Thread.sleep(150);throw new GitHubApiException("synthetic timeout",0);});
  when(github.findOwnComment(any(),any())).thenReturn(Optional.empty());
  try(var pool=Executors.newFixedThreadPool(2)){var a=pool.submit(()->writeback.writeback(id));var b=pool.submit(()->writeback.writeback(id));a.get();b.get();}
  for(int i=0;i<100&&jobs.findById(id).orElseThrow().getWritebackStatus()!=WritebackStatus.UNCERTAIN;i++)Thread.sleep(25);
  assertThat(writeback.writeback(id).getWritebackStatus()).isEqualTo(WritebackStatus.UNCERTAIN);
  verify(github,times(1)).createPullRequestComment(any(),any());
 }
 @Test void obsoleteRevisionNeverPostsAndManualRetryChecksAgain()throws Exception{
  ReviewJob job=ReviewJob.githubPullRequest("octo/a",91,"https://github.com/octo/a/pull/91","fixture","old-head","old-base","a".repeat(64),DIFF);
  job.markRunning();job.markCompleted();UUID id=jobs.saveAndFlush(job).getId();
  when(github.matchesCurrentRevision(any(),any(),any())).thenReturn(false);
  assertThat(writeback.writeback(id).getWritebackStatus()).isEqualTo(WritebackStatus.SKIPPED);
  verify(github,never()).createPullRequestComment(any(),any());
  when(github.matchesCurrentRevision(any(),any(),any())).thenReturn(true);
  when(github.createPullRequestComment(any(),any())).thenReturn("https://github.com/octo/a/pull/91#issuecomment-fixture");
  assertThat(writeback.writeback(id).getWritebackStatus()).isEqualTo(WritebackStatus.SENT);
  verify(github,times(1)).createPullRequestComment(any(),any());
 }
 @Autowired StoredSecretScrubber scrubber;
 @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
 @Test void historicalMaskingRetainsJobAndDiffShape()throws Exception{
   ReviewJob job=jobs.saveAndFlush(new ReviewJob(SourceType.LOCAL_DIFF,"fixture","e".repeat(64),DIFF));await(job.getId());
   String secret="LOCAL"+"LEGACYMARKER123";
   String raw=DIFF.replace("+new","+export DB_PASSWORD="+secret);
   jdbc.update("UPDATE review_job SET diff_text=? WHERE id=?",raw,job.getId());
   scrubber.run(null);
   String stored=jdbc.queryForObject("SELECT diff_text FROM review_job WHERE id=?",String.class,job.getId());
   assertThat(stored).contains("@@ -1 +1 @@","REDACTED-CREDENTIAL").doesNotContain(secret);
   assertThat(new com.yumu.reviewpilot.diff.DiffParser().parse(stored).files()).hasSize(1);
 }
}
