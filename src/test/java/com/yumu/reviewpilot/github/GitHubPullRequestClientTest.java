package com.yumu.reviewpilot.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import com.yumu.reviewpilot.config.GitHubProperties;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class GitHubPullRequestClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void parsesCanonicalAndFilesTabUrls() {
        PullRequestRef ref = PullRequestRef.parse("https://github.com/yumuhunzhu03/reviewpilot/pull/7");
        assertThat(ref.owner()).isEqualTo("yumuhunzhu03");
        assertThat(ref.repo()).isEqualTo("reviewpilot");
        assertThat(ref.number()).isEqualTo(7);
        assertThat(ref.canonicalUrl()).isEqualTo("https://github.com/yumuhunzhu03/reviewpilot/pull/7");

        PullRequestRef files = PullRequestRef.parse("https://github.com/o/r/pull/3/files");
        assertThat(files.number()).isEqualTo(3);
    }

    @Test
    void rejectsNonGitHubAndMalformedUrls() {
        assertThatThrownBy(() -> PullRequestRef.parse("https://example.com/o/r/pull/1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PullRequestRef.parse("http://github.com/o/r/pull/1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PullRequestRef.parse("https://github.com/o/r/issues/1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PullRequestRef.parse("https://github.com/o/r/pull/abc"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<String> response(int status, String body) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        return response;
    }

    @Test
    void fetchesMetadataAndDiffWithToken() throws Exception {
        String metadata = """
                {"title":"Add feature","state":"open",
                 "head":{"sha":"abc123"},"base":{"sha":"def456"}}""";
        String diff = "diff --git a/A.java b/A.java\n--- a/A.java\n+++ b/A.java\n@@ -1 +1 @@\n-class A {}\n+class A { int x; }\n";
        HttpResponse<String> metadataResponse = response(200, metadata);
        HttpResponse<String> diffResponse = response(200, diff);

        List<HttpRequest> requests = new ArrayList<>();
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenAnswer(invocation -> {
                    requests.add(invocation.getArgument(0));
                    return requests.size() == 2 ? diffResponse : metadataResponse;
                });

        var properties = new GitHubProperties("https://api.github.com", "secret-token", 5_000, 2_000_000, "", false);
        var client = new GitHubPullRequestClient(properties, objectMapper, httpClient);

        GitHubPullRequest pr = client.fetch(PullRequestRef.parse("https://github.com/o/r/pull/9"));

        assertThat(pr.title()).isEqualTo("Add feature");
        assertThat(pr.headSha()).isEqualTo("abc123");
        assertThat(pr.baseSha()).isEqualTo("def456");
        assertThat(pr.diffText()).contains("class A { int x; }");
        assertThat(requests).hasSize(3);
        assertThat(requests.get(0).uri().toString())
                .isEqualTo("https://api.github.com/repos/o/r/pulls/9");
        assertThat(requests.get(0).headers().firstValue("Authorization"))
                .contains("Bearer secret-token");
        assertThat(requests.get(1).headers().firstValue("Accept"))
                .contains("application/vnd.github.diff");
    }

    @Test
    void abortsOversizeStreamAndRejectsChangedPr() throws Exception {
        var stream=new BoundedBodySubscriber(4);
        java.util.concurrent.atomic.AtomicBoolean canceled=new java.util.concurrent.atomic.AtomicBoolean();
        stream.onSubscribe(new java.util.concurrent.Flow.Subscription(){public void request(long n){}public void cancel(){canceled.set(true);}});
        stream.onNext(java.util.List.of(java.nio.ByteBuffer.wrap(new byte[5])));
        assertThat(canceled.get()).isTrue();
        assertThat(stream.getBody().toCompletableFuture().isCompletedExceptionally()).isTrue();
        HttpClient httpClient=mock(HttpClient.class);
        var m1=response(200,"{\"head\":{\"sha\":\"one\"},\"base\":{\"sha\":\"x\"}}");
        var d=response(200,"some diff");
        var m2=response(200,"{\"head\":{\"sha\":\"two\"},\"base\":{\"sha\":\"x\"}}");
        when(httpClient.send(any(HttpRequest.class),any(HttpResponse.BodyHandler.class))).thenReturn(m1,d,m2);
        var client=new GitHubPullRequestClient(new GitHubProperties("https://api.github.com","",5000,2000000,"",false),objectMapper,httpClient);
        assertThatThrownBy(()->client.fetch(PullRequestRef.parse("https://github.com/o/r/pull/1"))).isInstanceOf(GitHubApiException.class).hasMessageContaining("changed");
    }
    @Test void currentRevisionRequiresOpenNonDraftAndExactBaseHeadAndRepository() throws Exception{
        HttpClient httpClient=mock(HttpClient.class);
        var valid=response(200,"{\"state\":\"open\",\"draft\":false,\"head\":{\"sha\":\"head\"},\"base\":{\"sha\":\"base\",\"repo\":{\"full_name\":\"octo/demo\"}}}");
        var draft=response(200,"{\"state\":\"open\",\"draft\":true,\"head\":{\"sha\":\"head\"},\"base\":{\"sha\":\"base\",\"repo\":{\"full_name\":\"octo/demo\"}}}");
        var stale=response(200,"{\"state\":\"open\",\"draft\":false,\"head\":{\"sha\":\"new-head\"},\"base\":{\"sha\":\"base\",\"repo\":{\"full_name\":\"octo/demo\"}}}");
        when(httpClient.send(any(HttpRequest.class),any(HttpResponse.BodyHandler.class))).thenReturn(valid,draft,stale);
        var client=new GitHubPullRequestClient(new GitHubProperties("https://api.github.com","",5000,2000000,"",false),objectMapper,httpClient);
        PullRequestRef ref=PullRequestRef.parse("https://github.com/octo/demo/pull/1");
        assertThat(client.matchesCurrentRevision(ref,"head","base")).isTrue();
        assertThat(client.matchesCurrentRevision(ref,"head","base")).isFalse();
        assertThat(client.matchesCurrentRevision(ref,"head","base")).isFalse();
    }
    @Test
    void postsPullRequestComment() throws Exception {
        HttpResponse<String> created = response(201,
                "{\"html_url\":\"https://github.com/o/r/pull/9#issuecomment-1\"}");
        List<HttpRequest> requests = new ArrayList<>();
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenAnswer(invocation -> {
                    requests.add(invocation.getArgument(0));
                    return created;
                });
        var properties = new GitHubProperties("https://api.github.com", "secret-token", 5_000, 2_000_000, "", true);
        var client = new GitHubPullRequestClient(properties, objectMapper, httpClient);

        String url = client.createPullRequestComment(
                PullRequestRef.parse("https://github.com/o/r/pull/9"), "## Report");

        assertThat(url).isEqualTo("https://github.com/o/r/pull/9#issuecomment-1");
        assertThat(requests.getFirst().uri().toString())
                .isEqualTo("https://api.github.com/repos/o/r/issues/9/comments");
        assertThat(requests.getFirst().method()).isEqualTo("POST");
    }

    @Test
    void mapsNotFoundToHelpfulError() throws Exception {
        HttpResponse<String> notFound = response(404, "{}");
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(notFound);
        var properties = new GitHubProperties("https://api.github.com", "", 5_000, 2_000_000, "", false);
        var client = new GitHubPullRequestClient(properties, objectMapper, httpClient);

        assertThatThrownBy(() -> client.fetch(PullRequestRef.parse("https://github.com/o/r/pull/9")))
                .isInstanceOf(GitHubApiException.class)
                .hasMessageContaining("not found");
    }
}
