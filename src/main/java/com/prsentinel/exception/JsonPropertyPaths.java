package com.prsentinel.exception;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;

/**
 * Translates a Java property path from Bean Validation (e.g. {@code objectAttributes.sourceBranch})
 * into the JSON property path the client actually sent (e.g. {@code object_attributes.source_branch}).
 *
 * <p>It asks Jackson how each Java property is named in JSON, so {@code @JsonProperty} annotations and any
 * naming strategy are respected automatically. Indexed segments ({@code items[0]}) keep their index.
 * If a segment cannot be resolved, the Java name is used for it and the rest of the path.
 */
class JsonPropertyPaths {

    private final ObjectMapper objectMapper;

    JsonPropertyPaths(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    String toJsonPath(Class<?> rootType, String javaPath) {
        JavaType currentType = rootType == null ? null : objectMapper.constructType(rootType);
        StringBuilder jsonPath = new StringBuilder();

        for (String segment : javaPath.split("\\.")) {
            int bracket = segment.indexOf('[');
            String javaName = bracket >= 0 ? segment.substring(0, bracket) : segment;
            String index = bracket >= 0 ? segment.substring(bracket) : "";

            BeanPropertyDefinition property = currentType == null ? null : findProperty(currentType, javaName);
            if (!jsonPath.isEmpty()) {
                jsonPath.append('.');
            }
            jsonPath.append(property == null ? javaName : property.getName()).append(index);

            if (property == null) {
                currentType = null; // unknown from here on: keep the remaining Java names
            } else {
                JavaType type = property.getPrimaryType();
                // For "items[0]" continue with the element type of the list (or the value type of a map).
                currentType = !index.isEmpty() && type.getContentType() != null ? type.getContentType() : type;
            }
        }
        return jsonPath.toString();
    }

    private BeanPropertyDefinition findProperty(JavaType type, String javaName) {
        return objectMapper.getDeserializationConfig().introspect(type).findProperties().stream()
                .filter(property -> property.getInternalName().equals(javaName))
                .findFirst()
                .orElse(null);
    }
}
