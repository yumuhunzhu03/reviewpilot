package com.yumu.reviewpilot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yumu.reviewpilot.github.GitHubPullRequest;
import com.yumu.reviewpilot.github.GitHubPullRequestClient;
import com.yumu.reviewpilot.github.PullRequestRef;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class ReviewControllerTest {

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

    @MockBean
    private GitHubPullRequestClient gitHubClient;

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
