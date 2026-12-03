package vn.rikkei.helpdesk.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vn.rikkei.helpdesk.common.BusinessException;

@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);

    private record ChatMessage(String role, String content) {
    }

    private record ChatCompletionRequest(String model, List<ChatMessage> messages) {
    }

    static class BadAiOutputException extends RuntimeException {
        BadAiOutputException(String message) {
            super(message);
        }
    }

    private final LlmProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public LlmClient(LlmProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        int connectTimeoutSec = Math.max(1, properties.getTimeoutSeconds());
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(connectTimeoutSec))
                .build();
    }

    public String chat(String systemPrompt, String userMessage) {
        URI endpoint = resolveEndpoint();
        String model = properties.getModel();
        if (model == null || model.isBlank()) {
            log.warn("LLM model is not configured");
            throw aiUnavailable();
        }

        String apiKey = properties.getApiKey() == null ? "" : properties.getApiKey();
        if (hasInvalidHeaderChars(apiKey)) {
            log.warn("LLM API key contains invalid HTTP header characters");
            throw aiUnavailable();
        }
        int timeoutSec = Math.max(1, properties.getTimeoutSeconds());

        String requestBody;
        try {
            ChatCompletionRequest payload = new ChatCompletionRequest(
                    model,
                    List.of(
                            new ChatMessage("system", systemPrompt),
                            new ChatMessage("user", userMessage)));
            requestBody = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            log.error("Failed to serialize LLM request payload", ex);
            throw aiUnavailable();
        }

        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(timeoutSec))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException ex) {
            log.warn("Invalid LLM HTTP request configuration: {}", ex.getClass().getSimpleName());
            throw aiUnavailable();
        }

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException ex) {
            log.warn("LLM request timed out after {}s", timeoutSec);
            throw aiUnavailable();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("LLM request interrupted");
            throw aiUnavailable();
        } catch (IOException ex) {
            log.warn("LLM transport error: {}", ex.getClass().getSimpleName());
            throw aiUnavailable();
        }

        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            log.warn("LLM endpoint returned HTTP {}", status);
            throw aiUnavailable();
        }

        return extractAssistantContent(response.body());
    }

    private URI resolveEndpoint() {
        String baseUrl = properties.getBaseUrl();
        if (baseUrl == null || baseUrl.isBlank()) {
            log.warn("LLM base URL is not configured");
            throw aiUnavailable();
        }
        String normalized = baseUrl.trim().replaceAll("/+$", "");
        URI uri;
        try {
            uri = URI.create(normalized + "/chat/completions");
        } catch (IllegalArgumentException ex) {
            log.warn("Invalid LLM base URL configuration");
            throw aiUnavailable();
        }
        String scheme = uri.getScheme();
        if (scheme == null
                || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                || uri.getHost() == null
                || uri.getHost().isBlank()) {
            log.warn("LLM base URL must have a valid http or https scheme and host");
            throw aiUnavailable();
        }
        return uri;
    }

    private boolean hasInvalidHeaderChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                return true;
            }
        }
        return false;
    }

    private String extractAssistantContent(String body) {
        if (body == null || body.isBlank()) {
            throw new BadAiOutputException("Empty LLM response body");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (JsonProcessingException ex) {
            throw new BadAiOutputException("LLM outer response is not valid JSON");
        }

        if (root.isObject() && root.has("error") && !root.has("choices")) {
            log.warn("LLM response returned error payload");
            throw aiUnavailable();
        }

        JsonNode contentNode = root.path("choices").path(0).path("message").path("content");
        if (!contentNode.isTextual() || contentNode.asText().isBlank()) {
            throw new BadAiOutputException("Missing choices[0].message.content in LLM response");
        }
        return contentNode.asText();
    }

    private BusinessException aiUnavailable() {
        return new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE",
                "Dịch vụ AI tạm thời không khả dụng");
    }
}
