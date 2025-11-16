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
import java.util.Map;

import lombok.Builder;
import lombok.Data;

/**
 * Represents a security audit event.
 * Implements RFC-0004: Security Hardening - Phase 3
 */
@Data
@Builder
public class AuditEvent {

    private String eventType;
    private String username;
    private String resource;
    private String operation;
    private Map<String, Object> details;
    private Object parameters;
    private String error;
    private Instant timestamp;
    private String severity; // INFO, WARNING, ERROR

    public String getSeverity() {
        return severity != null ? severity : "INFO";
    }
}
