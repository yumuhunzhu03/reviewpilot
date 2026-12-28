package com.yumu.reviewpilot.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

    public record WebhookResult(String status, UUID jobId, String message) {
    }

    private final GitHubProperties properties;
    private final ObjectMapper objectMapper;
    private final WebhookDeliveryRepository deliveryRepository;
    private final ReviewJobService reviewJobService;

    public GitHubWebhookService(GitHubProperties properties,
                                ObjectMapper objectMapper,
                                WebhookDeliveryRepository deliveryRepository,
                                ReviewJobService reviewJobService) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.deliveryRepository = deliveryRepository;
        this.reviewJobService = reviewJobService;
    }

    public WebhookResult handle(String event, String deliveryId, String signature, byte[] body) {
        if (!properties.hasWebhookSecret()) {
            throw new WebhookException(
                    "Webhook is disabled; set GITHUB_WEBHOOK_SECRET to enable it", 503);
        }
        if (!WebhookSignatureVerifier.verify(properties.webhookSecret(), body, signature)) {
            throw new WebhookException("Invalid webhook signature", 401);
        }
        if (deliveryId == null || deliveryId.isBlank()) {
            throw new WebhookException("Missing X-GitHub-Delivery header", 400);
        }

        JsonNode payload = parse(body);
        String action = payload.path("action").asText(null);

        var existing = deliveryRepository.findById(deliveryId);
        if (existing.isPresent() && !"FAILED".equals(existing.get().getStatus())) {
            WebhookDelivery delivery = existing.get();
            return new WebhookResult("duplicate", delivery.getJobId(),
                    "Delivery already processed");
        }
        WebhookDelivery delivery = existing.orElseGet(
                () -> deliveryRepository.save(new WebhookDelivery(deliveryId, event, action)));

        try {
            if ("ping".equals(event)) {
                delivery.markIgnored();
                deliveryRepository.save(delivery);
                return new WebhookResult("pong", null, "Webhook configured");
            }
            if (!"pull_request".equals(event) || action == null || !REVIEW_ACTIONS.contains(action)) {
                delivery.markIgnored();
                deliveryRepository.save(delivery);
                return new WebhookResult("ignored", null,
                        "Event " + event + "/" + action + " does not trigger a review");
            }
            JsonNode pr = payload.path("pull_request");
            if (pr.path("draft").asBoolean(false) && !"ready_for_review".equals(action)) {
                delivery.markIgnored();
                deliveryRepository.save(delivery);
                return new WebhookResult("ignored", null, "Draft pull request");
            }
            String repoFullName = payload.path("repository").path("full_name").asText("");
            int number = pr.path("number").asInt(0);
            if (repoFullName.isBlank() || number <= 0) {
                throw new WebhookException("Webhook payload is missing repository or PR number", 400);
            }
            String prUrl = "https://github.com/" + repoFullName + "/pull/" + number;
            ReviewJob job = reviewJobService.submitGitHubPullRequest(prUrl);
            delivery.markAccepted(job.getId());
            deliveryRepository.save(delivery);
            log.info("Webhook {} accepted: {}#{} -> job {}", deliveryId, repoFullName, number, job.getId());
            return new WebhookResult("accepted", job.getId(), "Review job created");
        } catch (WebhookException ex) {
            delivery.markFailed(ex.getMessage());
            deliveryRepository.save(delivery);
            throw ex;
        } catch (RuntimeException ex) {
            delivery.markFailed(sanitize(ex.getMessage()));
            deliveryRepository.save(delivery);
            throw new WebhookException("Failed to process webhook: " + sanitize(ex.getMessage()), 502);
        }
    }

    private JsonNode parse(byte[] body) {
        try {
            return objectMapper.readTree(body);
        } catch (JsonProcessingException ex) {
            throw new WebhookException("Webhook payload is not valid JSON", 400);
        } catch (java.io.IOException ex) {
            throw new WebhookException("Webhook payload could not be read", 400);
        }
    }

    private static String sanitize(String message) {
        if (message == null || message.isBlank()) {
            return "unknown error";
        }
        String singleLine = message.replaceAll("\\s+", " ").trim();
        return singleLine.length() <= 500 ? singleLine : singleLine.substring(0, 500);
    }
}
