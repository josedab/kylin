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

package org.apache.kylin.rest.controller;

import io.micrometer.prometheus.PrometheusMeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Controller for exposing Prometheus metrics endpoint.
 * This endpoint can be scraped by Prometheus for monitoring.
 */
@RestController
@RequestMapping(value = "/api/metrics")
@ConditionalOnBean(PrometheusMeterRegistry.class)
public class PrometheusMetricsController {

    private static final Logger logger = LoggerFactory.getLogger(PrometheusMetricsController.class);

    @Autowired(required = false)
    private PrometheusMeterRegistry prometheusRegistry;

    /**
     * Prometheus metrics endpoint
     * Returns metrics in Prometheus text format for scraping
     *
     * Example Prometheus scrape config:
     * scrape_configs:
     *   - job_name: 'kylin-query'
     *     static_configs:
     *       - targets: ['localhost:7070']
     *     metrics_path: '/kylin/api/metrics/prometheus'
     */
    @GetMapping(value = "/prometheus", produces = "text/plain")
    public String prometheus() {
        if (prometheusRegistry == null) {
            logger.warn("Prometheus registry not available");
            return "# Prometheus metrics not enabled\n";
        }

        try {
            return prometheusRegistry.scrape();
        } catch (Exception e) {
            logger.error("Failed to scrape Prometheus metrics", e);
            return "# Error scraping metrics: " + e.getMessage() + "\n";
        }
    }

    /**
     * Health check endpoint for metrics
     */
    @GetMapping(value = "/health")
    public String health() {
        if (prometheusRegistry == null) {
            return "Metrics disabled";
        }
        return "OK";
    }
}
