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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Example test class demonstrating JUnit 5 migration patterns.
 *
 * This shows the "after" state of migrating from JUnit 4 to JUnit 5.
 *
 * JUnit 4 -> JUnit 5 Migration Guide:
 * - @Before -> @BeforeEach
 * - @After -> @AfterEach
 * - @BeforeClass -> @BeforeAll
 * - @AfterClass -> @AfterAll
 * - @Ignore -> @Disabled
 * - @RunWith -> @ExtendWith
 * - @Test(expected=...) -> assertThrows() or assertThatThrownBy()
 * - @Test(timeout=...) -> assertTimeout()
 * - Assert.* -> Assertions.* or use AssertJ
 */
@Tag("unit")
@DisplayName("Model Service Tests (JUnit 5)")
public class JUnit5MigrationExample {

    private ModelService modelService;

    @BeforeEach
    void setup() {
        // Called before each test method
        modelService = new ModelService();
        modelService.initialize();
    }

    @AfterEach
    void teardown() {
        // Called after each test method
        modelService.cleanup();
    }

    @Test
    @DisplayName("Should create model with valid configuration")
    void testCreateModel() {
        // Arrange
        ModelConfig config = new ModelConfig("test_model", "default");

        // Act
        Model model = modelService.createModel(config);

        // Assert - Using AssertJ for fluent assertions
        assertThat(model)
            .isNotNull()
            .extracting(Model::getName)
            .isEqualTo("test_model");

        assertThat(model.getProject()).isEqualTo("default");
    }

    @Test
    @DisplayName("Should throw exception for invalid model")
    void testInvalidModel() {
        // JUnit 4 way: @Test(expected = KylinException.class)
        // JUnit 5 way: Use assertThatThrownBy for better error messages

        ModelConfig invalidConfig = new ModelConfig(null, "default");

        assertThatThrownBy(() -> modelService.createModel(invalidConfig))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Model name cannot be null");
    }

    @ParameterizedTest
    @ValueSource(strings = {"BATCH", "STREAMING", "HYBRID"})
    @DisplayName("Should support all model types")
    void testModelTypes(String modelType) {
        // Parameterized tests are much easier in JUnit 5!
        assertThat(modelService.supportsType(modelType)).isTrue();
    }

    // Dummy classes for demonstration
    static class ModelService {
        void initialize() {}
        void cleanup() {}
        Model createModel(ModelConfig config) {
            if (config.name == null) {
                throw new IllegalArgumentException("Model name cannot be null");
            }
            return new Model(config.name, config.project);
        }
        boolean supportsType(String type) { return true; }
    }

    static class Model {
        private final String name;
        private final String project;
        Model(String name, String project) {
            this.name = name;
            this.project = project;
        }
        String getName() { return name; }
        String getProject() { return project; }
    }

    static class ModelConfig {
        final String name;
        final String project;
        ModelConfig(String name, String project) {
            this.name = name;
            this.project = project;
        }
    }
}
