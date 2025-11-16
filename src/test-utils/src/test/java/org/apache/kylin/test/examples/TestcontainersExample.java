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

package org.apache.kylin.test.examples;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Example integration test using Testcontainers.
 *
 * Testcontainers provides lightweight, throwaway instances of common databases,
 * Selenium web browsers, or anything else that can run in a Docker container.
 *
 * Benefits:
 * - Real dependencies instead of mocks
 * - Isolated test environment
 * - Reproducible across different machines
 * - Automatically cleaned up after tests
 */
@Testcontainers
@Tag("integration")
@DisplayName("Streaming Integration Tests with Testcontainers")
public class TestcontainersExample {

    /**
     * Kafka container for streaming tests.
     * The @Container annotation ensures the container is started before tests
     * and stopped after tests complete.
     */
    @Container
    static KafkaContainer kafka = new KafkaContainer(
        DockerImageName.parse("confluentinc/cp-kafka:7.5.0")
    );

    /**
     * MySQL container for metadata storage tests.
     */
    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>(
        DockerImageName.parse("mysql:8.0")
    )
        .withDatabaseName("kylin_test")
        .withUsername("test")
        .withPassword("test");

    /**
     * ZooKeeper container for coordination tests.
     */
    @Container
    static GenericContainer<?> zookeeper = new GenericContainer<>(
        DockerImageName.parse("zookeeper:3.8")
    )
        .withExposedPorts(2181)
        .withEnv("ZOOKEEPER_CLIENT_PORT", "2181");

    @Test
    @DisplayName("Should connect to Kafka and produce/consume messages")
    void testKafkaIntegration() {
        // Get Kafka connection details
        String bootstrapServers = kafka.getBootstrapServers();

        assertThat(bootstrapServers).isNotBlank();

        // TODO: In actual implementation, you would:
        // 1. Create a Kafka producer with bootstrapServers
        // 2. Send test messages
        // 3. Create a consumer and verify messages received

        System.out.println("Kafka bootstrap servers: " + bootstrapServers);
    }

    @Test
    @DisplayName("Should connect to MySQL and execute queries")
    void testMySQLIntegration() {
        // Get MySQL connection details
        String jdbcUrl = mysql.getJdbcUrl();
        String username = mysql.getUsername();
        String password = mysql.getPassword();

        assertThat(jdbcUrl).contains("jdbc:mysql://");
        assertThat(username).isEqualTo("test");

        // TODO: In actual implementation, you would:
        // 1. Create a JDBC connection
        // 2. Create tables
        // 3. Insert/query data
        // 4. Verify results

        System.out.println("MySQL JDBC URL: " + jdbcUrl);
    }

    @Test
    @DisplayName("Should ingest messages from Kafka and build streaming segment")
    void testStreamingIngestion() {
        // This is a more realistic integration test scenario

        String bootstrapServers = kafka.getBootstrapServers();
        String topic = "sales-events";

        // 1. Produce test messages to Kafka
        produceTestMessages(bootstrapServers, topic, 1000);

        // 2. Configure streaming table to consume from Kafka
        // (In actual implementation, this would call streaming service APIs)
        System.out.println("Configuring streaming table with topic: " + topic);

        // 3. Trigger streaming job
        // streamingJobManager.triggerMicroBatch("sales_stream_test");

        // 4. Wait for completion with Awaitility
        await()
            .atMost(Duration.ofMinutes(2))
            .pollInterval(Duration.ofSeconds(5))
            .until(() -> isStreamingJobComplete());

        // 5. Verify data ingested
        long rowCount = countRows("sales_stream_test");
        assertThat(rowCount).isEqualTo(1000);
    }

    // Helper methods (mock implementations for demonstration)

    private void produceTestMessages(String bootstrapServers, String topic, int count) {
        System.out.println("Producing " + count + " messages to topic: " + topic);
        // TODO: Implement actual Kafka producer
    }

    private boolean isStreamingJobComplete() {
        // TODO: Check actual job status
        return true;
    }

    private long countRows(String tableName) {
        // TODO: Execute actual count query
        return 1000;
    }
}
