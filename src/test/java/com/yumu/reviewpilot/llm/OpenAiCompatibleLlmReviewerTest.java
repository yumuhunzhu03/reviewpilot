package com.yumu.reviewpilot.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import com.yumu.reviewpilot.config.LlmProperties;
import com.yumu.reviewpilot.diff.DiffParser;
import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.domain.Severity;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleLlmReviewerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final DiffParser parser = new DiffParser();

    private static final String DIFF = """
            diff --git a/src/App.java b/src/App.java
            --- a/src/App.java
            +++ b/src/App.java
            @@ -1,2 +1,3 @@
             class App {
            +  String name = user.getName();
             }
            """;

    private LlmProperties properties() {
        return new LlmProperties(true, "test-key", "https://api.deepseek.com",
                "deepseek-chat", 5_000, 30_000, 20, 2, 1);
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<String> response(int status, String body) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        return response;
    }

    private String chatResponse(String content) throws Exception {
        var root = objectMapper.createObjectNode();
        root.put("model", "deepseek-chat");
        root.putArray("choices").addObject().putObject("message").put("content", content);
        root.putObject("usage").put("prompt_tokens", 123).put("completion_tokens", 45);
        return objectMapper.writeValueAsString(root);
    }

    @Test
    void keepsValidFindingsAndDropsHallucinatedOnes() throws Exception {
        String content = """
                {"findings":[
                  {"filePath":"src/App.java","lineNumber":2,"severity":"ERROR","title":"Possible NPE","message":"user may be null","suggestion":"Null-check user"},
                  {"filePath":"src/App.java","lineNumber":99,"severity":"ERROR","title":"Ghost line","message":"not in diff","suggestion":"n/a"},
                  {"filePath":"src/Ghost.java","lineNumber":1,"severity":"WARNING","title":"Ghost file","message":"not in diff","suggestion":"n/a"},
                  {"filePath":"src/App.java","lineNumber":2,"severity":"SEVERE","title":"Bad severity","message":"invalid","suggestion":"n/a"}
                ]}""";
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> ok = response(200, chatResponse(content));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(ok);
        var reviewer = new OpenAiCompatibleLlmReviewer(properties(), objectMapper, httpClient);

        LlmReviewResult result = reviewer.review(parser.parse(DIFF));

        assertThat(result.findings()).hasSize(1);
        assertThat(result.findings().getFirst().severity()).isEqualTo(Severity.ERROR);
        assertThat(result.findings().getFirst().lineNumber()).isEqualTo(2);
        assertThat(result.findings().getFirst().evidence()).contains("user.getName()");
        assertThat(result.droppedFindings()).isEqualTo(3);
        assertThat(result.promptTokens()).isEqualTo(123);
        assertThat(result.completionTokens()).isEqualTo(45);
        assertThat(result.attempts()).isEqualTo(1);
    }

    @Test
    void retriesTransientFailureThenSucceeds() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> failure = response(500, "boom");
        HttpResponse<String> ok = response(200, chatResponse("{\"findings\":[]}"));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(failure)
                .thenReturn(ok);
        var reviewer = new OpenAiCompatibleLlmReviewer(properties(), objectMapper, httpClient);

        LlmReviewResult result = reviewer.review(parser.parse(DIFF));

        assertThat(result.findings()).isEmpty();
        assertThat(result.attempts()).isEqualTo(2);
        verify(httpClient, times(2)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void doesNotRetryClientError() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> badRequest = response(400, "bad request");
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(badRequest);
        var reviewer = new OpenAiCompatibleLlmReviewer(properties(), objectMapper, httpClient);

        assertThatThrownBy(() -> reviewer.review(parser.parse(DIFF)))
                .isInstanceOf(LlmReviewException.class)
                .hasMessageContaining("HTTP 400");
        verify(httpClient, times(1)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void rejectsNonJsonFindings() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> ok = response(200, chatResponse("looks fine to me"));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(ok);
        var reviewer = new OpenAiCompatibleLlmReviewer(properties(), objectMapper, httpClient);

        assertThatThrownBy(() -> reviewer.review(parser.parse(DIFF)))
                .isInstanceOf(LlmReviewException.class);
    }

    @Test
    void rendersDiffWithNewFileLineNumbers() {
        var reviewer = new OpenAiCompatibleLlmReviewer(
                properties(), objectMapper, mock(HttpClient.class));
        ParsedDiff diff = parser.parse(DIFF);

        String rendered = reviewer.renderDiff(diff);

        assertThat(rendered).contains("File: src/App.java");
        assertThat(rendered).contains("+2:   String name = user.getName();");
    }
    @Test void realRequestRenderingUsesSameUnquotedSecretRedactor(){
        String marker="SYNTHETIC"+"MODEL"+"PAYLOAD";
        String text="diff --git a/config.env b/config.env\n--- a/config.env\n+++ b/config.env\n@@ -1 +1 @@\n-old\n+export DB_PASSWORD="+marker+"\n";
        var reviewer=new OpenAiCompatibleLlmReviewer(properties(),objectMapper,mock(HttpClient.class));
        assertThat(reviewer.renderDiff(parser.parse(text))).contains("REDACTED").doesNotContain(marker);
    }
    @Test void validatesExactRenderedBoundsAndAccountsForEveryRejectedFinding() throws Exception {
        String text=DIFF+"diff --git a/other.java b/other.java\n--- a/other.java\n+++ b/other.java\n@@ -1 +1 @@\n-old\n+"+"Z".repeat(1000)+"\n";
        HttpClient client=mock(HttpClient.class);
        String output="""
            {"findings":[
              {"filePath":"src/App.java","lineNumber":2,"severity":"ERROR","title":"valid","message":"reason"},
              {"filePath":"src/App.java","lineNumber":2,"severity":"ERROR","title":"valid","message":"reason"},
              {"filePath":"src/App.java","lineNumber":4294967298,"severity":"ERROR","title":"overflow","message":"reason"},
              {"filePath":"other.java","lineNumber":1,"severity":"ERROR","title":"truncated","message":"reason"},
              {"filePath":"src/App.java","lineNumber":2,"severity":"ERROR","title":"another","message":"reason"}
            ]}""";
        var response=response(200,chatResponse(output));
        when(client.send(any(HttpRequest.class),any(HttpResponse.BodyHandler.class))).thenReturn(response);
        var reviewer=new OpenAiCompatibleLlmReviewer(new LlmProperties(true,"synthetic-key","https://mock.invalid","mock",1000,450,1,0,1),objectMapper,client);
        var result=reviewer.review(parser.parse(text));
        assertThat(result.findings()).hasSize(1);assertThat(result.invalidFindings()).isEqualTo(2);assertThat(result.duplicateFindings()).isEqualTo(1);assertThat(result.cappedFindings()).isEqualTo(1);
    }
}
