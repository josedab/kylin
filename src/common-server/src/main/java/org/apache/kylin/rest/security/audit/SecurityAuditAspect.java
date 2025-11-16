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

package org.apache.kylin.rest.security.audit;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.AfterReturning;
import org.aspectj.lang.annotation.AfterThrowing;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * Aspect for comprehensive security audit logging.
 * Implements RFC-0004: Security Hardening - Phase 3
 */
@Slf4j
@Aspect
@Component
public class SecurityAuditAspect {

    @Autowired
    private AuditLogService auditLogService;

    /**
     * Log all successful authentication attempts.
     */
    @AfterReturning(
        pointcut = "execution(* org.springframework.security.authentication.AuthenticationManager.authenticate(..))",
        returning = "auth"
    )
    public void logSuccessfulAuth(Authentication auth) {
        if (auth == null) {
            return;
        }

        Map<String, Object> details = new HashMap<>();
        details.put("authorities", auth.getAuthorities().toString());

        auditLogService.log(AuditEvent.builder()
                .eventType("AUTH_SUCCESS")
                .username(auth.getName())
                .timestamp(Instant.now())
                .details(details)
                .severity("INFO")
                .build());
    }

    /**
     * Log failed authentication attempts.
     */
    @AfterThrowing(
        pointcut = "execution(* org.springframework.security.authentication.AuthenticationManager.authenticate(..))",
        throwing = "ex"
    )
    public void logFailedAuth(AuthenticationException ex) {
        Map<String, Object> details = new HashMap<>();
        details.put("reason", ex.getMessage());
        details.put("exceptionType", ex.getClass().getSimpleName());

        auditLogService.log(AuditEvent.builder()
                .eventType("AUTH_FAILURE")
                .timestamp(Instant.now())
                .details(details)
                .severity("WARNING")
                .build());
    }

    /**
     * Log authorization failures.
     */
    @AfterThrowing(
        pointcut = "execution(* org.apache.kylin.rest..*Controller.*(..))",
        throwing = "ex"
    )
    public void logAccessDenied(AccessDeniedException ex) {
        String username = getCurrentUsername();
        String resource = "controller_endpoint";

        auditLogService.log(AuditEvent.builder()
                .eventType("ACCESS_DENIED")
                .username(username)
                .resource(resource)
                .timestamp(Instant.now())
                .error(ex.getMessage())
                .severity("WARNING")
                .build());
    }

    /**
     * Log sensitive operations marked with @Audited annotation.
     */
    @Around("@annotation(audited)")
    public Object logSensitiveOperation(ProceedingJoinPoint joinPoint, Audited audited) throws Throwable {
        String username = getCurrentUsername();
        String operation = joinPoint.getSignature().getName();

        // Log operation start
        auditLogService.log(AuditEvent.builder()
                .eventType("SENSITIVE_OPERATION")
                .username(username)
                .operation(operation)
                .parameters(maskSensitiveData(joinPoint.getArgs()))
                .timestamp(Instant.now())
                .severity("INFO")
                .build());

        try {
            Object result = joinPoint.proceed();

            // Log success
            auditLogService.log(AuditEvent.builder()
                    .eventType("OPERATION_SUCCESS")
                    .username(username)
                    .operation(operation)
                    .timestamp(Instant.now())
                    .severity("INFO")
                    .build());

            return result;

        } catch (Exception e) {
            // Log failure
            auditLogService.log(AuditEvent.builder()
                    .eventType("OPERATION_FAILURE")
                    .username(username)
                    .operation(operation)
                    .error(e.getMessage())
                    .timestamp(Instant.now())
                    .severity("ERROR")
                    .build());

            throw e;
        }
    }

    /**
     * Get current authenticated username.
     */
    private String getCurrentUsername() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            return auth != null ? auth.getName() : "anonymous";
        } catch (Exception e) {
            return "unknown";
        }
    }

    /**
     * Mask sensitive data in parameters.
     */
    private String maskSensitiveData(Object[] args) {
        if (args == null || args.length == 0) {
            return "[]";
        }

        return Arrays.stream(args)
                .map(arg -> {
                    if (arg == null) {
                        return "null";
                    }
                    String str = arg.toString();
                    // Mask potential passwords, tokens, etc.
                    if (str.contains("password") || str.contains("token") || str.contains("secret")) {
                        return "[REDACTED]";
                    }
                    return str;
                })
                .collect(Collectors.joining(", ", "[", "]"));
    }
}
