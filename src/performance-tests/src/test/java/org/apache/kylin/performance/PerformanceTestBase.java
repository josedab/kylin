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

package org.apache.kylin.performance;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.Tag;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Base class for performance regression tests.
 */
@Tag("performance")
public abstract class PerformanceTestBase {

    protected static final double REGRESSION_THRESHOLD = 1.2;  // 20% slowdown
    private static final String BASELINE_FILE = "src/performance-tests/baselines.json";
    private static final Gson gson = new Gson();

    /**
     * Gets the baseline performance for a specific test.
     *
     * @param testName the name of the test
     * @return the baseline time in milliseconds, or Long.MAX_VALUE if no baseline exists
     */
    protected long getBaselinePerformance(String testName) {
        Map<String, Long> baselines = loadBaselines();
        return baselines.getOrDefault(testName, Long.MAX_VALUE);
    }

    /**
     * Updates the baseline performance for a specific test.
     *
     * @param testName the name of the test
     * @param timeMs the time in milliseconds
     */
    protected void updateBaseline(String testName, long timeMs) {
        Map<String, Long> baselines = loadBaselines();
        baselines.put(testName, timeMs);
        saveBaselines(baselines);
    }

    /**
     * Benchmarks a query by running it multiple times and returning the median time.
     *
     * @param queryExecutor the query executor function
     * @return the median execution time in milliseconds
     */
    protected long benchmarkQuery(QueryExecutor queryExecutor) {
        // Warm-up phase
        for (int i = 0; i < 3; i++) {
            queryExecutor.execute();
        }

        // Measurement phase
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            long start = System.currentTimeMillis();
            queryExecutor.execute();
            long end = System.currentTimeMillis();
            times.add(end - start);
        }

        // Return median time (more stable than average)
        Collections.sort(times);
        return times.get(times.size() / 2);
    }

    /**
     * Checks if the current performance represents a regression compared to baseline.
     *
     * @param testName the name of the test
     * @param currentTimeMs the current execution time in milliseconds
     * @return true if there is a regression, false otherwise
     */
    protected boolean isRegression(String testName, long currentTimeMs) {
        long baselineMs = getBaselinePerformance(testName);

        if (baselineMs == Long.MAX_VALUE) {
            // No baseline exists, this is the first run
            updateBaseline(testName, currentTimeMs);
            return false;
        }

        double ratio = (double) currentTimeMs / baselineMs;
        return ratio >= REGRESSION_THRESHOLD;
    }

    /**
     * Asserts that there is no performance regression.
     *
     * @param testName the name of the test
     * @param currentTimeMs the current execution time in milliseconds
     */
    protected void assertNoRegression(String testName, long currentTimeMs) {
        long baselineMs = getBaselinePerformance(testName);

        if (baselineMs == Long.MAX_VALUE) {
            // No baseline exists, save this as the baseline
            updateBaseline(testName, currentTimeMs);
            System.out.println("No baseline found for " + testName +
                             ", saved current time: " + currentTimeMs + "ms");
            return;
        }

        double ratio = (double) currentTimeMs / baselineMs;

        // Update baseline if improved
        if (currentTimeMs < baselineMs) {
            updateBaseline(testName, currentTimeMs);
            System.out.println("Performance improved for " + testName +
                             ": " + baselineMs + "ms -> " + currentTimeMs + "ms");
        }

        if (ratio >= REGRESSION_THRESHOLD) {
            throw new AssertionError(
                String.format("Performance regression detected for %s: baseline=%dms, current=%dms (%.1f%% slower)",
                    testName, baselineMs, currentTimeMs, (ratio - 1) * 100));
        }
    }

    private Map<String, Long> loadBaselines() {
        File file = new File(BASELINE_FILE);
        if (!file.exists()) {
            return new HashMap<>();
        }

        try {
            String json = FileUtils.readFileToString(file, StandardCharsets.UTF_8);
            Type type = new TypeToken<Map<String, Long>>(){}.getType();
            return gson.fromJson(json, type);
        } catch (IOException e) {
            System.err.println("Failed to load baselines: " + e.getMessage());
            return new HashMap<>();
        }
    }

    private void saveBaselines(Map<String, Long> baselines) {
        try {
            String json = gson.toJson(baselines);
            File file = new File(BASELINE_FILE);
            FileUtils.writeStringToFile(file, json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("Failed to save baselines: " + e.getMessage());
        }
    }

    @FunctionalInterface
    protected interface QueryExecutor {
        void execute();
    }
}
