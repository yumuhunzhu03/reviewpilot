package com.yumu.reviewpilot.github;

public class WebhookException extends RuntimeException {

    private final int status;

    public WebhookException(String message, int status) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
