package com.stocksync.stocksync.common;

import java.security.Principal;
import java.time.Duration;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Caps how many changes one signed-in account can make per minute. Demo accounts are free to
 * create, so without this a script could fill the database through a single token.
 */
@Configuration
public class WriteLimit implements WebMvcConfigurer, HandlerInterceptor {

    private static final Set<String> READS = Set.of("GET", "HEAD", "OPTIONS");

    private final RateLimiter rateLimiter;
    private final int writesPerMinute;

    public WriteLimit(RateLimiter rateLimiter,
                      @Value("${stocksync.rate-limit.writes-per-minute}") int writesPerMinute) {
        this.rateLimiter = rateLimiter;
        this.writesPerMinute = writesPerMinute;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    // Throwing here still goes through GlobalErrorHandler, so the 429 looks like every other one.
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Principal user = request.getUserPrincipal();
        if (user != null && !READS.contains(request.getMethod())) {
            rateLimiter.check("writes:" + user.getName(), writesPerMinute, Duration.ofMinutes(1));
        }
        return true;
    }
}
