package com.prism.gateway.provider;

import java.util.Map;

/** One upstream call. The provider is implied by the adapter that receives it. */
public record UpstreamCall(String model, Map<String, Object> requestBody) {
}
