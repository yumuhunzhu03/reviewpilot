package com.yumu.reviewpilot.api;

import com.yumu.reviewpilot.domain.ChangeType;
import com.yumu.reviewpilot.domain.ReviewFile;
import java.util.UUID;

public record ReviewFileResponse(
        UUID id,
        String oldPath,
        String newPath,
        ChangeType changeType,
        int additions,
        int deletions,
        int hunkCount,
        boolean binary
) {
    static ReviewFileResponse from(ReviewFile file) {
        return new ReviewFileResponse(
                file.getId(),
                file.getOldPath(),
                file.getNewPath(),
                file.getChangeType(),
                file.getAdditions(),
                file.getDeletions(),
                file.getHunkCount(),
                file.isBinary());
    }
}
