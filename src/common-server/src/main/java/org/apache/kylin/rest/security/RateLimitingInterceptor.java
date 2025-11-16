/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.apache.kylin.rest.security;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Refill;
import lombok.extern.slf4j.Slf4j;

/**
 * Rate limiting interceptor to prevent brute force and DoS attacks.
 * Implements RFC-0004: Security Hardening - Phase 1
 */
@Slf4j
@Component
public class RateLimitingInterceptor implements HandlerInterceptor {

    private static final int DEFAULT_CAPACITY = 100;
    private static final int DEFAULT_REFILL_TOKENS = 100;
    private static final Duration DEFAULT_REFILL_PERIOD = Duration.ofMinutes(1);

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {

        String identifier = getClientIdentifier(request);
        Bucket bucket = getBucket(identifier);

        if (bucket.tryConsume(1)) {
            return true; // Allow request
        } else {
            // Rate limit exceeded
            handleRateLimitExceeded(response);
            return false;
        }
    }

    private void handleRateLimitExceeded(HttpServletResponse response) throws IOException {
        response.setStatus(429); // Too Many Requests
        response.setContentType("application/json");
        response.setHeader("X-Rate-Limit-Retry-After-Seconds", "60");
        response.setHeader("X-Rate-Limit-Limit", String.valueOf(DEFAULT_CAPACITY));

        Map<String, Object> error = new ConcurrentHashMap<>();
        error.put("error", "Rate limit exceeded");
        error.put("retryAfter", 60);
        error.put("message", "Too many requests. Please try again later.");

        response.getWriter().write(objectMapper.writeValueAsString(error));

        log.warn("Rate limit exceeded for request");
    }

    private Bucket getBucket(String identifier) {
        return buckets.computeIfAbsent(identifier, k -> createBucket());
    }

    private Bucket createBucket() {
        // 100 requests per minute per user/IP
        Refill refill = Refill.intervally(DEFAULT_REFILL_TOKENS, DEFAULT_REFILL_PERIOD);
        Bandwidth limit = Bandwidth.classic(DEFAULT_CAPACITY, refill);

        return Bucket.builder()
                .addLimit(limit)
                .build();
    }

    private String getClientIdentifier(HttpServletRequest request) {
        // Use authenticated user if available, else IP address
        String user = request.getUserPrincipal() != null
            ? request.getUserPrincipal().getName()
            : getClientIP(request);

        return user != null ? user : "unknown";
    }

    private String getClientIP(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            ip = request.getHeader("X-Real-IP");
        }
        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            ip = request.getRemoteAddr();
        }

        // Handle multiple IPs in X-Forwarded-For
        if (ip != null && ip.contains(",")) {
            ip = ip.split(",")[0].trim();
        }

        return ip;
    }
}
