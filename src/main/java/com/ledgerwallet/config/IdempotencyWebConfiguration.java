package com.ledgerwallet.config;

import com.ledgerwallet.api.IdempotencyKeyInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registers the idempotency key check on every money-moving POST route (FR-2.2). */
@Configuration(proxyBeanMethods = false)
public class IdempotencyWebConfiguration implements WebMvcConfigurer {

  private final IdempotencyKeyInterceptor idempotencyKeyInterceptor;

  public IdempotencyWebConfiguration(IdempotencyKeyInterceptor idempotencyKeyInterceptor) {
    this.idempotencyKeyInterceptor = idempotencyKeyInterceptor;
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry
        .addInterceptor(idempotencyKeyInterceptor)
        .addPathPatterns(
            "/api/v1/deposits", "/api/v1/transfers", "/api/v1/transactions/*/reversals");
  }
}
