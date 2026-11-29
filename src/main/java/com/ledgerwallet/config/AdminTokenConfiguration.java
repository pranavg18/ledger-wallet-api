package com.ledgerwallet.config;

import com.ledgerwallet.api.AdminTokenFilter;
import com.ledgerwallet.api.ProblemResponseWriter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Registers {@link AdminTokenFilter} ahead of everything that reads the request (ADR-0011).
 *
 * <p>It runs just after Spring's character-encoding filter and long before the {@code
 * DispatcherServlet}. A request-logging filter (T3.11) may run outside it, with a lower order, so
 * it can record the 401 outcome, but it must never log the {@code X-Admin-Token} header.
 */
@Configuration(proxyBeanMethods = false)
public class AdminTokenConfiguration {

  /** Order of the filter: right after the highest-precedence encoding filter. */
  public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 10;

  @Bean
  FilterRegistrationBean<AdminTokenFilter> adminTokenFilter(
      @Value("${ledger.admin-token:}") String adminToken, ProblemResponseWriter writer) {
    FilterRegistrationBean<AdminTokenFilter> registration =
        new FilterRegistrationBean<>(new AdminTokenFilter(adminToken, writer));
    registration.setName("adminTokenFilter");
    registration.setOrder(ORDER);
    registration.addUrlPatterns("/*");
    return registration;
  }
}
