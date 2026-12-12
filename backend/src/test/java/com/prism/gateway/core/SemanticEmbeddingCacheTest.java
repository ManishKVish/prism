package com.prism.gateway.core;

import com.prism.gateway.config.PrismSettings;
import com.prism.gateway.domain.CacheEntryEntity;
import com.prism.gateway.domain.CacheEntryRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The cache with a real embedding source. No network: a fake source returns
 * fixed vectors, so the matching and the fallback can both be checked.
 */
class SemanticEmbeddingCacheTest {

    private static final String KEY = "pk-embedding-test";
    private static final String MODEL = "fast";
    private static final String SEMANTIC = "openai/text-embedding-3-small";

    /** A source that answers with a fixed vector, or throws, per test. */
    private static final class FakeSource implements EmbeddingSource {
        private final float[] vector;
        private final RuntimeException failure;

        private FakeSource(float[] vector, RuntimeException failure) {
            this.vector = vector;
            this.failure = failure;
        }

        @Override
        public String modelId() {
            return SEMANTIC;
        }

        @Override
        public boolean available() {
            return true;
        }

        @Override
        public float[] embed(String text) {
            if (failure != null) {
                throw failure;
            }
            return vector;
        }
    }

    private final ObjectMapper mapper = new ObjectMapper();
    private final LexicalEmbedding lexical = new LexicalEmbedding();

    private PrismSettings settings() {
        return new PrismSettings(".", "", "", 480, 8000, 2000, 3, 200, 24, 500,
                false, "openrouter", SEMANTIC, 4, 0.79, 2500, false);
    }

    private SemanticCacheService service(CacheEntryRepository repository, EmbeddingSource source) {
        return new SemanticCacheService(repository, lexical, new SemanticScorer(lexical), source,
                settings(), mapper);
    }

    private CacheEntryEntity row(String prompt, String embeddingModel, float[] vector) {
        return new CacheEntryEntity("row-" + embeddingModel + "-" + prompt.hashCode(), KEY, MODEL,
                String.join(" ", lexical.tokenise(prompt)), embeddingModel,
                mapper.writeValueAsString(vector), "{}", "chatcmpl-x",
                Instant.now().plus(1, ChronoUnit.HOURS));
    }

    @Test
    void similarMeaningIsAHitAboveTheEmbeddingThreshold() {
        CacheEntryRepository repository = mock(CacheEntryRepository.class);
        CacheEntryEntity stored = row("India's capital", SEMANTIC, new float[]{1, 0, 0, 0});
        when(repository.findExact(anyString(), anyString(), anyString(), any())).thenReturn(List.of());
        when(repository.findCandidates(anyString(), anyString(), any(), eq(SEMANTIC)))
                .thenReturn(List.of(stored));
        // cosine 0.81, the measured score of "capital of India" against "India's capital"
        SemanticCacheService cache = service(repository, new FakeSource(new float[]{0.81f, 0.586f, 0, 0}, null));

        Optional<SemanticCacheService.Hit> hit = cache.lookup(KEY, MODEL, "capital of India", 0.85).hit();

        assertThat(hit).isPresent();
        assertThat(hit.get().match()).isEqualTo("semantic");
        assertThat(hit.get().score()).isBetween(0.80, 0.82);
    }

    @Test
    void differentQuestionStaysBelowTheEmbeddingThreshold() {
        CacheEntryRepository repository = mock(CacheEntryRepository.class);
        CacheEntryEntity stored = row("India's capital", SEMANTIC, new float[]{1, 0, 0, 0});
        when(repository.findExact(anyString(), anyString(), anyString(), any())).thenReturn(List.of());
        when(repository.findCandidates(anyString(), anyString(), any(), eq(SEMANTIC)))
                .thenReturn(List.of(stored));
        // cosine 0.77, the measured score of the two-factor near-miss
        SemanticCacheService cache = service(repository, new FakeSource(new float[]{0.77f, 0.638f, 0, 0}, null));

        assertThat(cache.lookup(KEY, MODEL, "reset two-factor on the dashboard", 0.85).hit())
                .isEmpty();
    }

