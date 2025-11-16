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
import java.util.Optional;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import lombok.extern.slf4j.Slf4j;

/**
 * API Key authentication filter for programmatic access.
 * Implements RFC-0004: Security Hardening - Phase 2
 */
@Slf4j
@Component
public class APIKeyAuthenticationFilter extends OncePerRequestFilter {

    private static final String API_KEY_HEADER = "X-API-Key";

    @Autowired(required = false)
    private APIKeyService apiKeyService;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {

        String apiKey = request.getHeader(API_KEY_HEADER);

        if (apiKey != null && apiKeyService != null) {
            try {
                // Validate API key
                Optional<APIKeyDetails> details = apiKeyService.validateKey(apiKey);

                if (details.isPresent()) {
                    // Set authentication context
                    APIKeyDetails keyDetails = details.get();
                    APIKeyAuthenticationToken auth = new APIKeyAuthenticationToken(
                            keyDetails.getUsername(),
                            apiKey,
                            keyDetails.getAuthorities());

                    SecurityContextHolder.getContext().setAuthentication(auth);

                    // Track API key usage
                    apiKeyService.recordUsage(apiKey, request.getRequestURI());

                    log.debug("API key authentication successful for user: {}", keyDetails.getUsername());
                } else {
                    log.warn("Invalid API key attempted from IP: {}", request.getRemoteAddr());
                    response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Invalid API key");
                    return;
                }
            } catch (Exception e) {
                log.error("Error during API key authentication", e);
                response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Authentication error");
                return;
            }
        }

        chain.doFilter(request, response);
    }
}
