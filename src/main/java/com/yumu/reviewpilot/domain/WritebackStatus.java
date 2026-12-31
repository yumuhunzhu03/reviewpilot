package com.yumu.reviewpilot.domain;

public enum WritebackStatus {
    NOT_REQUESTED,
    DRY_RUN,
    SENT,
    QUEUED,
    SENDING,
    UNCERTAIN,
    FAILED,
    SKIPPED
}
