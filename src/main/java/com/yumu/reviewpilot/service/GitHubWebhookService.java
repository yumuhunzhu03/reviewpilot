package com.yumu.reviewpilot.service;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.yumu.reviewpilot.config.GitHubProperties;
import com.yumu.reviewpilot.domain.ReviewJob;
import com.yumu.reviewpilot.domain.WebhookDelivery;
import com.yumu.reviewpilot.github.WebhookException;
import com.yumu.reviewpilot.github.WebhookSignatureVerifier;
import com.yumu.reviewpilot.repository.WebhookDeliveryRepository;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Handles GitHub webhooks. The endpoint stays disabled until a webhook
 * secret is configured; every delivery is signature-verified and recorded
 * by delivery ID so GitHub redeliveries do not create duplicate reviews.
 */
@Service
public class GitHubWebhookService {

    private static final Logger log = LoggerFactory.getLogger(GitHubWebhookService.class);
    private static final Set<String> REVIEW_ACTIONS =
            Set.of("opened", "reopened", "synchronize", "ready_for_review");

    public record WebhookResult(String status, UUID jobId, String message, String deliveryId) {
    }

    private final GitHubProperties properties;
    private final ObjectMapper objectMapper;
    private final WebhookDeliveryRepository deliveryRepository;
    private final ReviewJobService reviewJobService;
    private final com.yumu.reviewpilot.config.SecurityProperties access;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final org.springframework.transaction.support.TransactionTemplate tx;
    private final StoredSecretScrubber scrubber;
    private final com.yumu.reviewpilot.config.ReviewLimits limits;

