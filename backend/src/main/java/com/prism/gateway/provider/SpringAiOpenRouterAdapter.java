package com.prism.gateway.provider;

import com.openai.client.OpenAIClientAsyncImpl;
import com.openai.client.OpenAIClientImpl;
import com.openai.core.ClientOptions;
import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIServiceException;
import com.prism.gateway.config.GatewayConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.http.okhttp.SpringAiOpenAiHttpClient;
import reactor.core.Disposable;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * A real upstream driven by Spring AI's OpenAI client, pointed at OpenRouter.
 *
 * <p>OpenRouter speaks the OpenAI protocol, so the wire format is identical to
 * the mock providers. The difference is that this adapter uses Spring AI's
 * {@link OpenAiChatModel} instead of hand-rolled HTTP, which is the path the
 * capstone asks for. The gateway keeps its own retry, failover and metering, so
 * the SDK's retries are turned off.
 *
 * <p>The API key comes from the environment variable named in the gateway
 * config. It is never read from the config file, and never logged.
 */
public class SpringAiOpenRouterAdapter implements ProviderAdapter {

    private static final Logger log = LoggerFactory.getLogger(SpringAiOpenRouterAdapter.class);

    private final GatewayConfig.ProviderConfig provider;
    private final OpenAiChatModel model;
    private final ObjectMapper mapper;

    public SpringAiOpenRouterAdapter(GatewayConfig.ProviderConfig provider, ObjectMapper mapper,
                                     Duration callTimeout) {
        this.provider = provider;
        this.mapper = mapper;
        ClientOptions clientOptions = new ClientOptions.Builder()
                .httpClient(SpringAiOpenAiHttpClient.builder().timeout(callTimeout).build())
                .apiKey(provider.apiKey())
                .baseUrl(provider.baseUrl())
                .timeout(callTimeout)
                .maxRetries(0)
                .build();
        this.model = OpenAiChatModel.builder()
                .openAiClient(new OpenAIClientImpl(clientOptions))
                .openAiClientAsync(new OpenAIClientAsyncImpl(clientOptions))
                .options(OpenAiChatOptions.builder()
                        .model(provider.models().isEmpty() ? "" : provider.models().getFirst())
                        .streamUsage(true)
                        .build())
                .build();
        log.info("Spring AI adapter ready for {} at {} (models: {})",
                provider.name(), provider.baseUrl(), provider.models());
    }

    @Override
    public String name() {
        return provider.name();
    }

    @Override
    public CompletionResult complete(UpstreamCall call, Duration timeout) {
        Prompt prompt = prompt(call);
        long started = System.nanoTime();
        ChatResponse response = call(prompt, timeout);
        long latencyMs = (System.nanoTime() - started) / 1_000_000;

        String content = textOf(response);
        Usage usage = response.getMetadata() == null ? null : response.getMetadata().getUsage();
        int promptTokens = usage != null && usage.getPromptTokens() != null
                ? usage.getPromptTokens() : estimateTokens(prompt.getContents());
        int completionTokens = usage != null && usage.getCompletionTokens() != null
                ? usage.getCompletionTokens() : estimateTokens(content);
        if (usage == null) {
            log.debug("{} returned no usage; token counts are estimates", provider.name());
        }
        String id = response.getMetadata() != null && response.getMetadata().getId() != null
                ? response.getMetadata().getId() : "chatcmpl-" + provider.name();
        return new CompletionResult(id, content, promptTokens, completionTokens, latencyMs);
    }

    @Override
    public LineSource openStream(UpstreamCall call, Duration timeout) {
        Prompt prompt = prompt(call);
        SpringAiLineSource source = new SpringAiLineSource(timeout);
        StringBuilder seen = new StringBuilder();
        boolean[] usageSeen = {false};
        int[] tokens = {0, 0};

        Disposable subscription = model.stream(prompt)
                .timeout(timeout)
                .subscribe(
                        response -> {
                            String delta = textOf(response);
                            seen.append(delta);
                            Usage usage = response.getMetadata() == null ? null : response.getMetadata().getUsage();
                            if (usage != null && usage.getPromptTokens() != null
                                    && usage.getCompletionTokens() != null) {
                                usageSeen[0] = true;
                                tokens[0] = usage.getPromptTokens();
                                tokens[1] = usage.getCompletionTokens();
                            }
                            if (!delta.isEmpty()) {
                                source.offer(chunk(call.model(), delta, null, null));
                            }
                        },
                        error -> source.fail(asUpstreamFailure(error)),
                        () -> {
                            if (!usageSeen[0]) {
                                // OpenRouter does not always send usage on a stream.
                                // Estimate so metering is not silently zero; see docs.
                                tokens[0] = estimateTokens(prompt.getContents());
                                tokens[1] = estimateTokens(seen.toString());
                                log.debug("{} stream had no usage; estimated {} prompt / {} completion tokens",
                                        provider.name(), tokens[0], tokens[1]);
                            }
                            source.offer(chunk(call.model(), "", tokens[0], tokens[1]));
                            source.offer("data: [DONE]");
                            source.complete();
                        });
        source.bind(subscription);
        try {
            // The stream's own timeout decides. Waiting a little longer here lets
            // its precise failure through instead of a generic "did not start"
            // message from a second timer racing the first.
            source.awaitFirst(timeout.plusSeconds(2));
        } catch (RuntimeException e) {
            source.close();
            throw asUpstreamFailure(e);
        }
        return source;
    }

