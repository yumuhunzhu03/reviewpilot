package com.yumu.reviewpilot.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateLocalDiffReviewRequest(
        @Size(max = 512) String sourceRef,
        @NotBlank @Size(max = 1_000_000) String diffText,
        Boolean useModel
) {
}
