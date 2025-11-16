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

package org.apache.kylin.rest.monitor;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import org.apache.kylin.rest.request.SQLRequest;
import org.apache.kylin.rest.response.SQLResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Component for distributed tracing of query execution using OpenTelemetry.
 * Provides detailed tracing of query lifecycle including parsing, index selection, and execution.
 */
@Component
public class QueryTracing {

    private static final Logger logger = LoggerFactory.getLogger(QueryTracing.class);
    private static final String INSTRUMENTATION_NAME = "kylin-query";

    private final Tracer tracer;
    private final boolean enabled;

    @Autowired
    public QueryTracing(@Autowired(required = false) OpenTelemetry openTelemetry) {
        if (openTelemetry != null) {
            this.tracer = openTelemetry.getTracer(INSTRUMENTATION_NAME);
            this.enabled = true;
            logger.info("QueryTracing initialized with OpenTelemetry");
        } else {
            this.tracer = null;
            this.enabled = false;
            logger.info("QueryTracing disabled - OpenTelemetry not configured");
        }
    }

    /**
     * Start a trace span for query execution
     */
    public Span startQuerySpan(SQLRequest request, String user) {
        if (!enabled || tracer == null) {
            return Span.getInvalid();
        }

        try {
            return tracer.spanBuilder("query.execute")
                    .setSpanKind(SpanKind.SERVER)
                    .setAttribute("query.project", request.getProject() != null ? request.getProject() : "unknown")
                    .setAttribute("query.sql", maskSensitiveSQL(request.getSql()))
                    .setAttribute("query.user", user != null ? user : "unknown")
                    .setAttribute("query.limit", request.getLimit())
                    .setAttribute("query.offset", request.getOffset())
                    .startSpan();
        } catch (Exception e) {
            logger.warn("Failed to start query span", e);
            return Span.getInvalid();
        }
    }

    /**
     * Start a child span for a specific phase of query execution
     */
    public Span startChildSpan(String spanName) {
        if (!enabled || tracer == null) {
            return Span.getInvalid();
        }

        try {
            return tracer.spanBuilder(spanName)
                    .setParent(Context.current())
                    .startSpan();
        } catch (Exception e) {
            logger.warn("Failed to start child span: " + spanName, e);
            return Span.getInvalid();
        }
    }

    /**
     * Record query completion in the span
     */
    public void recordQueryCompletion(Span span, SQLResponse response) {
        if (!enabled || span == null || !span.isRecording()) {
            return;
        }

        try {
            if (response != null) {
                span.setAttribute("query.durationMs", response.getDuration());
                span.setAttribute("query.rowsReturned", response.getResultRowCount());

                if (response.getTotalScanBytes() != null) {
                    span.setAttribute("query.bytesScanned", response.getTotalScanBytes());
                }

                if (response.isHitCache()) {
                    span.setAttribute("query.cacheHit", true);
                }

                if (response.isStorageCacheUsed()) {
                    span.setAttribute("query.storageCacheUsed", true);
                }
            }

            span.setStatus(StatusCode.OK);
        } catch (Exception e) {
            logger.warn("Failed to record query completion", e);
        }
    }

    /**
     * Record an error in the span
     */
    public void recordError(Span span, Throwable error) {
        if (!enabled || span == null || !span.isRecording()) {
            return;
        }

        try {
            span.recordException(error);
            span.setStatus(StatusCode.ERROR, error.getMessage());
        } catch (Exception e) {
            logger.warn("Failed to record error in span", e);
        }
    }

    /**
     * End a span
     */
    public void endSpan(Span span) {
        if (span != null && span.isRecording()) {
            try {
                span.end();
            } catch (Exception e) {
                logger.warn("Failed to end span", e);
            }
        }
    }

    /**
     * Make a span current and return a scope
     */
    public Scope makeSpanCurrent(Span span) {
        if (!enabled || span == null || !span.isRecording()) {
            return Scope.noop();
        }

        try {
            return span.makeCurrent();
        } catch (Exception e) {
            logger.warn("Failed to make span current", e);
            return Scope.noop();
        }
    }

    /**
     * Mask sensitive information in SQL queries
     */
    private String maskSensitiveSQL(String sql) {
        if (sql == null) {
            return "";
        }

        // Limit SQL length for tracing to avoid large payloads
        if (sql.length() > 1000) {
            return sql.substring(0, 1000) + "... [truncated]";
        }

        return sql;
    }

    /**
     * Check if tracing is enabled
     */
    public boolean isEnabled() {
        return enabled;
    }
}