    @Test
    void exactRepeatHitsWithoutAnEmbeddingCall() {
        CacheEntryRepository repository = mock(CacheEntryRepository.class);
        CacheEntryEntity stored = row("capital of India", SEMANTIC, new float[]{1, 0, 0, 0});
        when(repository.findExact(anyString(), anyString(), anyString(), any()))
                .thenReturn(List.of(stored));
        SemanticCacheService cache = service(repository, new FakeSource(new float[]{1, 0, 0, 0}, null));

        SemanticCacheService.Lookup found = cache.lookup(KEY, MODEL, "capital of India", 0.85);

        assertThat(found.hit()).isPresent();
        assertThat(found.hit().get().match()).isEqualTo("exact");
        // No probe means no embedding call: the exact path must not cost 0.9 s.
        assertThat(found.probe()).isNull();
    }

    @Test
    void failedEmbeddingFallsBackToTheWordMatcher() {
        CacheEntryRepository repository = mock(CacheEntryRepository.class);
        when(repository.findExact(anyString(), anyString(), anyString(), any())).thenReturn(List.of());
        when(repository.findCandidates(anyString(), anyString(), any(), eq("lexical")))
                .thenReturn(List.of());
        SemanticCacheService cache = service(repository,
                new FakeSource(null, new IllegalStateException("provider is down")));

        SemanticCacheService.Probe probe = cache.probe("capital of India");

        assertThat(probe.semantic()).isFalse();
        assertThat(probe.embeddingModel()).isEqualTo(SemanticCacheService.Probe.LEXICAL);
        assertThat(probe.vector()).isNotEmpty();
    }

    @Test
    void embeddingVectorIsStoredWithItsSourceId() {
        CacheEntryRepository repository = mock(CacheEntryRepository.class);
        SemanticCacheService cache = service(repository, new FakeSource(new float[]{0.81f, 0.586f, 0, 0}, null));

        SemanticCacheService.Probe probe = cache.probe("capital of India");
        cache.store(KEY, MODEL, completionWith("New Delhi."), "chatcmpl-x", probe);

        org.mockito.ArgumentCaptor<CacheEntryEntity> saved =
                org.mockito.ArgumentCaptor.forClass(CacheEntryEntity.class);
        org.mockito.Mockito.verify(repository).save(saved.capture());
        assertThat(saved.getValue().getEmbeddingModel()).isEqualTo(SEMANTIC);
        assertThat(saved.getValue().getPromptKey()).isEqualTo("capital india");
    }

    @Test
    void emptyAnswerIsNotStored() {
        CacheEntryRepository repository = mock(CacheEntryRepository.class);
        SemanticCacheService cache = service(repository, new FakeSource(new float[]{0.81f, 0.586f, 0, 0}, null));
        SemanticCacheService.Probe probe = cache.probe("capital of India");

        cache.store(KEY, MODEL, completionWith(""), "chatcmpl-x", probe);

        // A hit on this row would return an empty answer, so it must never be saved.
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never())
                .save(any(CacheEntryEntity.class));
        assertThat(cache.hasNoAnswerText(completionWith(""))).isTrue();
        assertThat(cache.hasNoAnswerText(completionWith("   \n "))).isTrue();
        assertThat(cache.hasNoAnswerText("{\"choices\":[]}")).isTrue();
        assertThat(cache.hasNoAnswerText("not json")).isTrue();
    }

    @Test
    void answerWithTextIsStillStored() {
        CacheEntryRepository repository = mock(CacheEntryRepository.class);
        SemanticCacheService cache = service(repository, new FakeSource(new float[]{0.81f, 0.586f, 0, 0}, null));
        SemanticCacheService.Probe probe = cache.probe("capital of India");

        cache.store(KEY, MODEL, completionWith("New Delhi."), "chatcmpl-x", probe);

        org.mockito.Mockito.verify(repository).save(any(CacheEntryEntity.class));
    }

    private String completionWith(String content) {
        return "{\"id\":\"chatcmpl-x\",\"model\":\"alpha-small\",\"choices\":[{\"index\":0,"
                + "\"message\":{\"role\":\"assistant\",\"content\":"
                + mapper.writeValueAsString(content) + "},\"finish_reason\":\"stop\"}]}";
    }
}
