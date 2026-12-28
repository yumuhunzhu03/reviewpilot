package com.yumu.reviewpilot.llm;

public class LlmReviewException extends RuntimeException {

    private final int attempts;

    public LlmReviewException(String message, int attempts) {
        super(message);
        this.attempts = attempts;
    }

    public LlmReviewException(String message, int attempts, Throwable cause) {
        super(message, cause);
        this.attempts = attempts;
    }

    public int attempts() {
        return attempts;
    }
}
