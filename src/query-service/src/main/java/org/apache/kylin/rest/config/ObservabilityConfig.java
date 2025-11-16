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

package org.apache.kylin.rest.config;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.prometheus.PrometheusConfig;
import io.micrometer.prometheus.PrometheusMeterRegistry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.exporter.jaeger.JaegerGrpcSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.semconv.resource.attributes.ResourceAttributes;
import org.apache.kylin.common.KylinConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configuration for observability components including OpenTelemetry tracing and Prometheus metrics.
 */
@Configuration
public class ObservabilityConfig {

    private static final Logger logger = LoggerFactory.getLogger(ObservabilityConfig.class);

    /**
     * Configure Prometheus meter registry
     */
    @Bean
    @ConditionalOnProperty(name = "kylin.observability.metrics.enabled", havingValue = "true", matchIfMissing = true)
    public PrometheusMeterRegistry prometheusMeterRegistry() {
        logger.info("Initializing Prometheus meter registry");
        return new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
    }

    /**
     * Configure OpenTelemetry for distributed tracing
     */
    @Bean
    @ConditionalOnProperty(name = "kylin.observability.tracing.enabled", havingValue = "true")
    public OpenTelemetry openTelemetry() {
        KylinConfig kylinConfig = KylinConfig.getInstanceFromEnv();

        // Get Jaeger endpoint from config, default to localhost
        String jaegerEndpoint = kylinConfig.getOptional("kylin.observability.tracing.jaeger.endpoint",
                "http://localhost:14250");

        logger.info("Initializing OpenTelemetry with Jaeger endpoint: {}", jaegerEndpoint);

        try {
            // Configure Jaeger exporter
            JaegerGrpcSpanExporter jaegerExporter = JaegerGrpcSpanExporter.builder()
                    .setEndpoint(jaegerEndpoint)
                    .build();

            // Configure resource attributes
            Resource resource = Resource.getDefault()
                    .merge(Resource.create(Attributes.of(
                            ResourceAttributes.SERVICE_NAME, "kylin-query-service",
                            ResourceAttributes.SERVICE_VERSION, "5.0.4"
                    )));

            // Build tracer provider
            SdkTracerProvider tracerProvider = SdkTracerProvider.builder()
                    .addSpanProcessor(BatchSpanProcessor.builder(jaegerExporter).build())
                    .setResource(resource)
                    .build();

            // Build OpenTelemetry SDK
            OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
                    .setTracerProvider(tracerProvider)
                    .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
                    .buildAndRegisterGlobal();

            // Add shutdown hook
            Runtime.getRuntime().addShutdownHook(new Thread(tracerProvider::close));

            logger.info("OpenTelemetry initialized successfully");
            return openTelemetry;

        } catch (Exception e) {
            logger.error("Failed to initialize OpenTelemetry", e);
            // Return noop instance to prevent application startup failure
            return OpenTelemetry.noop();
        }
    }

    /**
     * Provide MeterRegistry bean for autowiring
     */
    @Bean
    public MeterRegistry meterRegistry(PrometheusMeterRegistry prometheusMeterRegistry) {
        return prometheusMeterRegistry;
    }
}
