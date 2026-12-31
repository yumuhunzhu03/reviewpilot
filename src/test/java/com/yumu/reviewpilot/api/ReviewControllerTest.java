package com.yumu.reviewpilot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;


import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.yumu.reviewpilot.github.GitHubPullRequest;
import com.yumu.reviewpilot.github.GitHubPullRequestClient;
import com.yumu.reviewpilot.github.PullRequestRef;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class ReviewControllerTest {

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder get(String p) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(p).header("Authorization","Bearer fixture-admin-only-token-12345");
    }
    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder post(String p) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(p).header("Authorization","Bearer fixture-admin-only-token-12345");
    }
    private static final String DIFF = """
            diff --git a/src/A.java b/src/A.java
            --- a/src/A.java
            +++ b/src/A.java
            @@ -1 +1 @@
            -class A {}
            +class A { int x; }
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private GitHubPullRequestClient gitHubClient;

    @Test
    void requiresTokenAndReadTokenCannotWriteOrEvaluate() throws Exception {
        var get=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/reviews");
        mockMvc.perform(get).andExpect(status().isUnauthorized());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/reviews/local-diff")
            .header("Authorization","Bearer fixture-read-only-token-12345").contentType(MediaType.APPLICATION_JSON)
            .content("{\"diffText\":\"x\"}")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/evaluations/run").contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"LLM\"}")).andExpect(status().isForbidden());
    }

    @Test
    void deniesUnapprovedRepositoryBeforeFetch() throws Exception {
        mockMvc.perform(post("/api/reviews/github-pr").contentType(MediaType.APPLICATION_JSON)
                .content("{\"pullRequestUrl\":\"https://github.com/other/private/pull/13\"}")).andExpect(status().isForbidden());
        org.mockito.Mockito.verifyNoInteractions(gitHubClient);
    }

    @Test
    void mixedSecretAndTodoNeverLeaksToDatabaseOrReport() throws Exception {
        String marker="LOCAL"+"AUDITMARKER123";
        String diff="diff --git a/src/Mix.java b/src/Mix.java\n--- a/src/Mix.java\n+++ b/src/Mix.java\n@@ -1 +1,2 @@\n class Mix {}\n+String password = \""+marker+"\"; // TODO sample\n";
        String id=submit(diff);
        JsonNode job=awaitCompleted(id);
        assertThat(job.path("findings").toString()).contains("secret-leak","todo-residue").doesNotContain(marker);
    }
    @Test
    void submitsDiffAndCompletesParsing() throws Exception {
        String id = submit(DIFF);

        JsonNode job = awaitCompleted(id);
        assertThat(job.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(job.get("files")).hasSize(1);
        assertThat(job.get("files").get(0).get("newPath").asText()).isEqualTo("src/A.java");
        assertThat(job.get("files").get(0).get("additions").asInt()).isEqualTo(1);
    }

    @Test
    void reportContainsRuleFindingsWithRedactedEvidence() throws Exception {
        String diff = """
                diff --git a/src/App.java b/src/App.java
                --- a/src/App.java
                +++ b/src/App.java
                @@ -1 +1,3 @@
                 class App {}
                +String apiKey = "sk-live-1234567890abcdef";
                +// TODO: remove this
                """;
        String id = submit(diff);

        JsonNode job = awaitCompleted(id);

        assertThat(job.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(job.get("findings").toString()).contains("secret-leak");
        assertThat(job.get("findings").toString()).contains("todo-residue");
        assertThat(job.get("findings").toString()).doesNotContain("sk-live-1234567890abcdef");
        assertThat(job.get("findingCounts").get("CRITICAL").asLong()).isEqualTo(1);
        assertThat(job.get("llm").get("status").asText()).isEqualTo("SKIPPED");
    }

    @Test
    void submitsGitHubPullRequestAndIsIdempotentPerHeadSha() throws Exception {
        String diff = """
                diff --git a/src/Pr.java b/src/Pr.java
                --- a/src/Pr.java
                +++ b/src/Pr.java
                @@ -1 +1,2 @@
                 class Pr {}
                +// TODO: finish this
                """;
        when(gitHubClient.fetch(any(PullRequestRef.class))).thenReturn(new GitHubPullRequest(
                "octo/demo", 42, "https://github.com/octo/demo/pull/42",
                "Demo PR", "open", "headsha123", "basesha456", diff));

        String body = objectMapper.writeValueAsString(
                Map.of("pullRequestUrl", "https://github.com/octo/demo/pull/42"));
        MvcResult first = mockMvc.perform(post("/api/reviews/github-pr")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn();
        String id = objectMapper.readTree(first.getResponse().getContentAsString()).get("id").asText();

        JsonNode job = awaitCompleted(id);
        assertThat(job.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(job.get("sourceType").asText()).isEqualTo("GITHUB_PR");
        assertThat(job.get("repositoryFullName").asText()).isEqualTo("octo/demo");
        assertThat(job.get("pullRequestNumber").asInt()).isEqualTo(42);
        assertThat(job.get("headSha").asText()).isEqualTo("headsha123");
        assertThat(job.get("findings").toString()).contains("todo-residue");

        MvcResult second = mockMvc.perform(post("/api/reviews/github-pr")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn();
        String secondId = objectMapper.readTree(second.getResponse().getContentAsString()).get("id").asText();
        assertThat(secondId).isEqualTo(id);
    }

    @Test
    void rejectsInvalidPullRequestUrl() throws Exception {
        String body = objectMapper.writeValueAsString(
                Map.of("pullRequestUrl", "https://example.com/o/r/pull/1"));
        mockMvc.perform(post("/api/reviews/github-pr")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
    }

    private String sign(String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("test-webhook-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void webhookTriggersReviewWithDryRunWritebackAndDeliveryIdempotency() throws Exception {
        String diff = """
                diff --git a/src/Hook.java b/src/Hook.java
                --- a/src/Hook.java
                +++ b/src/Hook.java
                @@ -1 +1,2 @@
                 class Hook {}
                +// FIXME: handle errors
                """;
        when(gitHubClient.fetch(any(PullRequestRef.class))).thenReturn(new GitHubPullRequest(
                "octo/hooked", 43, "https://github.com/octo/hooked/pull/43",
                "Hooked PR", "open", "hookhead123", "hookbase456", diff));

        String payload = "{\"action\":\"opened\",\"repository\":{\"full_name\":\"octo/hooked\"},"
                + "\"pull_request\":{\"number\":43,\"draft\":false}}";
        String deliveryId = UUID.randomUUID().toString();

        MvcResult accepted = mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-GitHub-Delivery", deliveryId)
                        .header("X-Hub-Signature-256", sign(payload))
                        .content(payload))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("accepted"))
                .andReturn();
        String jobId=null;
        for(int tries=0;tries<100;tries++){
            JsonNode d=objectMapper.readTree(mockMvc.perform(get("/api/webhooks/github/deliveries/"+deliveryId)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            if(d.hasNonNull("jobId")){jobId=d.path("jobId").asText();break;}
            Thread.sleep(50);
        }
        assertThat(jobId).isNotNull();

        JsonNode job = awaitCompleted(jobId);
        assertThat(job.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(job.get("writebackStatus").asText()).isEqualTo("DRY_RUN");
        assertThat(job.get("commentPreview").asText()).contains("ReviewPilot report");
        assertThat(job.get("commentPreview").asText()).contains("FIXME");

        mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-GitHub-Delivery", deliveryId)
                        .header("X-Hub-Signature-256", sign(payload))
                        .content(payload))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("duplicate"))
                .andExpect(jsonPath("$.jobId").value(jobId));

        mockMvc.perform(post("/api/webhooks/github").contentType(MediaType.APPLICATION_JSON)
            .header("X-GitHub-Event","pull_request").header("X-GitHub-Delivery",UUID.randomUUID().toString())
            .header("X-Hub-Signature-256",sign(payload)).content(payload)).andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("duplicate")).andExpect(jsonPath("$.jobId").value(jobId));
        mockMvc.perform(post("/api/reviews/" + jobId + "/writeback"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.writebackStatus").value("DRY_RUN"));
    }

    @Test
    void webhookRejectsInvalidSignatureAndIgnoresOtherActions() throws Exception {
        String payload = "{\"action\":\"closed\",\"repository\":{\"full_name\":\"octo/hooked\"},"
                + "\"pull_request\":{\"number\":44,\"draft\":false}}";

        mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-GitHub-Delivery", UUID.randomUUID().toString())
                        .header("X-Hub-Signature-256", "sha256=deadbeef")
                        .content(payload))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-GitHub-Delivery", UUID.randomUUID().toString())
                        .header("X-Hub-Signature-256", sign(payload))
                        .content(payload))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ignored"));
    }

    @Test
    void rejectsOversizeJsonBeforeParsing() throws Exception {
        mockMvc.perform(post("/api/reviews/local-diff").contentType(MediaType.APPLICATION_JSON).content("x".repeat(6_000_001))).andExpect(status().isPayloadTooLarge());
    }

    @Test
    void duplicateDiffReturnsSameJob() throws Exception {
        String first = submit(DIFF);
        String second = submit(DIFF);

        assertThat(second).isEqualTo(first);
    }

    @Test
    void rejectsBlankDiff() throws Exception {
        mockMvc.perform(post("/api/reviews/local-diff")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("diffText", " "))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
    }

    @Test
    void returnsNotFoundForUnknownJob() throws Exception {
        mockMvc.perform(get("/api/reviews/00000000-0000-0000-0000-000000000001"))
                .andExpect(status().isNotFound());
    }

    @Autowired com.yumu.reviewpilot.repository.WebhookDeliveryRepository deliveries;
    @Autowired com.yumu.reviewpilot.service.GitHubWebhookService webhook;
    @Test void localModelNeedsIndependentServerPermissionAndListHasNoHeavyDetails()throws Exception{
        mockMvc.perform(post("/api/reviews/local-diff").contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(Map.of("diffText",DIFF,"useModel",true)))).andExpect(status().isForbidden());
        String id=submit(DIFF);awaitCompleted(id);
        var page=objectMapper.readTree(mockMvc.perform(get("/api/reviews?size=5000")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(page.path("size").asInt()).isLessThanOrEqualTo(100);
        assertThat(page.path("content").toString()).doesNotContain("commentPreview","diffText","findings");
        mockMvc.perform(get("/api/reviews?sort=diffText")).andExpect(status().isBadRequest());
    }
    @Test void signedExhaustedFifthClaimCanBeRedeliveredAndDoesNotDuplicateJob()throws Exception{
        String payload=objectMapper.writeValueAsString(Map.of("action","opened","repository",Map.of("full_name","octo/hooked"),"pull_request",Map.of("number",501,"draft",false)));
        String deliveryId=UUID.randomUUID().toString();
        var fixture=new com.yumu.reviewpilot.domain.WebhookDelivery(deliveryId,"pull_request","opened");
        String hash=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));
        fixture.assign(hash,"octo/hooked",501);
        for(int i=0;i<5;i++)fixture.claim("crashed",java.time.Instant.now().minusSeconds(2000));
        deliveries.saveAndFlush(fixture);webhook.recover();
        assertThat(deliveries.findById(deliveryId).orElseThrow().getStatus()).isEqualTo("EXHAUSTED");
        when(gitHubClient.fetch(any(PullRequestRef.class))).thenReturn(new GitHubPullRequest("octo/hooked",501,"https://github.com/octo/hooked/pull/501","fixture","open","head501","base501",DIFF));
        mockMvc.perform(post("/api/webhooks/github").contentType(MediaType.APPLICATION_JSON).header("X-GitHub-Event","pull_request").header("X-GitHub-Delivery",deliveryId)
            .header("X-Hub-Signature-256",sign(payload)).content(payload)).andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("accepted"));
        UUID jobId=null;
        for(int i=0;i<100;i++){jobId=deliveries.findById(deliveryId).orElseThrow().getJobId();if(jobId!=null)break;Thread.sleep(50);}
        assertThat(jobId).isNotNull();awaitCompleted(jobId.toString());
        mockMvc.perform(post("/api/webhooks/github").contentType(MediaType.APPLICATION_JSON).header("X-GitHub-Event","pull_request").header("X-GitHub-Delivery",deliveryId)
            .header("X-Hub-Signature-256",sign(payload)).content(payload)).andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("duplicate")).andExpect(jsonPath("$.jobId").value(jobId.toString()));
    }
    @Test void queuedWebhookDoesNotReviewCurrentlyDraftPr()throws Exception{
        String payload=objectMapper.writeValueAsString(Map.of("action","opened","repository",Map.of("full_name","octo/hooked"),"pull_request",Map.of("number",502,"draft",false)));
        String deliveryId=UUID.randomUUID().toString();
        when(gitHubClient.fetch(any(PullRequestRef.class))).thenReturn(new GitHubPullRequest("octo/hooked",502,"https://github.com/octo/hooked/pull/502","fixture","open","head502","base502",DIFF,true));
        mockMvc.perform(post("/api/webhooks/github").contentType(MediaType.APPLICATION_JSON).header("X-GitHub-Event","pull_request").header("X-GitHub-Delivery",deliveryId)
            .header("X-Hub-Signature-256",sign(payload)).content(payload)).andExpect(status().isAccepted());
        for(int i=0;i<100;i++){if(deliveries.findById(deliveryId).orElseThrow().getStatus().equals("IGNORED"))break;Thread.sleep(50);}
        var delivery=deliveries.findById(deliveryId).orElseThrow();
        assertThat(delivery.getStatus()).isEqualTo("IGNORED");assertThat(delivery.getJobId()).isNull();
    }

    private String submit(String diff) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/reviews/local-diff")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("sourceRef", "test", "diffText", diff))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText();
    }

    private JsonNode awaitCompleted(String id) throws Exception {
        for (int i = 0; i < 50; i++) {
            MvcResult result = mockMvc.perform(get("/api/reviews/" + id))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode job = objectMapper.readTree(result.getResponse().getContentAsString());
            String status = job.get("status").asText();
            if (status.equals("COMPLETED") || status.equals("FAILED")) {
                return job;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Job did not finish in time");
    }
}
