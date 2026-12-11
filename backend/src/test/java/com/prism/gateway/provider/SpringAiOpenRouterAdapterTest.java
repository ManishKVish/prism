package com.prism.gateway.provider;

import com.prism.gateway.config.GatewayConfig;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Runs the Spring AI adapter against a local server that speaks the OpenRouter
 * (OpenAI) wire format, so the SDK path is checked without a real key or the
 * internet.
 */
class SpringAiOpenRouterAdapterTest {

    private static final String COMPLETION = "{\"id\":\"chatcmpl-test\",\"object\":\"chat.completion\","
            + "\"created\":1,\"model\":\"openai/gpt-5-mini\","
            + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\","
            + "\"content\":\"Hello from the test provider\"},\"finish_reason\":\"stop\"}],"
            + "\"usage\":{\"prompt_tokens\":11,\"completion_tokens\":6,\"total_tokens\":17}}";

    /** OpenRouter sends one JSON object per data line, so the fixture must too. */
    private static final String STREAM = "data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,"
            + "\"model\":\"openai/gpt-5-mini\",\"choices\":[{\"index\":0,"
            + "\"delta\":{\"role\":\"assistant\",\"content\":\"Hel\"},\"finish_reason\":null}]}\n\n"
            + "data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,"
            + "\"model\":\"openai/gpt-5-mini\",\"choices\":[{\"index\":0,"
            + "\"delta\":{\"content\":\"lo\"},\"finish_reason\":\"stop\"}]}\n\n"
            + "data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,"
            + "\"model\":\"openai/gpt-5-mini\",\"choices\":[],"
            + "\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":2,\"total_tokens\":11}}\n\n"
            + "data: [DONE]\n\n";

    /** A valid first chunk, then a chunk that is not JSON: a mid-stream break. */
    private static final String BROKEN_STREAM = "data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,"
            + "\"model\":\"openai/gpt-5-mini\",\"choices\":[{\"index\":0,"
            + "\"delta\":{\"content\":\"Hel\"},\"finish_reason\":null}]}\n\n"
            + "data: this-is-not-json\n\n";

    private static final String FIRST_CHUNK = "data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,"
            + "\"model\":\"openai/gpt-5-mini\",\"choices\":[{\"index\":0,"
            + "\"delta\":{\"content\":\"Hel\"},\"finish_reason\":null}]}\n\n";

