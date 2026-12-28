package com.yumu.reviewpilot.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "webhook_delivery")
public class WebhookDelivery {

    @Id
    @Column(length = 128)
    private String deliveryId;

    @Column(nullable = false, length = 64)
    private String event;

    @Column(length = 64)
    private String action;

    private UUID jobId;

    @Column(nullable = false, length = 32)
    private String status;

    @Column(length = 1000)
    private String errorMessage;

    @Column(nullable = false)
    private Instant receivedAt;

    protected WebhookDelivery() {
    }

    public WebhookDelivery(String deliveryId, String event, String action) {
        this.deliveryId = deliveryId;
        this.event = event;
        this.action = action;
        this.status = "RECEIVED";
        this.receivedAt = Instant.now();
    }

    public void markAccepted(UUID jobId) {
        this.status = "ACCEPTED";
        this.jobId = jobId;
    }

    public void markIgnored() {
        this.status = "IGNORED";
    }

    public void markFailed(String errorMessage) {
        this.status = "FAILED";
        this.errorMessage = errorMessage;
    }

    public String getDeliveryId() {
        return deliveryId;
    }

    public String getEvent() {
        return event;
    }

    public String getAction() {
        return action;
    }

    public UUID getJobId() {
        return jobId;
    }

    public String getStatus() {
        return status;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }
}
