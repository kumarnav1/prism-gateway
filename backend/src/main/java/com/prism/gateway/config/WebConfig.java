package com.prism.gateway.config;

import com.prism.gateway.admin.AdminAuthInterceptor;
import com.prism.gateway.pipeline.PrismHeaders;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.core.StreamWriteFeature;

@Configuration
public class WebConfig implements WebMvcConfigurer {
  private final PrismProperties props;
  private final AdminAuthInterceptor adminAuth;

  public WebConfig(PrismProperties props, AdminAuthInterceptor adminAuth) {
    this.props = props;
    this.adminAuth = adminAuth;
  }

  @Override
  public void addCorsMappings(CorsRegistry registry) {
    String[] origins = props.corsOriginList().toArray(String[]::new);
    registry.addMapping("/**")
        .allowedOrigins(origins)
        .allowedMethods("GET", "POST", "PATCH", "DELETE", "OPTIONS")
        .allowedHeaders("Authorization", "Content-Type", "X-Admin-Token", "Cache-Control")
        // without this the browser (Playground) cannot read the x-prism-* contract headers
        .exposedHeaders(PrismHeaders.EXPOSED.toArray(String[]::new))
        .maxAge(3600);
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    // Interceptor (not a servlet filter) so 401s still carry CORS headers.
    registry.addInterceptor(adminAuth).addPathPatterns("/admin/**");
  }

  /** Money values must never be rendered in scientific notation (1.6E-5). */
  @Bean
  public JsonMapperBuilderCustomizer plainBigDecimals() {
    return builder -> builder.enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN);
  }
}
