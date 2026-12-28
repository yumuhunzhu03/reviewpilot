package com.yumu.reviewpilot.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yumu.reviewpilot.config.LlmProperties;
import com.yumu.reviewpilot.diff.LineType;
import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.diff.ParsedFile;
import com.yumu.reviewpilot.diff.ParsedLine;
import com.yumu.reviewpilot.domain.Severity;
import com.yumu.reviewpilot.rule.FindingDraft;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * LLM reviewer for OpenAI-compatible chat-completions APIs (DeepSeek by
 * default). The model must return structured JSON findings; every finding
 * is then validated against the parsed diff. Findings that reference a
 * file or line which does not exist in the change are dropped, which is
 * the main defence against hallucinated review comments.
 */
@Component
public class OpenAiCompatibleLlmReviewer {

    static final String PROMPT_VERSION = "review-v1";
    static final String RULE_ID = "llm-review";

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleLlmReviewer.class);

    private static final String SYSTEM_PROMPT = """
            You are a senior code reviewer. Review the supplied diff and report only real defects:
            logic errors, null handling, concurrency issues, resource leaks, security problems,
            broken error handling, and framework misuse (for example Spring transaction or injection mistakes).
            Do not report style preferences, formatting, or issues already obvious from the diff metadata.
            Reply with ONLY a JSON object, no markdown fences, in exactly this shape:
            {"findings":[{"filePath":"src/App.java","lineNumber":12,"severity":"WARNING","title":"Short title","message":"Why this is a defect","suggestion":"How to fix it"}]}
            severity must be one of INFO, WARNING, ERROR, CRITICAL.
            filePath and lineNumber must reference a line shown in the diff with that exact new-file line number.
            If there are no real defects, return {"findings":[]}.""";

    private final LlmProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public OpenAiCompatibleLlmReviewer(LlmProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.timeoutMs()))
                .build());
    }

    OpenAiCompatibleLlmReviewer(LlmProperties properties, ObjectMapper objectMapper,
                                HttpClient httpClient) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    public boolean isConfigured() {
        return properties.isConfigured();
    }

    public String model() {
        return properties.model();
    }

    public String promptVersion() {
        return PROMPT_VERSION;
    }

    public LlmReviewResult review(ParsedDiff diff) {
        long started = System.nanoTime();
        HttpRequest request = HttpRequest.newBuilder(chatCompletionsUri())
                .timeout(Duration.ofMillis(properties.timeoutMs()))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + properties.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(requestBody(diff)))
                .build();

        int maxRetries = properties.maxRetries();
        for (int attempt = 1; ; attempt++) {
            HttpResponse<String> response;
            try {
                response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            } catch (IOException e) {
                if (attempt > maxRetries) {
                    throw new LlmReviewException("LLM request failed: " + e.getMessage(), attempt, e);
                }
                log.warn("LLM review request failed ({}), retry {}/{}",
                        e.getClass().getSimpleName(), attempt, maxRetries);
                sleepBeforeRetry(attempt);
                continue;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new LlmReviewException("LLM request interrupted", attempt, e);
            }

            int status = response.statusCode();
            if (status == 200) {
                long latencyMs = Duration.ofNanos(System.nanoTime() - started).toMillis();
                return parseChatResponse(response.body(), diff, latencyMs, attempt);
            }
            boolean transientStatus = status == 429 || status >= 500;
            if (!transientStatus || attempt > maxRetries) {
                throw new LlmReviewException("LLM request failed with HTTP " + status, attempt);
            }
            log.warn("LLM review returned HTTP {}, retry {}/{}", status, attempt, maxRetries);
            sleepBeforeRetry(attempt);
        }
    }

    private void sleepBeforeRetry(int attempt) {
        long delay = properties.retryBackoffMs() * (1L << Math.min(attempt - 1, 10));
        if (delay <= 0) {
            return;
        }
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmReviewException("LLM request interrupted during retry backoff", attempt, e);
        }
    }

    private URI chatCompletionsUri() {
        String base = properties.baseUrl();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return URI.create(base + "/chat/completions");
    }

    private String requestBody(ParsedDiff diff) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", properties.model());
        root.put("temperature", 0.1);
        root.putObject("response_format").put("type", "json_object");
        ArrayNode messages = root.putArray("messages");
        messages.addObject().put("role", "system").put("content", SYSTEM_PROMPT);
        messages.addObject().put("role", "user").put("content", renderDiff(diff));
        try {
            return objectMapper.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new LlmReviewException("Failed to build LLM request", 0, e);
        }
    }

    /**
     * Renders the diff with explicit new-file line numbers so the model can
     * reference lines precisely, and so validation can check them exactly.
     */
    String renderDiff(ParsedDiff diff) {
        StringBuilder out = new StringBuilder("Review this diff. At most ")
                .append(properties.maxFindings()).append(" findings.\n");
        for (ParsedFile file : diff.files()) {
            String path = file.newPath() != null ? file.newPath() : file.oldPath();
            out.append("\nFile: ").append(path)
                    .append(" (").append(file.changeType()).append(")\n");
            if (file.binary()) {
                out.append("[binary file]\n");
                continue;
            }
            for (var hunk : file.hunks()) {
                out.append(hunk.header()).append('\n');
                for (ParsedLine line : hunk.lines()) {
                    switch (line.type()) {
                        case ADDED -> out.append('+').append(line.newLineNumber())
                                .append(": ").append(line.content()).append('\n');
                        case CONTEXT -> out.append(' ').append(line.newLineNumber())
                                .append(": ").append(line.content()).append('\n');
                        case DELETED -> out.append('-').append(line.oldLineNumber())
                                .append(": ").append(line.content()).append('\n');
                    }
                }
            }
            if (out.length() > properties.maxDiffChars()) {
                out.setLength(properties.maxDiffChars());
                out.append("\n[diff truncated for review budget]\n");
                break;
            }
        }
        return out.toString();
    }

    private LlmReviewResult parseChatResponse(String body, ParsedDiff diff,
                                              long latencyMs, int attempts) {
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (JsonProcessingException e) {
            throw new LlmReviewException("LLM returned a non-JSON response", attempts, e);
        }
        JsonNode content = root.path("choices").path(0).path("message").path("content");
        if (!content.isTextual() || content.asText().isBlank()) {
            throw new LlmReviewException("LLM response contained no message content", attempts);
        }
        ParsedFindings parsed = parseFindings(content.asText(), diff, attempts);
        String model = root.path("model").asText("");
        JsonNode usage = root.path("usage");
        return new LlmReviewResult(
                parsed.findings(),
                model.isBlank() ? properties.model() : model,
                PROMPT_VERSION,
                tokenCount(usage, "prompt_tokens", "input_tokens"),
                tokenCount(usage, "completion_tokens", "output_tokens"),
                latencyMs,
                attempts,
                parsed.dropped());
    }

    private record ParsedFindings(List<FindingDraft> findings, int dropped) {
    }

    ParsedFindings parseFindings(String text, ParsedDiff diff, int attempts) {
        JsonNode root;
        try {
            root = objectMapper.readTree(extractJsonObject(text, attempts));
        } catch (JsonProcessingException e) {
            throw new LlmReviewException("LLM findings were not valid JSON", attempts, e);
        }
        JsonNode findingsNode = root.path("findings");
        if (!findingsNode.isArray()) {
            throw new LlmReviewException("LLM findings JSON had no findings array", attempts);
        }

        Map<String, ParsedFile> filesByPath = new LinkedHashMap<>();
        for (ParsedFile file : diff.files()) {
            if (file.newPath() != null) {
                filesByPath.put(file.newPath(), file);
            }
        }

        List<FindingDraft> findings = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        int dropped = 0;
        for (JsonNode node : findingsNode) {
            FindingDraft draft = validate(node, filesByPath);
            if (draft == null) {
                dropped++;
                continue;
            }
            String key = draft.filePath() + "|" + draft.lineNumber() + "|"
                    + draft.title().toLowerCase(Locale.ROOT);
            if (!seen.add(key)) {
                dropped++;
                continue;
            }
            findings.add(draft);
            if (findings.size() >= properties.maxFindings()) {
                break;
            }
        }
        return new ParsedFindings(List.copyOf(findings), dropped);
    }

    private FindingDraft validate(JsonNode node, Map<String, ParsedFile> filesByPath) {
        String filePath = node.path("filePath").asText("").strip();
        ParsedFile file = filesByPath.get(filePath);
        if (file == null || !node.path("lineNumber").isIntegralNumber()) {
            return null;
        }
        int lineNumber = node.path("lineNumber").intValue();
        if (!file.reviewableLineNumbers().contains(lineNumber)) {
            return null;
        }
        Severity severity;
        try {
            severity = Severity.valueOf(node.path("severity").asText("").strip()
                    .toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
        String title = cap(node.path("title").asText(""), 255);
        String message = cap(node.path("message").asText(""), 2000);
        if (title.isBlank() || message.isBlank()) {
            return null;
        }
        String suggestion = cap(node.path("suggestion").asText(""), 1000);
        return new FindingDraft(
                RULE_ID,
                severity,
                filePath,
                lineNumber,
                title,
                message,
                evidenceFor(file, lineNumber),
                suggestion.isBlank() ? null : suggestion);
    }

    private static String evidenceFor(ParsedFile file, int lineNumber) {
        return file.hunks().stream()
                .flatMap(hunk -> hunk.lines().stream())
                .filter(line -> line.type() != LineType.DELETED
                        && line.newLineNumber() != null
                        && line.newLineNumber() == lineNumber)
                .map(line -> cap(line.content().strip(), 240))
                .findFirst()
                .orElse(null);
    }

    private static String cap(String value, int max) {
        String cleaned = value == null ? "" : value.replaceAll("\\s+", " ").strip();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max).strip();
    }

    private static String extractJsonObject(String text, int attempts) {
        if (text == null) {
            throw new LlmReviewException("LLM returned empty content", attempts);
        }
        String cleaned = text.strip()
                .replaceAll("(?s)^```(?:json)?\\s*", "")
                .replaceAll("(?s)\\s*```$", "")
                .strip();
        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new LlmReviewException("LLM findings contained no JSON object", attempts);
        }
        return cleaned.substring(start, end + 1);
    }

    private static Integer tokenCount(JsonNode usage, String primary, String fallback) {
        JsonNode node = usage.path(primary);
        if (!node.isNumber()) {
            node = usage.path(fallback);
        }
        return node.isNumber() ? node.intValue() : null;
    }
}
