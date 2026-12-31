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

    @Column(length=64) private String bodyHash;
    @Column(length=256) private String repositoryName;
    private Integer prNumber;
    @Column(length=64) private String leaseOwner;
    private Instant leaseUntil;
    @Column(nullable=false) private int attempts;
    public String getBodyHash(){return bodyHash;}
    public String getRepositoryName(){return repositoryName;}
    public Integer getPrNumber(){return prNumber;}
    public int getAttempts(){return attempts;}
    public boolean owns(String token){return token.equals(leaseOwner);}
    public void assign(String hash,String repo,Integer pr){bodyHash=hash;repositoryName=repo;prNumber=pr;}
    public void queue(){status="RECEIVED";leaseOwner=null;leaseUntil=null;errorMessage=null;}
    public boolean canRedeliver(Instant now){return attempts>=5&&("EXHAUSTED".equals(status)||"FAILED".equals(status)||"PROCESSING".equals(status))&&(leaseUntil==null||!leaseUntil.isAfter(now));}
    public void redeliver(){attempts=0;queue();}
    public boolean available(Instant now){return (status.equals("RECEIVED")||status.equals("FAILED"))&&(leaseUntil==null||leaseUntil.isBefore(now))||status.equals("PROCESSING")&&(leaseUntil==null||leaseUntil.isBefore(now));}
    public void claim(String token,Instant now){status="PROCESSING";leaseOwner=token;leaseUntil=now.plusSeconds(900);attempts++;}
    public void failureBackoff(String reason,Instant now){
        markFailed(reason);if(attempts>=5)status="EXHAUSTED";
        leaseOwner=null;leaseUntil=now.plusSeconds(Math.min(60,2L<<Math.min(5,attempts)));
    }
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
        this.status = "ACCEPTED";leaseOwner=null;leaseUntil=null;errorMessage=null;
        this.jobId = jobId;
    }

    public void markIgnored() {
        this.status = "IGNORED";leaseOwner=null;leaseUntil=null;errorMessage=null;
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
