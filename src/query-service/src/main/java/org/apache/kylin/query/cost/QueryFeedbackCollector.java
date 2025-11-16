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

package org.apache.kylin.query.cost;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.apache.kylin.common.KylinConfig;

import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * Collects feedback from query executions for ML model training.
 * Feedback is written to JSONL (JSON Lines) files for batch processing.
 */
@Slf4j
public class QueryFeedbackCollector {

    private final KylinConfig config;
    private final String feedbackDir;
    private final ObjectMapper objectMapper;
    private final BlockingQueue<QueryFeedback> feedbackQueue;
    private final Thread writerThread;
    private volatile boolean running = false;

    // Configuration
    private final boolean enabled;
    private final int maxQueueSize;
    private final int batchSize;

    public QueryFeedbackCollector(KylinConfig config) {
        this.config = config;
        this.objectMapper = new ObjectMapper();
        this.maxQueueSize = Integer.parseInt(
                config.getProperty("kylin.query.feedback-collector.queue-size", "10000"));
        this.batchSize = Integer.parseInt(
                config.getProperty("kylin.query.feedback-collector.batch-size", "100"));
        this.enabled = config.getProperty("kylin.query.feedback-collector.enabled", "false")
                .equalsIgnoreCase("true");

        // Initialize feedback directory
        String baseDir = config.getProperty("kylin.query.feedback-base-dir",
                config.getKylinHome() + "/feedback");
        this.feedbackDir = baseDir;

        // Create directory if it doesn't exist
        try {
            Files.createDirectories(Paths.get(feedbackDir));
        } catch (IOException e) {
            log.error("Failed to create feedback directory: {}", feedbackDir, e);
        }

        this.feedbackQueue = new LinkedBlockingQueue<>(maxQueueSize);
        this.writerThread = new Thread(this::processFeedbackQueue, "QueryFeedbackWriter");

        if (enabled) {
            start();
            log.info("QueryFeedbackCollector enabled (dir: {}, queue size: {})", feedbackDir, maxQueueSize);
        } else {
            log.info("QueryFeedbackCollector disabled");
        }
    }

    /**
     * Start the feedback collector.
     */
    public synchronized void start() {
        if (!running) {
            running = true;
            writerThread.start();
            log.info("QueryFeedbackCollector started");
        }
    }

    /**
     * Stop the feedback collector.
     */
    public synchronized void stop() {
        if (running) {
            running = false;
            writerThread.interrupt();
            try {
                writerThread.join(5000);
            } catch (InterruptedException e) {
                log.warn("Interrupted while waiting for writer thread to stop", e);
            }
            // Flush remaining items
            flushQueue();
            log.info("QueryFeedbackCollector stopped");
        }
    }

    /**
     * Collect feedback from a completed query.
     *
     * @param feedback The query feedback data
     */
    public void collectFeedback(QueryFeedback feedback) {
        if (!enabled) {
            return;
        }

        if (feedback == null) {
            log.warn("Received null feedback, ignoring");
            return;
        }

        // Try to add to queue, drop if full
        boolean added = feedbackQueue.offer(feedback);
        if (!added) {
            log.warn("Feedback queue full (size: {}), dropping feedback for query {}",
                    maxQueueSize, feedback.getQueryId());
        }
    }

    /**
     * Process the feedback queue and write to files.
     */
    private void processFeedbackQueue() {
        log.info("Feedback writer thread started");

        while (running || !feedbackQueue.isEmpty()) {
            try {
                // Wait for feedback items
                QueryFeedback feedback = feedbackQueue.poll(1, TimeUnit.SECONDS);
                if (feedback != null) {
                    writeFeedback(feedback);
                }

            } catch (InterruptedException e) {
                if (running) {
                    log.warn("Feedback writer thread interrupted", e);
                }
                break;
            } catch (Exception e) {
                log.error("Error processing feedback", e);
            }
        }

        log.info("Feedback writer thread stopped");
    }

    /**
     * Write a single feedback item to file.
     */
    private void writeFeedback(QueryFeedback feedback) {
        try {
            // Determine file path: {feedbackDir}/{project}/{date}.jsonl
            String project = feedback.getProject();
            String date = new java.text.SimpleDateFormat("yyyy-MM-dd").format(
                    new java.util.Date(feedback.getTimestamp()));

            Path projectDir = Paths.get(feedbackDir, project);
            Files.createDirectories(projectDir);

            Path feedbackFile = projectDir.resolve(date + ".jsonl");

            // Append feedback as JSON line
            String json = objectMapper.writeValueAsString(feedback);

            try (BufferedWriter writer = new BufferedWriter(
                    new FileWriter(feedbackFile.toFile(), true))) {
                writer.write(json);
                writer.newLine();
            }

            log.debug("Wrote feedback for query {} to {}", feedback.getQueryId(), feedbackFile);

        } catch (IOException e) {
            log.error("Failed to write feedback for query {}", feedback.getQueryId(), e);
        }
    }

    /**
     * Flush all remaining items in the queue.
     */
    private void flushQueue() {
        log.info("Flushing remaining {} feedback items", feedbackQueue.size());
        while (!feedbackQueue.isEmpty()) {
            QueryFeedback feedback = feedbackQueue.poll();
            if (feedback != null) {
                writeFeedback(feedback);
            }
        }
    }

    /**
     * Get statistics about the collector.
     */
    public String getStatistics() {
        return String.format("QueryFeedbackCollector: enabled=%s, queue size=%d/%d, dir=%s",
                enabled,
                feedbackQueue.size(),
                maxQueueSize,
                feedbackDir);
    }

    /**
     * Get the feedback directory path.
     */
    public String getFeedbackDir() {
        return feedbackDir;
    }

    /**
     * Check if collector is enabled.
     */
    public boolean isEnabled() {
        return enabled;
    }
}
