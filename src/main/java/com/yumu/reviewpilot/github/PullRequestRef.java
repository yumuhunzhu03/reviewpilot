package com.yumu.reviewpilot.github;

import java.net.URI;
import java.util.regex.Pattern;

/**
 * A parsed GitHub pull request reference. Only canonical github.com PR
 * URLs are accepted, which also prevents the server from being pointed at
 * arbitrary internal URLs.
 */
public record PullRequestRef(String owner, String repo, int number) {

    private static final Pattern OWNER = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})");
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    public static PullRequestRef parse(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("Pull request URL is required");
        }
        URI uri;
        try {
            uri = URI.create(url.strip());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid pull request URL", ex);
        }
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getUserInfo()!=null || uri.getPort()!=-1 || uri.getQuery()!=null || uri.getFragment()!=null || host == null
                || !(host.equalsIgnoreCase("github.com") || host.equalsIgnoreCase("www.github.com"))) {
            throw new IllegalArgumentException("Only https://github.com pull request URLs are supported");
        }
        if(!uri.getPath().equals(uri.getRawPath()))throw new IllegalArgumentException("Encoded PR paths not allowed");
        String[] parts = uri.getPath().split("/");
        // ["", owner, repo, "pull", number, ...optional tab]
        if (parts.length < 5 || parts.length>6 || !"pull".equals(parts[3]) || (parts.length==6&&!java.util.Set.of("files","commits","checks","conversation").contains(parts[5])) || !parts[4].matches("[0-9]{1,10}")) {
            throw new IllegalArgumentException(
                    "Expected a URL like https://github.com/owner/repo/pull/123");
        }
        String owner = parts[1];
        String repo = parts[2];
        if (!OWNER.matcher(owner).matches() || !REPO.matcher(repo).matches()
                || repo.equals(".") || repo.equals("..")) {
            throw new IllegalArgumentException("Invalid repository owner or name in URL");
        }
        int number;
        try {
            number = Integer.parseInt(parts[4]);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid pull request number in URL", ex);
        }
        if (number <= 0) {
            throw new IllegalArgumentException("Invalid pull request number in URL");
        }
        return new PullRequestRef(owner, repo, number);
    }

    public String repositoryFullName() {
        return owner + "/" + repo;
    }

    public String canonicalUrl() {
        return "https://github.com/" + repositoryFullName() + "/pull/" + number;
    }
}
