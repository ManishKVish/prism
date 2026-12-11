package com.prism.gateway.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AdminSecurityInterceptor adminAuth;
    private final String[] allowedOrigins;

    public WebConfig(AdminSecurityInterceptor adminAuth,
                     @Value("${prism.cors.allowed-origins}") String allowedOrigins) {
        this.adminAuth = adminAuth;
        this.allowedOrigins = allowedOrigins.split("\\s*,\\s*");
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(adminAuth).addPathPatterns("/admin/**");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        // Only the two dev servers by default. Any other origin needs an entry
        // in prism.cors.allowed-origins.
        registry.addMapping("/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders("x-prism-provider", "x-prism-cache", "x-prism-fallback", "x-prism-cost-usd");
    }
}
