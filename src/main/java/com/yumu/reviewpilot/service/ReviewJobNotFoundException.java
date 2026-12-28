package com.yumu.reviewpilot.service;

import java.util.UUID;

public class ReviewJobNotFoundException extends RuntimeException {

    public ReviewJobNotFoundException(UUID id) {
        super("Review job not found: " + id);
    }
}
