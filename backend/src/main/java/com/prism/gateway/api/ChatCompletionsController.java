package com.prism.gateway.api;

import com.prism.gateway.core.GatewayService;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * The OpenAI-compatible data plane. Writes to the servlet response directly so
 * streamed tokens are flushed as they arrive instead of being buffered by a
 * message converter.
 */
@RestController
public class ChatCompletionsController {

    private static final Logger log = LoggerFactory.getLogger(ChatCompletionsController.class);

    private final GatewayService gateway;
    private final ObjectMapper mapper;

    public ChatCompletionsController(GatewayService gateway, ObjectMapper mapper) {
        this.gateway = gateway;
        this.mapper = mapper;
    }

    @PostMapping(path = "/v1/chat/completions", produces = {"application/json", "text/event-stream"})
    public void chat(@RequestBody(required = false) ApiModels.ChatRequest request,
                     @RequestHeader(value = "Authorization", required = false) String authorization,
                     HttpServletResponse response) throws IOException {

        if (request == null) {
            writeJson(response, 400, Map.of(),
                    ApiModels.ErrorEnvelope.of("Request body is required", "invalid_request_error"));
            return;
        }

        if (!request.wantsStream()) {
            GatewayService.GatewayResponse result = gateway.complete(request, authorization);
            writeJson(response, result.status(), result.headers(), result.body());
            return;
        }

        GatewayService.StreamPlan plan = gateway.stream(request, authorization);
        if (plan.failed()) {
            writeJson(response, plan.status(), plan.headers(), plan.errorBody());
            return;
        }
        response.setStatus(plan.status());
        response.setContentType("text/event-stream");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        plan.headers().forEach(response::setHeader);
        OutputStream out = response.getOutputStream();
        out.flush();
        try {
            plan.writer().accept(out);
        } catch (RuntimeException e) {
            log.warn("Stream writer failed: {}", e.getMessage());
        }
    }

    private void writeJson(HttpServletResponse response, int status, Map<String, String> headers, Object body)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        headers.forEach(response::setHeader);
        byte[] payload = mapper.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
        response.setContentLength(payload.length);
        response.getOutputStream().write(payload);
        response.getOutputStream().flush();
    }
}
