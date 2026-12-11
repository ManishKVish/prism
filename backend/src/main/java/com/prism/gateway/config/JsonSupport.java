package com.prism.gateway.config;

import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Small helpers over Jackson readValue(Map). Keeping the seed readers on plain
 * maps avoids coupling the loader to a tree-node API.
 */
public final class JsonSupport {

    private JsonSupport() {
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> readObject(Path file, ObjectMapper mapper) throws IOException {
        if (!Files.exists(file)) {
            throw new IllegalStateException("Required seed file is missing: " + file);
        }
        Object parsed = mapper.readValue(Files.readString(file), Map.class);
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IllegalStateException(file + " must contain a JSON object");
        }
        return (Map<String, Object>) map;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asList(Object value) {
        return value instanceof List<?> list ? (List<Object>) list : List.of();
    }

    public static List<String> asStringList(Object value) {
        List<String> out = new ArrayList<>();
        for (Object item : asList(value)) {
            if (item != null) {
                out.add(String.valueOf(item));
            }
        }
        return out;
    }

    public static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    public static double num(Object value, double fallback) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value instanceof String text) {
            try {
                return Double.parseDouble(text);
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }
}
