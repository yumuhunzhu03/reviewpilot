package com.yumu.reviewpilot.api;

import com.yumu.reviewpilot.service.GitHubWebhookService;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/webhooks/github")
public class GitHubWebhookController {

    private final GitHubWebhookService service;

    public GitHubWebhookController(GitHubWebhookService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> handle(
            @RequestHeader(value = "X-GitHub-Event", required = false) String event,
            @RequestHeader(value = "X-GitHub-Delivery", required = false) String deliveryId,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
            @RequestBody byte[] body) {
        GitHubWebhookService.WebhookResult result = service.handle(event, deliveryId, signature, body);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", result.status());
        if (result.jobId() != null) {
            response.put("jobId", result.jobId().toString());
        }
        response.put("message", result.message());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }
}
