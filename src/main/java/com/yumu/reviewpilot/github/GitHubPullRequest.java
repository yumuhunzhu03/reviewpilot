package com.yumu.reviewpilot.github;

public record GitHubPullRequest(
        String repositoryFullName,
        int number,
        String url,
        String title,
        String state,
        String headSha,
        String baseSha,
        String diffText
) {
}
