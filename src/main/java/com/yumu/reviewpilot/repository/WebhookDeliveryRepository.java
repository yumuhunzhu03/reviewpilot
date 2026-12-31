package com.yumu.reviewpilot.repository;

import com.yumu.reviewpilot.domain.WebhookDelivery;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WebhookDeliveryRepository extends JpaRepository<WebhookDelivery, String> {
    java.util.Optional<WebhookDelivery> findByBodyHash(String hash);
    @org.springframework.data.jpa.repository.Query("select count(d) from WebhookDelivery d where d.repositoryName is not null and d.attempts<5 and d.status in ('RECEIVED','PROCESSING','FAILED')")
    long activeCount();
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("update WebhookDelivery d set d.status='EXHAUSTED',d.leaseOwner=null,d.leaseUntil=null,d.errorMessage='Delivery recovery exhausted' where d.attempts>=5 and d.status='PROCESSING' and (d.leaseUntil is null or d.leaseUntil<:now)")
    int expireExhausted(@org.springframework.data.repository.query.Param("now") java.time.Instant now);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select d from WebhookDelivery d where d.deliveryId=:id")
    java.util.Optional<WebhookDelivery> lock(@org.springframework.data.repository.query.Param("id") String id);
    @org.springframework.data.jpa.repository.Query("select d.deliveryId from WebhookDelivery d where d.repositoryName is not null and d.attempts<5 and d.status in ('RECEIVED','FAILED','PROCESSING') and (d.leaseUntil is null or d.leaseUntil<:now) order by d.receivedAt")
    java.util.List<String> recoverable(@org.springframework.data.repository.query.Param("now") java.time.Instant now,org.springframework.data.domain.Pageable page);

}
