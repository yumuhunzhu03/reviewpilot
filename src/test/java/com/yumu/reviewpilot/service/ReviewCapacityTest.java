package com.yumu.reviewpilot.service;
import static org.assertj.core.api.Assertions.*;
import com.yumu.reviewpilot.domain.*;
import com.yumu.reviewpilot.repository.ReviewJobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.server.ResponseStatusException;
@SpringBootTest(properties={"reviewpilot.limits.active=1","reviewpilot.limits.stored=2","reviewpilot.llm.enabled=false"})
class ReviewCapacityTest {
 @Autowired ReviewJobService service;
 @Autowired ReviewJobRepository jobs;
 @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
 @Test void rejectsStorageOverflowButArchivePreservesIdentityAndFreesCapacity()throws Exception{
  ReviewJob a=finished("a"), b=finished("b");
  assertThatThrownBy(()->service.submitLocalDiff("fixture",Round2ReviewTest.diff("capacity")))
     .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(429));
  service.archive(a.getId());
  assertThat(jobs.findById(a.getId()).orElseThrow().isArchived()).isTrue();
  assertThat(jdbc.queryForObject("SELECT diff_text FROM review_job WHERE id=?",String.class,a.getId())).isEmpty();
  var newJob=service.submitLocalDiff("fixture",Round2ReviewTest.diff("capacity"));
  assertThat(newJob.getId()).isNotEqualTo(a.getId());
  assertThat(jobs.findById(b.getId())).isPresent();
 }
 @Autowired org.springframework.transaction.PlatformTransactionManager manager;
 @Test void activeQueueLimitRejectsNewReviewBeforeStoring()throws Exception{
   var tx=new org.springframework.transaction.support.TransactionTemplate(manager);
   var id=tx.execute(status->{
      var job=jobs.saveAndFlush(new ReviewJob(SourceType.LOCAL_DIFF,"fixture","z".repeat(64),Round2ReviewTest.diff("leased-fixture")));
      var now=java.time.Instant.now();
      jobs.claim(job.getId(),"test-worker",now,now.plusSeconds(600));return job.getId();
   });
   try{
      assertThatThrownBy(()->service.submitLocalDiff("fixture",Round2ReviewTest.diff("queue-overflow")))
         .isInstanceOfSatisfying(ResponseStatusException.class,e->{assertThat(e.getStatusCode().value()).isEqualTo(429);assertThat(e.getReason()).contains("queue");});
   }finally{jobs.deleteById(id);}
 }
 @Test void rejectsOversizeDiffBeforeQueueAdmission(){
  StringBuilder d=new StringBuilder("diff --git a/A.java b/A.java\n--- a/A.java\n+++ b/A.java\n@@ -0,0 +1,20001 @@\n");
  for(int i=0;i<20001;i++)d.append("+x\n");
  assertThatThrownBy(()->service.submitLocalDiff("fixture",d.toString())).isInstanceOf(com.yumu.reviewpilot.diff.DiffLimitException.class);
 }
 private ReviewJob finished(String mark){
  var job=new ReviewJob(SourceType.LOCAL_DIFF,"fixture",mark.repeat(64),Round2ReviewTest.diff(mark));
  job.markRunning();job.markCompleted();return jobs.saveAndFlush(job);
 }
}