    private ChatResponse call(Prompt prompt, Duration timeout) {
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            Future<ChatResponse> future = executor.submit(() -> model.call(prompt));
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new UpstreamException(504, true, "Provider " + provider.name() + " timed out", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpstreamException(504, true, "Provider call interrupted", e);
        } catch (ExecutionException e) {
            throw asUpstreamFailure(e.getCause());
        } finally {
            executor.shutdownNow();
        }
    }

    private Prompt prompt(UpstreamCall call) {
        List<Message> messages = new ArrayList<>();
        if (call.requestBody().get("messages") instanceof List<?> raw) {
            for (Object item : raw) {
                if (!(item instanceof Map<?, ?> message)) {
                    continue;
                }
                String role = String.valueOf(message.get("role")).toLowerCase();
                String text = message.get("content") == null ? "" : String.valueOf(message.get("content"));
                switch (role) {
                    case "system", "developer" -> messages.add(new SystemMessage(text));
                    case "assistant" -> messages.add(new AssistantMessage(text));
                    case "user" -> messages.add(new UserMessage(text));
                    default -> throw new UpstreamException(400, false,
                            "Provider " + provider.name() + " cannot carry role '" + role + "'");
                }
            }
        }
        if (messages.isEmpty()) {
            throw new UpstreamException(400, false, "No messages to send to " + provider.name());
        }

        OpenAiChatOptions.Builder options = OpenAiChatOptions.builder()
                .model(call.model())
                .streamUsage(true);
        if (call.requestBody().get("temperature") instanceof Number temperature) {
            options.temperature(temperature.doubleValue());
        }
        if (call.requestBody().get("max_tokens") instanceof Number maxTokens) {
            options.maxTokens(maxTokens.intValue());
        }
        return new Prompt(messages, options.build());
    }

    /** One OpenAI-shaped SSE chunk carrying a delta and, when known, usage. */
    private String chunk(String modelName, String delta, Integer promptTokens, Integer completionTokens) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", "chatcmpl-" + provider.name());
        body.put("object", "chat.completion.chunk");
        body.put("created", Instant.now().getEpochSecond());
        body.put("model", modelName);
        Map<String, Object> deltaBody = new LinkedHashMap<>();
        if (!delta.isEmpty()) {
            deltaBody.put("content", delta);
        }
        Map<String, Object> choice = new LinkedHashMap<>();
        choice.put("index", 0);
        choice.put("delta", deltaBody);
        choice.put("finish_reason", promptTokens != null ? "stop" : null);
        body.put("choices", List.of(choice));
        if (promptTokens != null && completionTokens != null) {
            Map<String, Object> usage = new LinkedHashMap<>();
            usage.put("prompt_tokens", promptTokens);
            usage.put("completion_tokens", completionTokens);
            usage.put("total_tokens", promptTokens + completionTokens);
            body.put("usage", usage);
        }
        try {
            return "data: " + mapper.writeValueAsString(body);
        } catch (RuntimeException e) {
            throw new UpstreamException(500, false, "Cannot serialise stream chunk: " + e.getMessage(), e);
        }
    }

    private String textOf(ChatResponse response) {
        if (response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    /** Rough count for providers that send no usage: about four characters per token. */
    private static int estimateTokens(String text) {
        return text == null || text.isEmpty() ? 0 : (text.length() + 3) / 4;
    }

    /**
     * The async client and Reactor wrap failures, so the useful error is often a
     * cause, not the top exception. The HTTP status is kept when one is present:
     * a 429 must stay 429 so the gateway treats it as rate limiting.
     */
    private UpstreamException asUpstreamFailure(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < 8; depth++) {
            if (current instanceof UpstreamException upstream) {
                return upstream;
            }
            if (current instanceof OpenAIServiceException status) {
                return statusFailure(status.statusCode(), status.getMessage(), error);
            }
            if (current instanceof OpenAIIoException) {
                String message = String.valueOf(current.getMessage());
                int code = message.toLowerCase().contains("timeout") ? 504 : 502;
                return new UpstreamException(code, true,
                        "Provider " + provider.name() + " is unreachable: " + firstLine(message), error);
            }
            if (current instanceof TimeoutException) {
                // Reactor's per-item timeout on the stream, not an HTTP status.
                return new UpstreamException(504, true, "Provider " + provider.name() + " timed out", error);
            }
            Throwable next = current.getCause();
            if (next == current) {
                break;
            }
            current = next;
        }
        return new UpstreamException(502, true,
                "Provider " + provider.name() + " failed: " + firstLine(String.valueOf(error.getMessage())), error);
    }

    private UpstreamException statusFailure(int code, String message, Throwable cause) {
        boolean transientFailure = code == 408 || code == 429 || code >= 500;
        return new UpstreamException(code, transientFailure,
                "Provider " + provider.name() + " returned " + code + ": " + firstLine(message), cause);
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "unknown error";
        }
        int newline = message.indexOf('\n');
        String line = newline < 0 ? message : message.substring(0, newline);
        return line.length() > 200 ? line.substring(0, 200) : line;
    }
}
