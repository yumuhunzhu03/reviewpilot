package com.yumu.reviewpilot.github;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.yumu.reviewpilot.config.GitHubProperties;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Fetches pull request metadata and its unified diff from the GitHub REST
 * API. The diff is requested with the {@code application/vnd.github.diff}
 * media type from the same endpoint. A token is optional for public
 * repositories; it is sent only in the Authorization header and never
 * logged or included in error messages.
 */
@Component
public class GitHubPullRequestClient {

    private final GitHubProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public GitHubPullRequestClient(GitHubProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.timeoutMs()))
                .build());
    }

    GitHubPullRequestClient(GitHubProperties properties, ObjectMapper objectMapper,
                            HttpClient httpClient) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    public GitHubPullRequest fetch(PullRequestRef ref) {
        URI endpoint = pullRequestUri(ref);
        JsonNode metadata = getJson(endpoint);
        String diff = getDiff(endpoint);
        JsonNode after=getJson(endpoint);
        if(!metadata.path("head").path("sha").asText("").equals(after.path("head").path("sha").asText("")) || !metadata.path("base").path("sha").asText("").equals(after.path("base").path("sha").asText("")))throw new GitHubApiException("PR changed during retrieval; retry",422);
        if (diff.isBlank()) {
            throw new GitHubApiException("Pull request has no diff to review", 422);
        }
        if (diff.getBytes(StandardCharsets.UTF_8).length > properties.maxDiffBytes()) {
            throw new GitHubApiException(
                    "Pull request diff exceeds the " + properties.maxDiffBytes() + " byte limit", 413);
        }
        String title = metadata.path("title").asText("");
        return new GitHubPullRequest(
                metadata.path("base").path("repo").path("full_name").asText(ref.repositoryFullName()),
                ref.number(),
                ref.canonicalUrl(),
                title.length() <= 512 ? title : title.substring(0, 512),
                after.path("state").asText(""),
                metadata.path("head").path("sha").asText(""),
                metadata.path("base").path("sha").asText(""),
                diff,after.path("draft").asBoolean(false));
    }

    /** Check the exact current open, non-draft PR revision immediately before sending.
     * This narrows (but cannot atomically eliminate) the GitHub GET-to-POST race. */
    public boolean matchesCurrentRevision(PullRequestRef ref,String head,String base){
        JsonNode current=getJson(pullRequestUri(ref));
        return head!=null&&!head.isBlank()&&base!=null&&!base.isBlank()
            &&ref.repositoryFullName().equalsIgnoreCase(current.path("base").path("repo").path("full_name").asText(""))
            &&"open".equals(current.path("state").asText(""))
            &&current.path("draft").isBoolean()&&!current.path("draft").asBoolean()
            &&head.equals(current.path("head").path("sha").asText(""))
            &&base.equals(current.path("base").path("sha").asText(""));
    }

    /**
     * Posts a comment on a pull request (via the issues comments API) and
     * returns the comment URL. Requires a token with write access.
     */
    public String createPullRequestComment(PullRequestRef ref, String body) {
        String base = properties.apiBaseUrl();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        URI endpoint = URI.create(base + "/repos/" + ref.owner() + "/" + ref.repo()
                + "/issues/" + ref.number() + "/comments");
        String payload;
        try {
            payload = objectMapper.writeValueAsString(java.util.Map.of("body", body));
        } catch (JacksonException ex) {
            throw new GitHubApiException("Failed to build comment request", 0, ex);
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofMillis(properties.timeoutMs()))
                .header("Accept", "application/vnd.github+json")
                .header("Content-Type", "application/json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "ReviewPilot")
                .POST(HttpRequest.BodyPublishers.ofString(payload));
        if (properties.hasToken()) {
            builder.header("Authorization", "Bearer " + properties.token());
        }
        HttpResponse<String> response;
        try {
            response = httpClient.send(builder.build(), boundedBody(properties.maxDiffBytes(),properties.timeoutMs()));
        } catch (IOException ex) {
            throw new GitHubApiException("GitHub comment request failed: " + ex.getMessage(), 0, ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new GitHubApiException("GitHub comment request interrupted", 0, ex);
        }
        if (response.statusCode() != 201) {
            throw new GitHubApiException(errorMessage(response.statusCode()), response.statusCode());
        }
        try {
            return objectMapper.readTree(response.body()).path("html_url").asText("");
        } catch (JacksonException ex) {
            throw new GitHubApiException("GitHub returned invalid JSON for comment", 201, ex);
        }
    }

    public java.util.Optional<String> findOwnComment(PullRequestRef ref,String marker) {
        String base=properties.apiBaseUrl().replaceAll("/+$","");
        long user=getJson(URI.create(base+"/user")).path("id").asLong(-1);
        if(user<=0)return java.util.Optional.empty();
        String path=base+"/repos/"+ref.owner()+"/"+ref.repo()+"/issues/"+ref.number()+"/comments?per_page=100&page=";
        for(int page=1;page<=10;page++){
            JsonNode comments=getJson(URI.create(path+page));
            if(!comments.isArray())break;
            for(JsonNode comment:comments)if(comment.path("user").path("id").asLong(-1)==user && comment.path("body").asText("").contains(marker)) {
                String url=comment.path("html_url").asText("");
                if(!url.isBlank())return java.util.Optional.of(url);
            }
            if(comments.size()<100)break;
        }
        return java.util.Optional.empty();
    }

    private URI pullRequestUri(PullRequestRef ref) {
        String base = properties.apiBaseUrl();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return URI.create(base + "/repos/" + ref.owner() + "/" + ref.repo()
                + "/pulls/" + ref.number());
    }

    private JsonNode getJson(URI endpoint) {
        HttpResponse<String> response = send(endpoint, "application/vnd.github+json");
        try {
            return objectMapper.readTree(response.body());
        } catch (JacksonException ex) {
            throw new GitHubApiException("GitHub returned invalid JSON", response.statusCode(), ex);
        }
    }

    private String getDiff(URI endpoint) {
        return send(endpoint, "application/vnd.github.diff").body();
    }

    private HttpResponse<String> send(URI endpoint, String accept) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofMillis(properties.timeoutMs()))
                .header("Accept", accept)
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "ReviewPilot")
                .GET();
        if (properties.hasToken()) {
            builder.header("Authorization", "Bearer " + properties.token());
        }
        HttpResponse<String> response;
        try {
            response = httpClient.send(builder.build(), boundedBody(properties.maxDiffBytes(),properties.timeoutMs()));
        } catch (IOException ex) {
            if(ex.getMessage()!=null&&ex.getMessage().contains("size limit"))throw new GitHubApiException("GitHub response exceeds configured size limit",413,ex);
            throw new GitHubApiException("GitHub request failed", 0, ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new GitHubApiException("GitHub request interrupted", 0, ex);
        }
        int status = response.statusCode();
        if (status == 200) {
            return response;
        }
        throw new GitHubApiException(errorMessage(status), status);
    }

    public static HttpResponse.BodyHandler<String> boundedBody(int maxBytes){
        return boundedBody(maxBytes,30_000);
    }
    public static HttpResponse.BodyHandler<String> boundedBody(int maxBytes,long timeoutMs){return info->new BoundedBodySubscriber(maxBytes,timeoutMs);}
    private String errorMessage(int status) {
        return switch (status) {
            case 401 -> "GitHub authentication failed; check GITHUB_TOKEN";
            case 403, 429 -> "GitHub API rate limit or permission denied; set GITHUB_TOKEN or retry later";
            case 404 -> "Pull request not found (or the repository is private and GITHUB_TOKEN is missing)";
            default -> "GitHub request failed with HTTP " + status;
        };
    }
}
