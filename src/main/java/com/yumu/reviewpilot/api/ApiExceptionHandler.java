package com.yumu.reviewpilot.api;

import com.yumu.reviewpilot.github.GitHubApiException;
import com.yumu.reviewpilot.github.WebhookException;
import com.yumu.reviewpilot.service.ReviewJobNotFoundException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(ReviewJobNotFoundException.class)
    public ResponseEntity<Map<String, String>> handleNotFound(ReviewJobNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("error", com.yumu.reviewpilot.config.SecretRedactor.redact(ex.getMessage())));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(Map.of("error", com.yumu.reviewpilot.config.SecretRedactor.redact(ex.getMessage())));
    }

    @ExceptionHandler(com.yumu.reviewpilot.diff.DiffLimitException.class)
    public ResponseEntity<Map<String,String>> handleDiffLimit(com.yumu.reviewpilot.diff.DiffLimitException ex){
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(Map.of("error",ex.getMessage()));
    }
    @ExceptionHandler(com.yumu.reviewpilot.diff.DiffParseException.class)
    public ResponseEntity<Map<String,String>> handleMalformedDiff(com.yumu.reviewpilot.diff.DiffParseException ex){
        return ResponseEntity.unprocessableEntity().body(Map.of("error","Malformed or incomplete diff"));
    }
    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public ResponseEntity<Map<String,String>> handleStatus(org.springframework.web.server.ResponseStatusException ex){
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("error",ex.getReason()==null?"Request rejected":com.yumu.reviewpilot.config.SecretRedactor.redact(ex.getReason())));
    }

    @ExceptionHandler(GitHubApiException.class)
    public ResponseEntity<Map<String, String>> handleGitHub(GitHubApiException ex) {
        HttpStatus status = switch (ex.status()) {
            case 404 -> HttpStatus.NOT_FOUND;
            case 413 -> HttpStatus.PAYLOAD_TOO_LARGE;
            case 422 -> HttpStatus.UNPROCESSABLE_ENTITY;
            default -> HttpStatus.BAD_GATEWAY;
        };
        return ResponseEntity.status(status).body(Map.of("error", com.yumu.reviewpilot.config.SecretRedactor.redact(ex.getMessage())));
    }

    @ExceptionHandler(WebhookException.class)
    public ResponseEntity<Map<String, String>> handleWebhook(WebhookException ex) {
        return ResponseEntity.status(HttpStatus.valueOf(ex.status()))
                .body(Map.of("error", com.yumu.reviewpilot.config.SecretRedactor.redact(ex.getMessage())));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> handleConflict(IllegalStateException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", com.yumu.reviewpilot.config.SecretRedactor.redact(ex.getMessage())));
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String,String>> handleMalformedJson(org.springframework.http.converter.HttpMessageNotReadableException ex){return ResponseEntity.badRequest().body(Map.of("error","Malformed request JSON"));}

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> handleValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(error -> error.getField() + " " + error.getDefaultMessage())
                .orElse("Validation failed");
        return ResponseEntity.badRequest().body(Map.of("error", message));
    }
}
