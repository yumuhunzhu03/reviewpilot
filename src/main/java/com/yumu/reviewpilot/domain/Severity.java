package com.yumu.reviewpilot.domain;

public enum Severity {
    INFO(1),
    WARNING(2),
    ERROR(3),
    CRITICAL(4);

    private final int rank;

    Severity(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }
}