    public GitHubWebhookService(GitHubProperties properties,
                                ObjectMapper objectMapper,
                                WebhookDeliveryRepository deliveryRepository,
                                ReviewJobService reviewJobService,com.yumu.reviewpilot.config.SecurityProperties access,org.springframework.jdbc.core.JdbcTemplate jdbc,org.springframework.transaction.PlatformTransactionManager manager,StoredSecretScrubber scrubber,com.yumu.reviewpilot.config.ReviewLimits limits) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.deliveryRepository = deliveryRepository;
        this.reviewJobService = reviewJobService;this.access=access;this.jdbc=jdbc;this.tx=new org.springframework.transaction.support.TransactionTemplate(manager);this.scrubber=scrubber;this.limits=limits;
    }

    public WebhookResult handle(String event,String deliveryId,String signature,byte[] body) {
        if(!properties.hasWebhookSecret())throw new WebhookException("Webhook disabled",503);
        if(body.length>2_000_000)throw new WebhookException("Webhook payload too large",413);
        if(!WebhookSignatureVerifier.verify(properties.webhookSecret(),body,signature))throw new WebhookException("Invalid webhook signature",401);
        if(deliveryId==null||!deliveryId.matches("[A-Za-z0-9-]{1,128}"))throw new WebhookException("Invalid delivery ID",400);
        if(event==null||!event.matches("[a-z_]{1,64}"))throw new WebhookException("Invalid event",400);
        JsonNode payload=parse(body);
        String action=payload.path("action").asText("");
        if(!action.matches("[a-z_]{0,64}")||(!"pull_request".equals(event)&&payload.has("pull_request")))throw new WebhookException("Invalid event payload",400);
        boolean ping="ping".equals(event);
        boolean review="pull_request".equals(event)&&REVIEW_ACTIONS.contains(action);
        JsonNode pr=payload.path("pull_request");
        if(pr.path("draft").asBoolean(false)&&!"ready_for_review".equals(action))review=false;
        String repo=null;Integer number=null;
        if(review){
            repo=payload.path("repository").path("full_name").asText("");
            if(!pr.path("number").canConvertToInt())throw new WebhookException("Missing pull request number",400);
            number=pr.path("number").asInt();
            var ref=com.yumu.reviewpilot.github.PullRequestRef.parse("https://github.com/"+repo+"/pull/"+number);
            repo=ref.repositoryFullName().toLowerCase(java.util.Locale.ROOT);
            access.requireAllowed(repo);
        }
        String hash=sha(body);final String target=repo;final Integer targetPr=number;final boolean shouldReview=review;
        return tx.execute(status->{
            // Serialize only admission, not GitHub latency.
            jdbc.queryForObject("SELECT id FROM review_submit_lock WHERE id=1 FOR UPDATE",Integer.class);
            var existing=deliveryRepository.findById(deliveryId);
            if(existing.isPresent()&&existing.get().getBodyHash()!=null&&!hash.equals(existing.get().getBodyHash()))throw new WebhookException("Delivery ID conflicts with payload",409);
            var byHash=deliveryRepository.findByBodyHash(hash);
            if(byHash.isPresent()){
                // Different delivery ID for identical signed payload remains a duplicate.
                WebhookDelivery same=deliveryRepository.lock(byHash.get().getDeliveryId()).orElseThrow();
                if(same.getDeliveryId().equals(deliveryId)&&shouldReview&&same.canRedeliver(java.time.Instant.now())){
                    ensureWebhookCapacity(false);
                    same.redeliver();deliveryRepository.saveAndFlush(same);
                    return new WebhookResult("accepted",null,"Exhausted delivery requeued",deliveryId);
                }
                return new WebhookResult("duplicate",same.getJobId(),"Delivery already queued or processed",same.getDeliveryId());
            }
            if(existing.isPresent()&&!java.util.Set.of("FAILED","RECEIVED").contains(existing.get().getStatus()))return new WebhookResult("duplicate",existing.get().getJobId(),"Delivery already processed",deliveryId);
            if(existing.isEmpty()||shouldReview)ensureWebhookCapacity(existing.isEmpty());
            WebhookDelivery d=existing.orElseGet(()->new WebhookDelivery(deliveryId,event,action));
            d.assign(hash,target,targetPr);
            if(!shouldReview){d.markIgnored();deliveryRepository.saveAndFlush(d);return new WebhookResult(ping?"pong":"ignored",null,"No review requested",deliveryId);}
            d.queue();deliveryRepository.saveAndFlush(d);
            return new WebhookResult("accepted",null,"Delivery persisted for async review",deliveryId);
        });
    }
    private static String sha(byte[] data){try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    public WebhookResult lookup(String id){
        WebhookDelivery d=deliveryRepository.findById(id).orElseThrow(()->new WebhookException("Delivery not found",404));
        access.requireAllowed(d.getRepositoryName());
        if(d.getRepositoryName()==null&&d.getJobId()!=null)reviewJobService.getJob(d.getJobId());
        return new WebhookResult(d.getStatus().toLowerCase(java.util.Locale.ROOT),d.getJobId(),"Delivery state",id);
    }
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=500)
    public void recover(){
        if(!scrubber.isReady())return;
        if(!properties.hasWebhookSecret())return;
        tx.executeWithoutResult(status->deliveryRepository.expireExhausted(java.time.Instant.now()));
        var ids=deliveryRepository.recoverable(java.time.Instant.now(),org.springframework.data.domain.PageRequest.of(0,1));
        for(String id:ids)process(id);
    }
    private void process(String id){
        String token=UUID.randomUUID().toString();
        WebhookDelivery snapshot=tx.execute(status->{
            WebhookDelivery d=deliveryRepository.lock(id).orElseThrow();
            var now=java.time.Instant.now();
            if(!d.available(now)||d.getAttempts()>=5)return null;
            d.claim(token,now);return d;
        });
        if(snapshot==null)return;
        try{
            access.requireAllowed(snapshot.getRepositoryName());
            ReviewJob job=reviewJobService.submitGitHubPullRequest("https://github.com/"+snapshot.getRepositoryName()+"/pull/"+snapshot.getPrNumber(),true);
            tx.executeWithoutResult(status->{WebhookDelivery d=deliveryRepository.lock(id).orElseThrow();if(d.owns(token)){if(job==null)d.markIgnored();else d.markAccepted(job.getId());}});
        }catch(RuntimeException e){
            tx.executeWithoutResult(status->{WebhookDelivery d=deliveryRepository.lock(id).orElseThrow();if(d.owns(token))d.failureBackoff(sanitize(e.getMessage()),java.time.Instant.now());});
        }
    }
    private void ensureWebhookCapacity(boolean newRow){
        if(deliveryRepository.activeCount()>=limits.webhookActive||
           (newRow&&deliveryRepository.count()>=limits.webhookRows))
            throw new WebhookException("Webhook queue or history capacity reached",429);
    }
    private JsonNode parse(byte[] body) {
        try {
            return objectMapper.readTree(body);
        } catch (JacksonException ex) {
            throw new WebhookException("Webhook payload is not valid JSON", 400);
        }
    }

    private static String sanitize(String message) {
        if (message == null || message.isBlank()) {
            return "unknown error";
        }
        String singleLine = com.yumu.reviewpilot.config.SecretRedactor.redact(message).replaceAll("\\s+", " ").trim();
        return singleLine.length() <= 500 ? singleLine : singleLine.substring(0, 500);
    }
}
