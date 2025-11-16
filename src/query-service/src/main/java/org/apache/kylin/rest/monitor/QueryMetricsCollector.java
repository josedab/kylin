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

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.apache.kylin.common.KylinConfig;
import org.apache.kylin.metadata.cube.model.NIndexPlanManager;
import org.apache.kylin.metadata.model.SegmentStatusEnum;
import org.apache.kylin.metadata.model.Segments;
import org.apache.kylin.metadata.cube.model.NDataflowManager;
import org.apache.kylin.rest.request.SQLRequest;
import org.apache.kylin.rest.response.SQLResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Collector for comprehensive query and system metrics using Micrometer.
 * Provides detailed metrics for Prometheus monitoring.
 */
@Component
public class QueryMetricsCollector {

    private static final Logger logger = LoggerFactory.getLogger(QueryMetricsCollector.class);

    private final MeterRegistry registry;
    private final Counter queryCounter;
    private final Timer queryTimer;
    private final DistributionSummary queryResultSize;
    private final DistributionSummary queryScanBytes;
    private final Counter cacheHits;
    private final Counter cacheMisses;
    private final Counter queryErrors;
    private final AtomicLong activeQueryCount;
    private final boolean enabled;

    @Autowired
    public QueryMetricsCollector(@Autowired(required = false) MeterRegistry registry) {
        if (registry != null) {
            this.registry = registry;
            this.enabled = true;

            // Query counters
            this.queryCounter = Counter.builder("kylin.query.total")
                    .description("Total number of queries executed")
                    .tag("type", "sql")
                    .register(registry);

            this.queryErrors = Counter.builder("kylin.query.errors")
                    .description("Total number of query errors")
                    .register(registry);

            // Query timer with percentiles
            this.queryTimer = Timer.builder("kylin.query.duration")
                    .description("Query execution time in milliseconds")
                    .publishPercentiles(0.5, 0.95, 0.99)
                    .register(registry);

            // Distribution summaries
            this.queryResultSize = DistributionSummary.builder("kylin.query.result.size")
                    .description("Query result row count")
                    .publishPercentiles(0.5, 0.95, 0.99)
                    .register(registry);

            this.queryScanBytes = DistributionSummary.builder("kylin.query.scan.bytes")
                    .description("Query bytes scanned")
                    .publishPercentiles(0.5, 0.95, 0.99)
                    .register(registry);

            // Cache metrics
            this.cacheHits = Counter.builder("kylin.cache.hits")
                    .description("Number of cache hits")
                    .register(registry);

            this.cacheMisses = Counter.builder("kylin.cache.misses")
                    .description("Number of cache misses")
                    .register(registry);

            // Active queries gauge
            this.activeQueryCount = registry.gauge("kylin.query.active",
                    new AtomicLong(0));

            logger.info("QueryMetricsCollector initialized with MeterRegistry");
        } else {
            this.registry = null;
            this.enabled = false;
            this.queryCounter = null;
            this.queryTimer = null;
            this.queryResultSize = null;
            this.queryScanBytes = null;
            this.cacheHits = null;
            this.cacheMisses = null;
            this.queryErrors = null;
            this.activeQueryCount = null;
            logger.info("QueryMetricsCollector disabled - MeterRegistry not configured");
        }
    }

    /**
     * Record a successful query execution
     */
    public void recordQuery(SQLRequest request, SQLResponse response) {
        if (!enabled) {
            return;
        }

        try {
            // Increment total query counter
            queryCounter.increment();

            // Record query duration
            if (response.getDuration() > 0) {
                queryTimer.record(response.getDuration(), TimeUnit.MILLISECONDS);
            }

            // Record result size
            queryResultSize.record(response.getResultRowCount());

            // Record bytes scanned
            if (response.getTotalScanBytes() != null && response.getTotalScanBytes() > 0) {
                queryScanBytes.record(response.getTotalScanBytes());
            }

            // Record cache metrics
            if (response.isHitCache()) {
                cacheHits.increment();
            } else {
                cacheMisses.increment();
            }

            // Per-project metrics
            if (request.getProject() != null) {
                registry.counter("kylin.query.total",
                        "project", request.getProject()
                ).increment();

                registry.timer("kylin.query.duration",
                        "project", request.getProject()
                ).record(response.getDuration(), TimeUnit.MILLISECONDS);
            }

        } catch (Exception e) {
            logger.warn("Failed to record query metrics", e);
        }
    }

