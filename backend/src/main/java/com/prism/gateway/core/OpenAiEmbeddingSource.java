package com.prism.gateway.core;

import com.openai.client.OpenAIClientImpl;
import com.openai.core.ClientOptions;
import com.prism.gateway.config.GatewayConfig;
import com.prism.gateway.config.PrismSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.ai.openai.http.okhttp.SpringAiOpenAiHttpClient;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * A real embedding model behind {@link EmbeddingSource}.
 *
 * <p>It reuses the provider entry that already serves chat (OpenRouter), so the
 * key in {@code OPENROUTER_API_KEY} is the only credential needed. The model is
 * {@code openai/text-embedding-3-small} at 1536 numbers by default.
 *
 * <p>The source switches itself off — and the gateway then uses the word
 * matcher — when it is disabled in config, when the provider has no key, or
 * when a single call fails. This is a cache optimization, so it must never fail
 * a request.
 */
@Component
public class OpenAiEmbeddingSource implements EmbeddingSource {

    private static final Logger log = LoggerFactory.getLogger(OpenAiEmbeddingSource.class);

    private final String modelId;
    private final int dimensions;
    private final Duration timeout;
    private final EmbeddingModel model;

    public OpenAiEmbeddingSource(GatewayConfig config, PrismSettings settings) {
        this.modelId = settings.cacheEmbeddingModel();
        this.dimensions = settings.cacheEmbeddingDimensions();
        this.timeout = Duration.ofMillis(settings.cacheEmbeddingTimeoutMs());

        if (!settings.cacheEmbeddingEnabled()) {
            this.model = null;
            log.info("Semantic cache embeddings are off; the word matcher is used");
            return;
        }
        GatewayConfig.ProviderConfig provider = config.providers().get(settings.cacheEmbeddingProvider());
        if (provider == null) {
            this.model = null;
            log.warn("Semantic cache embeddings are on but provider '{}' is not configured; "
                    + "the word matcher is used", settings.cacheEmbeddingProvider());
            return;
        }
        if (provider.apiKey() == null || provider.apiKey().isBlank()) {
            this.model = null;
            log.warn("Semantic cache embeddings are on but {} is not set; the word matcher is used",
                    provider.apiKeyEnv() == null ? "the provider key" : provider.apiKeyEnv());
            return;
        }
        ClientOptions clientOptions = new ClientOptions.Builder()
                .httpClient(SpringAiOpenAiHttpClient.builder().timeout(timeout).build())
                .apiKey(provider.apiKey())
                .baseUrl(provider.baseUrl())
                .timeout(timeout)
                .maxRetries(0)
                .build();
        this.model = OpenAiEmbeddingModel.builder()
                .openAiClient(new OpenAIClientImpl(clientOptions))
                .options(OpenAiEmbeddingOptions.builder()
                        .model(modelId)
                        .dimensions(dimensions)
                        .build())
                .build();
        log.info("Semantic cache embeddings ready: {} ({} dimensions) via {}, threshold {}",
                modelId, dimensions, provider.name(), settings.cacheEmbeddingThreshold());
    }

    @Override
    public String modelId() {
        return modelId;
    }

    @Override
    public boolean available() {
        return model != null;
    }

    @Override
    public float[] embed(String text) {
        EmbeddingModel ready = model;
        if (ready == null) {
            throw new IllegalStateException("Semantic cache embeddings are off");
        }
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            Future<float[]> future = executor.submit(() -> ready.embed(text));
            float[] vector = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (vector == null || vector.length == 0) {
                throw new IllegalStateException("The embedding provider returned no vector");
            }
            if (vector.length != dimensions) {
                throw new IllegalStateException("The embedding provider returned " + vector.length
                        + " numbers, expected " + dimensions + " for " + modelId);
            }
            return vector;
        } catch (TimeoutException e) {
            throw new IllegalStateException("The embedding call timed out after " + timeout.toMillis() + " ms", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The embedding call was interrupted", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new IllegalStateException("The embedding call failed: " + cause.getMessage(), cause);
        } finally {
            executor.shutdownNow();
        }
    }
}
