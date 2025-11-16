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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * Service for logging security audit events.
 * Implements RFC-0004: Security Hardening - Phase 3
 *
 * Note: This implementation logs to application logs.
 * For production, consider using a dedicated audit log storage.
 */
@Slf4j
@Service
public class AuditLogService {

    private final ObjectMapper objectMapper = new ObjectMapper();

    // In-memory storage for recent events (for production, use persistent storage)
    private final ConcurrentLinkedQueue<AuditEvent> recentEvents = new ConcurrentLinkedQueue<>();
    private static final int MAX_RECENT_EVENTS = 1000;

    /**
     * Log a security audit event.
     *
     * @param event The audit event to log
     */
    public void log(AuditEvent event) {
        if (event == null) {
            return;
        }

        // Log to application logs with appropriate level
        String severity = event.getSeverity();
        String logMessage = formatAuditEvent(event);

        switch (severity) {
            case "ERROR":
                log.error("AUDIT: {}", logMessage);
                break;
            case "WARNING":
                log.warn("AUDIT: {}", logMessage);
                break;
            default:
                log.info("AUDIT: {}", logMessage);
                break;
        }

        // Store in memory for recent events query
        addToRecentEvents(event);
    }

    /**
     * Get recent audit events.
     *
     * @param limit Maximum number of events to return
     * @return List of recent audit events
     */
    public List<AuditEvent> getRecentEvents(int limit) {
        List<AuditEvent> events = new ArrayList<>();
        int count = 0;

        for (AuditEvent event : recentEvents) {
            if (count >= limit) {
                break;
            }
            events.add(event);
            count++;
        }

        return events;
    }

    /**
     * Format audit event as JSON string.
     */
    private String formatAuditEvent(AuditEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            log.error("Error formatting audit event", e);
            return String.format("eventType=%s, username=%s, timestamp=%s",
                    event.getEventType(), event.getUsername(), event.getTimestamp());
        }
    }

    /**
     * Add event to recent events queue with size limit.
     */
    private void addToRecentEvents(AuditEvent event) {
        recentEvents.offer(event);

        // Remove oldest events if limit exceeded
        while (recentEvents.size() > MAX_RECENT_EVENTS) {
            recentEvents.poll();
        }
    }
}