    private HttpServer server;
    private int status = 200;
    private boolean brokenStream;
    /** Held before any byte goes out, so the client sees a provider that never starts. */
    private long stallMs;
    /** Sent after one flushed chunk, so the connection stays open but goes quiet. */
    private long stallAfterFirstChunkMs;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", this::handle);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        if (stallMs > 0) {
            try {
                Thread.sleep(stallMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        String request;
        try (InputStream body = exchange.getRequestBody()) {
            request = new String(body.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (status != 200) {
            byte[] error = "{\"error\":{\"message\":\"rate limited by test\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, error.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(error);
            }
            return;
        }
        boolean streaming = request.contains("\"stream\":true");
        if (streaming && stallAfterFirstChunkMs > 0) {
            // Chunked response: one event, then silence on an open connection.
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(FIRST_CHUNK.getBytes(StandardCharsets.UTF_8));
                out.flush();
                sleepQuietly(stallAfterFirstChunkMs);
            }
            return;
        }
        String fixture = !streaming ? COMPLETION : brokenStream ? BROKEN_STREAM : STREAM;
        byte[] payload = fixture.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type",
                streaming ? "text/event-stream" : "application/json");
        exchange.sendResponseHeaders(200, payload.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(payload);
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private SpringAiOpenRouterAdapter adapter() {
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        GatewayConfig.ProviderConfig provider = new GatewayConfig.ProviderConfig(
                "openrouter", baseUrl, "test-key-not-a-secret", "OPENROUTER_API_KEY",
                List.of("openai/gpt-5-mini"), "spring-ai");
        return new SpringAiOpenRouterAdapter(provider, new ObjectMapper(), Duration.ofSeconds(20));
    }

    private UpstreamCall call() {
        return new UpstreamCall("openai/gpt-5-mini", Map.of(
                "messages", List.of(Map.of("role", "user", "content", "Say hello"))));
    }

    private UpstreamCall streamCall() {
        return new UpstreamCall("openai/gpt-5-mini", Map.of(
                "messages", List.of(Map.of("role", "user", "content", "Say hello")),
                "stream", true));
    }

    @Test
    void completesThroughSpringAi() {
        CompletionResult result = adapter().complete(call(), Duration.ofSeconds(20));

        assertThat(result.content()).isEqualTo("Hello from the test provider");
        assertThat(result.promptTokens()).isEqualTo(11);
        assertThat(result.completionTokens()).isEqualTo(6);
    }

    @Test
    void streamsOpenAiShapedChunks() throws IOException {
        LineSource stream = adapter().openStream(call(), Duration.ofSeconds(20));
        List<String> lines = new ArrayList<>();
        try (stream) {
            String line;
            while ((line = stream.nextLine()) != null) {
                lines.add(line);
            }
        }

        String joined = String.join("\n", lines);
        assertThat(joined).contains("\"Hel\"").contains("\"lo\"");
        assertThat(joined).contains("[DONE]");
        assertThat(joined).contains("\"prompt_tokens\":9").contains("\"completion_tokens\":2");
    }

    @Test
    void mapsProviderErrorsToUpstreamExceptions() {
        status = 429;

        assertThatThrownBy(() -> adapter().complete(call(), Duration.ofSeconds(20)))
                .isInstanceOf(UpstreamException.class)
                .satisfies(error -> {
                    UpstreamException upstream = (UpstreamException) error;
                    assertThat(upstream.status()).isEqualTo(429);
                    assertThat(upstream.isTransient()).isTrue();
                });
    }

    @Test
    void streamErrorBeforeFirstChunkFailsOver() {
        status = 429;

        assertThatThrownBy(() -> adapter().openStream(streamCall(), Duration.ofSeconds(20)))
                .isInstanceOf(UpstreamException.class)
                .satisfies(error -> {
                    UpstreamException upstream = (UpstreamException) error;
                    assertThat(upstream.status()).isEqualTo(429);
                    assertThat(upstream.isTransient()).isTrue();
                });
    }

    @Test
    void streamStallIsAnUpstreamTimeout504() {
        stallMs = 2_000;
        SpringAiOpenRouterAdapter adapter = adapter(); // SDK setup is not part of the timing
        long started = System.currentTimeMillis();

        assertThatThrownBy(() -> adapter.openStream(streamCall(), Duration.ofMillis(300)))
                .isInstanceOf(UpstreamException.class)
                .satisfies(error -> {
                    UpstreamException upstream = (UpstreamException) error;
                    assertThat(upstream.status()).isEqualTo(504);
                    assertThat(upstream.isTransient()).isTrue();
                    assertThat(upstream.getMessage()).contains("timed out");
                });

        // It must give up on its own timeout, not wait for the stalled server.
        assertThat(System.currentTimeMillis() - started).isLessThan(1_500);
    }

    @Test
    void stallAfterFirstChunkEndsWithAnErrorNotAHang() throws IOException {
        SpringAiOpenRouterAdapter adapter = adapter();
        // The first call carries about a second of SDK class loading. Warm it up so
        // the 300 ms timeout below measures the stream, not the JVM.
        try (LineSource warmUp = adapter.openStream(streamCall(), Duration.ofSeconds(5))) {
            while (warmUp.nextLine() != null) {
                // drain the normal fixture
            }
        }

        // A 6 s silence with a 1 s deadline: the reader must fail long before the
        // server closes, so a slow machine cannot pass this by accident.
        stallAfterFirstChunkMs = 6_000;
        LineSource stream = adapter.openStream(streamCall(), Duration.ofSeconds(1));
        long silenceStarted;
        try {
            assertThat(stream.nextLine()).contains("Hel");
            silenceStarted = System.currentTimeMillis();

            assertThatThrownBy(() -> {
                while (stream.nextLine() != null) {
                    // drain until the silence trips the deadline
                }
            }).isInstanceOf(IOException.class)
                    .hasMessageContaining("timed out");
        } finally {
            stream.close();
        }

        // Measured from the first line: a slow SDK start must not hide a hang.
        assertThat(System.currentTimeMillis() - silenceStarted).isLessThan(4_000);
    }

    @Test
    void midStreamErrorReachesTheReader() throws IOException {
        brokenStream = true;
        LineSource stream = adapter().openStream(streamCall(), Duration.ofSeconds(20));
        try {
            assertThatThrownBy(() -> {
                while (stream.nextLine() != null) {
                    // drain until the break
                }
            }).isInstanceOf(IOException.class);
        } finally {
            stream.close();
        }
    }
}