    /**
     * Record a query error
     */
    public void recordQueryError(SQLRequest request, Throwable error) {
        if (!enabled) {
            return;
        }

        try {
            queryErrors.increment();

            // Record error by type
            if (error != null) {
                registry.counter("kylin.query.errors",
                        "error_type", error.getClass().getSimpleName()
                ).increment();
            }

            // Record error by project
            if (request != null && request.getProject() != null) {
                registry.counter("kylin.query.errors",
                        "project", request.getProject()
                ).increment();
            }
        } catch (Exception e) {
            logger.warn("Failed to record query error metrics", e);
        }
    }

    /**
     * Increment active query count
     */
    public void incrementActiveQueries() {
        if (enabled && activeQueryCount != null) {
            activeQueryCount.incrementAndGet();
        }
    }

    /**
     * Decrement active query count
     */
    public void decrementActiveQueries() {
        if (enabled && activeQueryCount != null) {
            activeQueryCount.decrementAndGet();
        }
    }

    /**
     * Get cache hit rate
     */
    public double getCacheHitRate() {
        if (!enabled) {
            return 0.0;
        }

        try {
            double hits = cacheHits.count();
            double misses = cacheMisses.count();
            double total = hits + misses;

            if (total == 0) {
                return 0.0;
            }

            return hits / total;
        } catch (Exception e) {
            logger.warn("Failed to calculate cache hit rate", e);
            return 0.0;
        }
    }

    /**
     * Register system metrics
     */
    public void registerSystemMetrics(String project) {
        if (!enabled) {
            return;
        }

        try {
            KylinConfig config = KylinConfig.getInstanceFromEnv();

            // Register index metrics
            registry.gauge("kylin.index.total",
                    java.util.Collections.singletonList(io.micrometer.core.instrument.Tag.of("project", project)),
                    this, collector -> getTotalIndexCount(project, config));

            registry.gauge("kylin.index.storage.bytes",
                    java.util.Collections.singletonList(io.micrometer.core.instrument.Tag.of("project", project)),
                    this, collector -> getTotalIndexStorage(project, config));

            // Register segment metrics
            registry.gauge("kylin.segment.total",
                    java.util.Arrays.asList(
                            io.micrometer.core.instrument.Tag.of("project", project),
                            io.micrometer.core.instrument.Tag.of("type", "ready")
                    ),
                    this, collector -> getSegmentCount(project, config, SegmentStatusEnum.READY));

        } catch (Exception e) {
            logger.warn("Failed to register system metrics for project: " + project, e);
        }
    }

    /**
     * Get total index count for a project
     */
    private long getTotalIndexCount(String project, KylinConfig config) {
        try {
            NIndexPlanManager indexPlanManager = NIndexPlanManager.getInstance(config, project);
            return indexPlanManager.listAllIndexPlans().stream()
                    .mapToLong(plan -> plan.getAllIndexes().size())
                    .sum();
        } catch (Exception e) {
            logger.warn("Failed to get total index count for project: " + project, e);
            return 0;
        }
    }

    /**
     * Get total index storage for a project
     */
    private long getTotalIndexStorage(String project, KylinConfig config) {
        try {
            NDataflowManager dataflowManager = NDataflowManager.getInstance(config, project);
            return dataflowManager.listAllDataflows().stream()
                    .mapToLong(df -> df.getStorageBytesSize())
                    .sum();
        } catch (Exception e) {
            logger.warn("Failed to get total index storage for project: " + project, e);
            return 0;
        }
    }

    /**
     * Get segment count by status
     */
    private long getSegmentCount(String project, KylinConfig config, SegmentStatusEnum status) {
        try {
            NDataflowManager dataflowManager = NDataflowManager.getInstance(config, project);
            return dataflowManager.listAllDataflows().stream()
                    .flatMap(df -> {
                        Segments<org.apache.kylin.metadata.cube.model.NDataSegment> segments = df.getSegments();
                        return segments.stream();
                    })
                    .filter(seg -> seg.getStatus() == status)
                    .count();
        } catch (Exception e) {
            logger.warn("Failed to get segment count for project: " + project, e);
            return 0;
        }
    }

    /**
     * Check if metrics collection is enabled
     */
    public boolean isEnabled() {
        return enabled;
    }
}
