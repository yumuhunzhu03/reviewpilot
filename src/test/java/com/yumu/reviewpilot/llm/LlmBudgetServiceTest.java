package com.yumu.reviewpilot.llm;
import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import java.util.concurrent.Executors;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import java.util.List;
@SpringBootTest(properties={"reviewpilot.budget.daily-tokens=100", "reviewpilot.budget.task-tokens=75", "reviewpilot.budget.daily-attempts=4", "reviewpilot.budget.task-attempts=3"})
class LlmBudgetServiceTest {
 @Autowired LlmBudgetService budget;
 @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
 @Test void reservesAtomicallyAndRemembersAcrossScopes() throws Exception {
   try(var pool=Executors.newFixedThreadPool(8)){
     List<Callable<Boolean>> requests=IntStream.range(0,12).mapToObj(i->(Callable<Boolean>)()->budget.reserve("synthetic-job",25)).toList();
     int accepted=0;for(var future:pool.invokeAll(requests))if(future.get())accepted++;
     assertThat(accepted).isEqualTo(3);
     assertThat(budget.reserve("synthetic-job",25)).isFalse();
     assertThat(budget.reserve("synthetic-next-job",25)).isTrue();
     assertThat(budget.reserve("synthetic-third-job",1)).isFalse();
     assertThat(jdbc.queryForObject("SELECT reserved_tokens FROM llm_budget WHERE id=1",Long.class)).isEqualTo(100L);
   }
 }
 @Test void oneDatabaseSlotIsExclusiveAndReclaimable(){
   String first=budget.enter();assertThat(first).isNotNull();assertThat(budget.enter()).isNull();
   budget.leave(first);String second=budget.enter();assertThat(second).isNotNull();budget.leave(second);
 }
}
