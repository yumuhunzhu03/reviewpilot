package com.yumu.reviewpilot.llm;
/** Model capacity unavailable before any provider request or reservation. */
public final class LlmSlotUnavailableException extends LlmReviewException {
    public LlmSlotUnavailableException(){super("Model capacity busy; review queued",0);}
}
