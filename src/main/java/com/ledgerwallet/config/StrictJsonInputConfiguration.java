package com.ledgerwallet.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

/**
 * Makes JSON request parsing strict, so input Jackson 3 would silently accept fails as 400 instead
 * (NFR-SEC-1, NFR-SEC-2, TQ-6, ADR-0010 §6).
 *
 * <p>Spring Boot 4 keeps Jackson 3's lenient defaults, which ignore unknown fields, truncate {@code
 * 10.5} to {@code 10}, accept {@code "100"} as a number and a number as a string, and keep the last
 * of two equal keys. This customizer turns all of that off (brain note {@code
 * jackson-3-strict-request-parsing}). It has no order, so it runs after Boot's own customizer
 * (order 0), and no {@code spring.jackson.*} property can undo it. Never set {@code
 * spring.jackson.use-jackson2-defaults}.
 */
@Configuration(proxyBeanMethods = false)
public class StrictJsonInputConfiguration {

  /** Registers the strict settings on Boot's auto-configured {@code JsonMapper}. */
  @Bean
  JsonMapperBuilderCustomizer strictJsonInput() {
    return StrictJsonInputConfiguration::applyStrictInput;
  }

  /**
   * Applies the strict input settings to a builder.
   *
   * <ul>
   *   <li>unknown properties fail (NFR-SEC-1, SRS 3.4);
   *   <li>no float-to-integer or string-to-number coercion (NFR-SEC-2, TQ-6);
   *   <li>no number- or boolean-to-string coercion, which {@code ALLOW_COERCION_OF_SCALARS} alone
   *       doesn't stop;
   *   <li>a repeated property name fails, so a body has one meaning (FR-2.10).
   * </ul>
   */
  static void applyStrictInput(JsonMapper.Builder builder) {
    builder
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .withCoercionConfig(
            LogicalType.Textual,
            config ->
                config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
  }
}
