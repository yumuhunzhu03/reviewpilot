package com.yumu.reviewpilot.service;

import static org.assertj.core.api.Assertions.assertThat;
import java.sql.*;
import java.time.Instant;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import com.yumu.reviewpilot.domain.*;
import com.yumu.reviewpilot.github.GitHubPullRequestClient;
import com.yumu.reviewpilot.repository.ReviewJobRepository;

@EnabledIfEnvironmentVariable(named="RP_MYSQL_TEST",matches="true")
@SpringBootTest(properties={"reviewpilot.llm.enabled=false","reviewpilot.github.writeback-enabled=false","reviewpilot.github.auto-writeback-enabled=false","reviewpilot.budget.daily-tokens=100","reviewpilot.budget.task-tokens=75","reviewpilot.budget.daily-attempts=4","reviewpilot.budget.task-attempts=3"})
class MySqlMigrationIT {
    static final UUID FIXTURE=UUID.fromString("03000000-0000-0000-0000-000000000001");
    static final String MARKER="LOCAL"+"MYSQLMIGRATION12345";
    @DynamicPropertySource
    static void mysql(DynamicPropertyRegistry properties)throws Exception {
        String url=System.getenv("RP_MYSQL_JDBC_URL"),user=System.getenv("RP_MYSQL_USER"),password=System.getenv("RP_MYSQL_PASSWORD");
        if(url==null||!url.matches("jdbc:mysql://(?:127\\.0\\.0\\.1|localhost):[0-9]+/reviewpilot_test(?:\\?.*)?"))
            throw new IllegalArgumentException("Only an explicitly selected loopback reviewpilot_test database is permitted");
        // This suite migrates an isolated and initially empty schema from the previous release.
        try(Connection conn=DriverManager.getConnection(url,user,password);Statement s=conn.createStatement();ResultSet rs=s.executeQuery("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()")){
            rs.next();if(rs.getInt(1)!=0)throw new IllegalArgumentException("MySQL migration test requires a fresh empty scratch schema");
        }
        Flyway.configure().dataSource(url,user,password).locations("classpath:db/migration/mysql").target("5").load().migrate();
        try(Connection conn=DriverManager.getConnection(url,user,password);PreparedStatement s=conn.prepareStatement("INSERT INTO review_job(id,source_type,diff_hash,diff_text,status,created_at,updated_at,version) VALUES(UNHEX(REPLACE(?,'-','')),'LOCAL_DIFF',?,?, 'COMPLETED',NOW(6),NOW(6),0)")){
            s.setString(1,FIXTURE.toString());s.setString(2,"f".repeat(64));s.setString(3,"diff --git a/a.java b/a.java\n--- a/a.java\n+++ b/a.java\n@@ -1 +1 @@\n-old\n+export DB_PASSWORD="+MARKER+"\n");s.executeUpdate();
        }
        properties.add("spring.datasource.url",()->url);properties.add("spring.datasource.username",()->user);properties.add("spring.datasource.password",()->password);
        properties.add("spring.flyway.locations",()->"classpath:db/migration/mysql");
    }
    @Autowired ReviewJobRepository jobs;
    @Autowired ReviewJobService service;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @MockitoBean GitHubPullRequestClient github;
    @Test void migrationPreservesLegacyJobAndSupportsLargeUtf8Diff()throws Exception {
        assertThat(jobs.findById(FIXTURE)).isPresent();
        assertThat(jobs.findById(FIXTURE).orElseThrow().isLocalModelRequested()).isFalse();
        String legacy=jdbc.queryForObject("SELECT diff_text FROM review_job WHERE id=UNHEX(REPLACE(?,'-',''))",String.class,FIXTURE.toString());
        assertThat(legacy).contains("REDACTED-CREDENTIAL").doesNotContain(MARKER);
        StringBuilder diff=new StringBuilder("diff --git a/a.java b/a.java\n--- a/a.java\n+++ b/a.java\n@@ -1 +1,1201 @@\n old\n");
        for(int i=0;i<1200;i++)diff.append("+// ").append("验证".repeat(25)).append('\n');
        UUID job=service.submitLocalDiff("mysql-fixture",diff.toString()).getId();
        for(int i=0;i<200;i++){
            var j=jobs.findById(job).orElseThrow();
            if(j.getStatus()==JobStatus.COMPLETED)break;
            if(j.getStatus()==JobStatus.FAILED)throw new AssertionError(j.getErrorMessage());
            Thread.sleep(50);
        }
        assertThat(jobs.findById(job).orElseThrow().getStatus()).isEqualTo(JobStatus.COMPLETED);
        assertThat(jdbc.queryForObject("SELECT LENGTH(diff_text) FROM review_job WHERE id=UNHEX(REPLACE(?,'-',''))",Long.class,job.toString())).isGreaterThan(65535L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE success=1",Integer.class)).isGreaterThanOrEqualTo(12);
    }
    @Test void mysqlV12ConsistentProjectionAndArchivePreserveIdentity()throws Exception{
        UUID id=service.submitLocalDiff("fixture",Round2ReviewTest.diff("// TODO mysql round2")).getId();
        for(int i=0;i<200;i++){
            var j=jobs.findById(id).orElseThrow();
            if(j.getStatus()==JobStatus.COMPLETED)break;
            if(j.getStatus()==JobStatus.FAILED)throw new AssertionError(j.getErrorMessage());
            Thread.sleep(50);
        }
        assertThat(service.detail(id).findings()).isNotEmpty();
        assertThat(service.listJobs(org.springframework.data.domain.PageRequest.of(0,100)).getContent()).anySatisfy(row->assertThat(row.id()).isEqualTo(id));
        service.archive(id);
        assertThat(service.detail(id).archived()).isTrue();
        assertThat(service.detail(id).findings()).isEmpty();
        assertThat(service.submitLocalDiff("fixture",Round2ReviewTest.diff("// TODO mysql round2")).getId()).isEqualTo(id);
    }
    @Autowired com.yumu.reviewpilot.llm.LlmBudgetService budget;
    @Test void mysqlBudgetReservationsSerializeAcrossConcurrentTransactions()throws Exception{
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(8)){
            var calls=java.util.stream.IntStream.range(0,12).mapToObj(i->(java.util.concurrent.Callable<Boolean>)()->budget.reserve("mysql-fixture-scope",25)).toList();
            int accepted=0;for(var f:pool.invokeAll(calls))if(f.get())accepted++;
            assertThat(accepted).isEqualTo(3);
            assertThat(budget.reserve("mysql-fixture-second",25)).isTrue();
            assertThat(budget.reserve("mysql-fixture-third",1)).isFalse();
        }
        String slot=budget.enter();assertThat(slot).isNotNull();assertThat(budget.enter()).isNull();budget.leave(slot);
    }
}
