# Kylin Test Utils

Test utilities and builders for Apache Kylin testing infrastructure.

## Overview

This module provides:

- **Test builders** for simplified test data creation
- **Test utilities** for common testing operations
- **Example tests** demonstrating JUnit 5 and Testcontainers usage

## Usage

Add the dependency to your module's `pom.xml`:

```xml
<dependency>
    <groupId>org.apache.kylin</groupId>
    <artifactId>kylin-test-utils</artifactId>
    <version>${project.version}</version>
    <scope>test</scope>
</dependency>
```

## Test Builders

### NDataModelTestBuilder

Fluent builder for creating `NDataModel` instances in tests:

```java
import static org.apache.kylin.test.builders.NDataModelTestBuilder.aModel;

@Test
void testModelCreation() {
    NDataModel model = aModel()
        .withAlias("sales_model")
        .withProject("default")
        .withRootFactTable("sales_fact")
        .withStreamingType()
        .withDimension("region", "string")
        .withDimension("product", "string")
        .withMeasure("total_sales", "SUM", "amount")
        .withPartition("order_date", "APPEND")
        .build();

    // Use the model in your test
    modelService.createModel(model);
}
```

## Test Utilities

### TestUtils

Common utilities for testing:

```java
import static org.apache.kylin.test.TestUtils.*;

@Test
void testAsyncOperation() {
    // Start async operation
    job.start();

    // Wait for completion (default 30s timeout)
    waitFor(() -> job.getStatus() == JobStatus.FINISHED);

    // Wait with custom timeout
    waitFor(() -> segment.isReady(), Duration.ofMinutes(5));
}
```

## Example Tests

The `src/test/java/org/apache/kylin/test/examples/` directory contains:

### JUnit5MigrationExample.java

Demonstrates JUnit 5 features:

- `@BeforeEach` / `@AfterEach` lifecycle methods
- `@DisplayName` for readable test names
- `@Tag` for test categorization
- AssertJ fluent assertions
- `@ParameterizedTest` for parameterized testing
- Exception assertions with `assertThatThrownBy()`

### TestcontainersExample.java

Demonstrates Testcontainers integration:

- Kafka container setup
- MySQL container configuration
- ZooKeeper container usage
- Integration test patterns
- Using Awaitility for async assertions

## Running Examples

```bash
# Run example tests
mvn test -pl src/test-utils

# Run specific example
mvn test -pl src/test-utils -Dtest=JUnit5MigrationExample
mvn test -pl src/test-utils -Dtest=TestcontainersExample
```

Note: `TestcontainersExample` requires Docker to be running.

## Adding New Builders

To add a new test builder:

1. Create a builder class in `src/main/java/org/apache/kylin/test/builders/`
2. Follow the fluent builder pattern (see `NDataModelTestBuilder`)
3. Provide a static factory method (e.g., `aModel()`)
4. Document usage in this README

Example:

```java
public class QueryTestBuilder {

    private String sql;
    private String project = "default";
    private Map<String, String> parameters = new HashMap<>();

    public static QueryTestBuilder aQuery() {
        return new QueryTestBuilder();
    }

    public QueryTestBuilder withSql(String sql) {
        this.sql = sql;
        return this;
    }

    public QueryTestBuilder withProject(String project) {
        this.project = project;
        return this;
    }

    public QueryTestBuilder withParameter(String key, String value) {
        this.parameters.put(key, value);
        return this;
    }

    public QueryRequest build() {
        QueryRequest request = new QueryRequest();
        request.setSql(sql);
        request.setProject(project);
        request.setParameters(parameters);
        return request;
    }
}
```

## Best Practices

1. **Use builders** to create complex test objects instead of verbose setup code
2. **Use TestUtils.waitFor()** for async operations instead of `Thread.sleep()`
3. **Keep builders simple** - focus on the most common use cases
4. **Provide sensible defaults** so minimal configuration is needed
5. **Make builders fluent** with method chaining

## Contributing

When adding new test utilities:

1. Add them to the appropriate package
2. Document usage with JavaDoc
3. Provide usage examples in this README
4. Add example tests demonstrating the utility

## License

Apache License 2.0
