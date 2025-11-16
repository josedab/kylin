# Testing Infrastructure Modernization

This document describes the modernized testing infrastructure for Apache Kylin, implementing RFC-0002.

## Overview

The testing infrastructure has been modernized to include:

- **JUnit 5** migration with JUnit Vintage engine for backward compatibility
- **Testcontainers** for integration testing with real dependencies
- **Test organization** using tags (unit, integration, e2e, performance)
- **Performance regression testing** framework
- **Test utilities** and builders for simplified test setup
- **Code coverage** standards with JaCoCo

## Table of Contents

1. [Getting Started](#getting-started)
2. [JUnit 5 Migration](#junit-5-migration)
3. [Test Organization](#test-organization)
4. [Testcontainers Integration Tests](#testcontainers-integration-tests)
5. [Performance Testing](#performance-testing)
6. [Test Utilities](#test-utilities)
7. [Code Coverage](#code-coverage)
8. [CI/CD Integration](#cicd-integration)

## Getting Started

### Running Tests

```bash
# Run unit tests only (fast)
mvn test -Dgroups=unit

# Run unit and integration tests (default)
mvn test

# Run all tests including E2E
mvn test -Dgroups="unit | integration | e2e"

# Run performance tests
mvn test -Dgroups=performance -pl src/performance-tests
```

### Dependencies

The following test dependencies are now available:

- JUnit 5 (5.10.1)
- Testcontainers (1.19.3)
- AssertJ (3.24.2)
- Awaitility (4.2.0)
- Mockito (5.7.0)
- JaCoCo (0.8.11)

## JUnit 5 Migration

### Migration Guide

| JUnit 4 | JUnit 5 |
|---------|---------|
| `@Before` | `@BeforeEach` |
| `@After` | `@AfterEach` |
| `@BeforeClass` | `@BeforeAll` |
| `@AfterClass` | `@AfterAll` |
| `@Ignore` | `@Disabled` |
| `@RunWith` | `@ExtendWith` |
| `@Test(expected=...)` | `assertThrows()` or AssertJ's `assertThatThrownBy()` |
| `@Test(timeout=...)` | `assertTimeout()` or `@Timeout` |
| `Assert.assertEquals()` | `Assertions.assertEquals()` or AssertJ |

### Example Migration

**Before (JUnit 4):**

```java
import org.junit.Test;
import org.junit.Before;
import static org.junit.Assert.*;

public class ModelServiceTest {

    @Before
    public void setup() {
        createTestConfig();
    }

    @Test
    public void testCreateModel() {
        assertEquals(expected, actual);
    }

    @Test(expected = KylinException.class)
    public void testInvalidModel() {
        modelService.createInvalidModel();
    }
}
```

**After (JUnit 5):**

```java
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import static org.assertj.core.api.Assertions.*;

@Tag("unit")
@DisplayName("Model Service Tests")
public class ModelServiceTest {

    @BeforeEach
    void setup() {
        createTestConfig();
    }

    @Test
    @DisplayName("Should create model with valid configuration")
    void testCreateModel() {
        assertThat(actual).isEqualTo(expected);
    }

    @Test
    @DisplayName("Should throw exception for invalid model")
    void testInvalidModel() {
        assertThatThrownBy(() -> modelService.createInvalidModel())
            .isInstanceOf(KylinException.class)
            .hasMessageContaining("invalid model");
    }
}
```

### Using Parameterized Tests

JUnit 5 makes parameterized tests much easier:

```java
@ParameterizedTest
@ValueSource(strings = {"BATCH", "STREAMING", "HYBRID"})
@DisplayName("Should support all model types")
void testModelTypes(String modelType) {
    assertThat(modelService.supportsType(modelType)).isTrue();
}
```

See `src/test-utils/src/test/java/org/apache/kylin/test/examples/JUnit5MigrationExample.java` for more examples.

## Test Organization

Tests are organized using JUnit 5 tags:

### Tag Definitions

- **`@Tag("unit")`** - Fast, isolated tests with no external dependencies
- **`@Tag("integration")`** - Tests that verify component interactions
- **`@Tag("e2e")`** - End-to-end tests covering full workflows
- **`@Tag("performance")`** - Performance regression tests

### Tag Usage

```java
@Tag("unit")
public class BitmapMeasureTypeTest {
    // Fast unit tests
}

@Tag("integration")
public class QueryServiceTest {
    // Integration tests
}

@Tag("e2e")
public class QueryE2ETest {
    // End-to-end tests
}

@Tag("performance")
public class QueryPerformanceTest {
    // Performance benchmarks
}
```

### Running Specific Test Categories

```bash
# Unit tests only (fastest)
mvn test -Dgroups=unit

# Integration tests
mvn test -Dgroups=integration

# Unit and integration (default)
mvn test -Dgroups="unit | integration"

# E2E tests
mvn test -Dgroups=e2e

# Performance tests
mvn test -Dgroups=performance
```

## Testcontainers Integration Tests

Testcontainers provides real dependencies in Docker containers for integration testing.

### Supported Containers

- Kafka
- MySQL
- PostgreSQL
- ZooKeeper

### Example: Kafka Integration Test

```java
@Testcontainers
@Tag("integration")
public class StreamingIntegrationTest {

    @Container
    static KafkaContainer kafka = new KafkaContainer(
        DockerImageName.parse("confluentinc/cp-kafka:7.5.0")
    );

    @Test
    void testKafkaIngestion() {
        String bootstrapServers = kafka.getBootstrapServers();

        // Produce test messages
        produceMessages(bootstrapServers, "test-topic", 1000);

        // Verify ingestion
        await()
            .atMost(Duration.ofMinutes(2))
            .until(() -> getRowCount("streaming_table") == 1000);
    }
}
```

See `src/test-utils/src/test/java/org/apache/kylin/test/examples/TestcontainersExample.java` for complete examples.

### Prerequisites

Testcontainers requires Docker to be installed and running:

```bash
# Check Docker is available
docker --version

# Pull required images (optional, will auto-pull)
docker pull confluentinc/cp-kafka:7.5.0
docker pull mysql:8.0
```

## Performance Testing

The performance testing framework enables automated performance regression detection.

### Location

Performance tests are in: `src/performance-tests/`

### Running Performance Tests

```bash
# Run all performance tests
mvn test -Dgroups=performance -pl src/performance-tests

# Run specific performance test
mvn test -Dtest=QueryPerformanceTest -pl src/performance-tests
```

### Writing Performance Tests

```java
@Tag("performance")
public class QueryPerformanceTest extends PerformanceTestBase {

    @Test
    void testAggregateQueryPerformance() {
        String testName = "aggregate_query";

        // Benchmark the query
        long currentMs = benchmarkQuery(() -> executeQuery(sql));

        // Assert no regression (fails if >20% slower than baseline)
        assertNoRegression(testName, currentMs);
    }
}
```

### How It Works

1. First run establishes a baseline (stored in `baselines.json`)
2. Subsequent runs compare against baseline
3. Fails if performance degrades by more than 20%
4. Automatically updates baseline if performance improves

### Baseline Storage

Baselines are stored in `src/performance-tests/baselines.json`:

```json
{
  "aggregate_query": 150,
  "join_query": 320,
  "complex_aggregation": 580
}
```

Commit this file to Git to track performance over time.

## Test Utilities

### Test Builders

Test builders simplify test data creation. Located in `src/test-utils/`.

#### NDataModelTestBuilder

```java
import static org.apache.kylin.test.builders.NDataModelTestBuilder.aModel;

@Test
void testModelCreation() {
    NDataModel model = aModel()
        .withAlias("sales_model")
        .withStreamingType()
        .withDimension("region", "string")
        .withDimension("product", "string")
        .withMeasure("total_sales", "SUM", "amount")
        .withPartition("order_date", "APPEND")
        .build();

    modelService.createModel(model);

    assertThat(modelManager.getModel(model.getId())).isNotNull();
}
```

### Test Utilities

Common testing utilities:

```java
import static org.apache.kylin.test.TestUtils.*;

@Test
void testAsyncOperation() {
    // Wait for condition with default 30s timeout
    waitFor(() -> job.getStatus() == JobStatus.FINISHED);

    // Wait with custom timeout
    waitFor(() -> segment.isReady(), Duration.ofMinutes(5));
}
```

## Code Coverage

Code coverage is enforced using JaCoCo.

### Coverage Standards

- **Line coverage**: 70% minimum
- **Branch coverage**: 60% minimum

### Generating Coverage Reports

```bash
# Run tests and generate coverage report
mvn clean verify

# View report
open target/site/jacoco/index.html
```

### Coverage Enforcement

Coverage checks run during the `verify` phase. Build will fail if coverage is below thresholds.

To skip coverage checks (not recommended):

```bash
mvn verify -Djacoco.skip=true
```

### Excluded Packages

The following packages are excluded from coverage (configured in root `pom.xml`):

- CLI tools (`**/*CLI.java`)
- Kerberos utilities
- Generated code
- Legacy streaming code (being refactored)

## CI/CD Integration

### GitHub Actions / Jenkins

```yaml
# Fast feedback: unit tests only (on every commit)
- name: Unit Tests
  run: mvn test -Dgroups=unit

# Full validation: unit + integration (on PR)
- name: Integration Tests
  run: mvn test -Dgroups="unit | integration"

# Nightly: all tests including E2E
- name: E2E Tests
  run: mvn test -Dgroups="unit | integration | e2e"

# Weekly: performance regression tests
- name: Performance Tests
  run: mvn test -Dgroups=performance -pl src/performance-tests
```

### Docker Requirements for CI

For Testcontainers to work in CI, ensure:

1. Docker is installed and running
2. CI user has Docker permissions
3. Docker-in-Docker is configured (if using containerized CI)

Example for GitHub Actions:

```yaml
jobs:
  test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v3
      - name: Set up JDK
        uses: actions/setup-java@v3
        with:
          java-version: '8'
      - name: Run tests
        run: mvn test -Dgroups="unit | integration"
```

## Best Practices

1. **Tag all tests** with appropriate categories (unit, integration, e2e, performance)
2. **Use AssertJ** for fluent, readable assertions
3. **Use `@DisplayName`** for clear test descriptions
4. **Use test builders** to reduce test setup boilerplate
5. **Use Testcontainers** for integration tests requiring external dependencies
6. **Keep unit tests fast** (<1s per test)
7. **Use `@Disabled` with a reason** when temporarily disabling tests
8. **Write parameterized tests** instead of duplicating test logic

## Troubleshooting

### Testcontainers Issues

**Error: Cannot connect to Docker daemon**

```bash
# Ensure Docker is running
docker ps

# Check Docker permissions
docker run hello-world
```

**Tests timing out with Testcontainers**

- Increase timeout in test configuration
- Check Docker resources (memory, CPU)
- Pull images manually before running tests

### JUnit 5 Migration Issues

**Tests not discovered**

- Ensure test methods are `void` (not `public void` - JUnit 5 doesn't require `public`)
- Check you're using `@Test` from `org.junit.jupiter.api` not `org.junit`

**Surefire not running JUnit 5 tests**

- Ensure Maven Surefire version is 2.22.0 or higher (we use 3.0.0-M5)

## Additional Resources

- [JUnit 5 User Guide](https://junit.org/junit5/docs/current/user-guide/)
- [Testcontainers Documentation](https://www.testcontainers.org/)
- [AssertJ Documentation](https://assertj.github.io/doc/)
- [Awaitility Documentation](https://github.com/awaitility/awaitility/wiki)
- [RFC-0002: Testing Infrastructure Modernization](https://github.com/apache/kylin/blob/claude/codebase-analysis-blog-rfcs-01NEVkQ3BAW5i3oFdwTR77d8/analysis-output/rfcs/RFC-0002-testing-infrastructure-modernization.md)

## Questions?

For questions or issues with the testing infrastructure, please:

1. Check this documentation
2. Review example tests in `src/test-utils/src/test/java/org/apache/kylin/test/examples/`
3. Open an issue on the Kylin JIRA
