package com.ledgerwallet.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Builds the stable SHA-256 request fingerprint required by FR-2.10 and ADR-0007. */
@Component
public final class RequestFingerprint {

  private final JsonMapper jsonMapper;

  public RequestFingerprint(JsonMapper jsonMapper) {
    this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper");
  }

  /**
   * Computes SHA-256 over uppercase method, request path, and canonical JSON separated by newlines.
   * Object members are sorted recursively and null-valued object members are omitted (FR-2.10).
   *
   * @param method HTTP method, such as {@code POST}
   * @param path request path without host or query string
   * @param requestBody validated JSON body bytes
   * @return 32-byte SHA-256 fingerprint
   * @throws IllegalArgumentException if the supplied body is not valid JSON
   */
  public byte[] compute(String method, String path, byte[] requestBody) {
    Objects.requireNonNull(method, "method");
    Objects.requireNonNull(path, "path");
    Objects.requireNonNull(requestBody, "requestBody");
    JsonNode body;
    try {
      body = jsonMapper.readTree(requestBody);
    } catch (RuntimeException exception) {
      throw new IllegalArgumentException("requestBody must contain valid JSON", exception);
    }
    if (body == null) {
      throw new IllegalArgumentException("requestBody must contain valid JSON");
    }

    String input = method.toUpperCase(Locale.ROOT) + "\n" + path + "\n" + canonicalJson(body);
    try {
      return MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is unavailable", exception);
    }
  }

  private String canonicalJson(JsonNode node) {
    if (node.isObject()) {
      List<Map.Entry<String, JsonNode>> members = new ArrayList<>();
      node.properties().stream()
          .filter(entry -> !entry.getValue().isNull())
          .sorted(Map.Entry.comparingByKey(Comparator.naturalOrder()))
          .forEach(members::add);
      return "{"
          + members.stream()
              .map(entry -> quote(entry.getKey()) + ":" + canonicalJson(entry.getValue()))
              .collect(java.util.stream.Collectors.joining(","))
          + "}";
    }
    if (node.isArray()) {
      List<String> elements = new ArrayList<>();
      node.forEach(element -> elements.add(canonicalJson(element)));
      return "[" + String.join(",", elements) + "]";
    }
    if (node.isTextual()) {
      return quote(node.textValue());
    }
    return jsonMapper.writeValueAsString(node);
  }

  private String quote(String value) {
    return jsonMapper.writeValueAsString(value);
  }
}
