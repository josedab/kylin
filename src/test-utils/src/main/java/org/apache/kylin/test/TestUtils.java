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

package org.apache.kylin.test;

import java.time.Duration;
import java.util.concurrent.Callable;

import static org.awaitility.Awaitility.await;

/**
 * Common test utilities for Kylin testing infrastructure.
 */
public class TestUtils {

    private TestUtils() {
        // Utility class
    }

    /**
     * Waits for a condition to become true with default timeout of 30 seconds.
     *
     * @param condition the condition to wait for
     */
    public static void waitFor(Callable<Boolean> condition) {
        await()
            .atMost(Duration.ofSeconds(30))
            .pollInterval(Duration.ofMillis(500))
            .until(condition);
    }

    /**
     * Waits for a condition to become true with specified timeout.
     *
     * @param condition the condition to wait for
     * @param timeout the maximum time to wait
     */
    public static void waitFor(Callable<Boolean> condition, Duration timeout) {
        await()
            .atMost(timeout)
            .pollInterval(Duration.ofMillis(500))
            .until(condition);
    }

    /**
     * Sleeps for the specified duration, handling InterruptedException.
     *
     * @param duration the duration to sleep
     */
    public static void sleep(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Sleep interrupted", e);
        }
    }
}
