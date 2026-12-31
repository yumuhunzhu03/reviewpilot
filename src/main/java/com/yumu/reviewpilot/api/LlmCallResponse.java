package com.yumu.reviewpilot.api;

import com.yumu.reviewpilot.domain.LlmCallLog;
import com.yumu.reviewpilot.domain.LlmCallStatus;

public record LlmCallResponse(
        LlmCallStatus status,
        String model,
        String promptVersion,
        Integer promptTokens,
        Integer completionTokens,
        Long latencyMs,
        int attempts,
        int droppedFindings,Integer invalidFindings,Integer duplicateFindings,Integer cappedFindings,Integer mergeDropped,
        String errorMessage
) {
    static LlmCallResponse from(LlmCallLog log) {
        if (log == null) {
            return null;
        }
        return new LlmCallResponse(
                log.getStatus(),
                log.getModel(),
                log.getPromptVersion(),
                log.getPromptTokens(),
                log.getCompletionTokens(),
                log.getLatencyMs(),
                log.getAttempts(),
                log.getDroppedFindings(),log.getInvalidFindings(),log.getDuplicateFindings(),log.getCappedFindings(),log.getMergeDropped(),
                log.getErrorMessage());
    }
}
