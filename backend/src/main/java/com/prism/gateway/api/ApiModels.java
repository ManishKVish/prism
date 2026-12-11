package com.prism.gateway.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** OpenAI-compatible wire shapes used by the data plane and the admin plane. */
public final class ApiModels {

    private ApiModels() {
    }

    public record Message(String role, String content) {
        public String text() {
            return content == null ? "" : content;
        }
    }

    public record ChatRequest(
            String model,
            List<Message> messages,
            Boolean stream,
            Double temperature,
            @JsonProperty("max_tokens") Integer maxTokens) {

        public boolean wantsStream() {
            return Boolean.TRUE.equals(stream);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Usage(
            @JsonProperty("prompt_tokens") int promptTokens,
            @JsonProperty("completion_tokens") int completionTokens,
            @JsonProperty("total_tokens") int totalTokens) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Choice(
            int index,
            Message message,
            @JsonProperty("finish_reason") String finishReason) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ChatCompletion(
            String id,
            String object,
            long created,
            String model,
            List<Choice> choices,
            Usage usage) {

        public static ChatCompletion of(String id, long created, String model, String content, Usage usage) {
            return new ChatCompletion(id, "chat.completion", created, model,
                    List.of(new Choice(0, new Message("assistant", content), "stop")), usage);
        }
    }

    public record ErrorBody(String message, String type, String code) {
    }

    public record ErrorEnvelope(ErrorBody error) {
        public static ErrorEnvelope of(String message, String type) {
            return new ErrorEnvelope(new ErrorBody(message, type, type));
        }
    }
}
