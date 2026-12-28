package com.yumu.reviewpilot.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateGitHubPrReviewRequest(
        @NotBlank @Size(max = 512) String pullRequestUrl
) {
}
