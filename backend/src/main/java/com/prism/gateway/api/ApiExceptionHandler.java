package com.prism.gateway.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Keeps every error OpenAI-shaped, including malformed request bodies. */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<ApiModels.ErrorEnvelope> unreadableBody(Exception e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiModels.ErrorEnvelope.of("Request body is not valid JSON for a chat completion",
                        "invalid_request_error"));
    }

    /** An unknown path is a 404, not the catch-all 500 below. */
    @ExceptionHandler({
            org.springframework.web.servlet.resource.NoResourceFoundException.class,
            org.springframework.web.servlet.NoHandlerFoundException.class})
    public ResponseEntity<ApiModels.ErrorEnvelope> noSuchRoute(Exception e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiModels.ErrorEnvelope.of("No such route", "not_found_error"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiModels.ErrorEnvelope> unexpected(Exception e) {
        log.error("Unhandled gateway error", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiModels.ErrorEnvelope.of("Internal gateway error", "internal_error"));
    }
}
