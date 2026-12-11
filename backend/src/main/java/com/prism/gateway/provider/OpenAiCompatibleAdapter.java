package com.prism.gateway.provider;

import com.prism.gateway.config.GatewayConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Adapter for any OpenAI-compatible provider: the provided mocks, OpenRouter,
 * or a local model server. Only base URL, key and model name change.
 */
public class OpenAiCompatibleAdapter implements ProviderAdapter {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleAdapter.class);

    private final GatewayConfig.ProviderConfig config;
    private final HttpClient http;
    private final ObjectMapper mapper;

    public OpenAiCompatibleAdapter(GatewayConfig.ProviderConfig config, ObjectMapper mapper, Duration connectTimeout) {
        this.config = config;
        this.mapper = mapper;
        this.http = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    @Override
    public String name() {
        return config.name();
    }

    @Override
    public CompletionResult complete(UpstreamCall call, Duration timeout) {
        long started = System.nanoTime();
        HttpRequest request = request(call, timeout);
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            throw new UpstreamException(504, true, "Provider " + config.name() + " timed out");
        } catch (ConnectException e) {
            throw new UpstreamException(502, true, "Provider " + config.name() + " is unreachable");
        } catch (IOException e) {
            throw new UpstreamException(502, true, "Provider " + config.name() + " failed: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpstreamException(502, true, "Provider call interrupted");
        }
        long latencyMs = (System.nanoTime() - started) / 1_000_000;
        if (response.statusCode() / 100 != 2) {
            throw failure(response.statusCode(), response.body());
        }

        Map<String, Object> body = parse(response.body());
        String content = contentOf(body);
        int promptTokens = intAt(body, "usage", "prompt_tokens");
        int completionTokens = intAt(body, "usage", "completion_tokens");
        String id = String.valueOf(body.getOrDefault("id", "chatcmpl-unknown"));
        return new CompletionResult(id, content, promptTokens, completionTokens, latencyMs);
    }

    @Override
    public UpstreamStream openStream(UpstreamCall call, Duration timeout) {
        HttpRequest request = request(call, timeout);
        HttpResponse<java.io.InputStream> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (HttpTimeoutException e) {
            throw new UpstreamException(504, true, "Provider " + config.name() + " timed out");
        } catch (ConnectException e) {
            throw new UpstreamException(502, true, "Provider " + config.name() + " is unreachable");
        } catch (IOException e) {
            throw new UpstreamException(502, true, "Provider " + config.name() + " failed: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpstreamException(502, true, "Provider call interrupted");
        }
        if (response.statusCode() / 100 != 2) {
            String body;
            try (var stream = response.body()) {
                body = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                body = "";
            }
            throw failure(response.statusCode(), body);
        }
        return new UpstreamStream(response.body());
    }

    private HttpRequest request(UpstreamCall call, Duration timeout) {
        Map<String, Object> body = new java.util.LinkedHashMap<>(call.requestBody());
        body.put("model", call.model());
        String json;
        try {
            json = mapper.writeValueAsString(body);
        } catch (RuntimeException e) {
            throw new UpstreamException(500, false, "Cannot serialise upstream request: " + e.getMessage());
        }
        String base = config.baseUrl().endsWith("/") ? config.baseUrl() : config.baseUrl() + "/";
        URI uri = URI.create(base + "chat/completions");
        return HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + config.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
    }

    private UpstreamException failure(int status, String body) {
        boolean transientFailure = status == 408 || status == 429 || status >= 500;
        String message = "Provider " + config.name() + " returned " + status;
        String providerMessage = extractErrorMessage(body);
        if (providerMessage != null) {
            message = message + ": " + providerMessage;
        }
        return new UpstreamException(status, transientFailure, message);
    }

    private String extractErrorMessage(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            Map<String, Object> parsed = parse(body);
            if (parsed.get("error") instanceof Map<?, ?> error) {
                Object message = error.get("message");
                return message == null ? null : String.valueOf(message);
            }
        } catch (RuntimeException e) {
            log.debug("Upstream error body was not JSON", e);
        }
        return body.length() > 200 ? body.substring(0, 200) : body;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parse(String json) {
        Object parsed = mapper.readValue(json, Map.class);
        if (parsed instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        throw new UpstreamException(502, false, "Upstream returned a non-object body");
    }

    private String contentOf(Map<String, Object> body) {
        Object choices = body.get("choices");
        if (choices instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> choice) {
            if (choice.get("message") instanceof Map<?, ?> message && message.get("content") != null) {
                return String.valueOf(message.get("content"));
            }
        }
        return "";
    }

    private int intAt(Map<String, Object> body, String section, String field) {
        if (body.get(section) instanceof Map<?, ?> map && map.get(field) instanceof Number number) {
            return number.intValue();
        }
        return 0;
    }
}
