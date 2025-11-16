# RFC-0002: Testing Infrastructure Modernization

**Status:** Draft
**Author:** Codebase Analysis Team
**Created:** 2024-11-16
**Based on commit:** [`6167a357`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147)

## Summary

Modernize Kylin's testing infrastructure by migrating from JUnit 4 to JUnit 5, introducing testcontainers for integration tests, implementing performance regression testing, and establishing code coverage standards to improve test quality, maintainability, and confidence in releases.

## Motivation

### Current State

Based on codebase analysis:
- **866 test files** across the project
- **Mix of JUnit 4 and JUnit 5** causing inconsistency
- **Manual test metadata setup** requiring file system state
- **No automated performance regression** testing
- **Integration tests** use embedded components (hard to replicate production)
- **Test execution time** varies widely (some tests take minutes)

**Code Examples:**

```java
// JUnit 4 pattern (current)
@RunWith(SpringRunner.class)
@SpringBootTest
public class QueryServiceTest {

    @Before
    public void setup() {
        setupTestMetadata();
    }

    @Test
    public void testQuery() {
        // Test implementation
    }
}
```

### Problems

1. **Inconsistent test frameworks** - Mix of JUnit 4 (@Test from junit.Test) and JUnit 5 (@Test from jupiter)
2. **Brittle test metadata** - File-based metadata setup breaks easily
3. **No containerized dependencies** - Can't easily test against real Kafka, Zookeeper, etc.
4. **Missing performance benchmarks** - No automated detection of performance regressions
5. **Slow test execution** - Some integration tests take 5+ minutes
6. **Low isolation** - Tests can interfere with each other via shared metadata
7. **No test categorization** - Unit, integration, and E2E tests run together

## Detailed Design

### 1. JUnit 5 Migration

**Phase 1: Update dependencies**

`pom.xml` changes:

```xml
<properties>
    <junit.version>5.10.1</junit.version>
    <mockito.version>5.7.0</mockito.version>
    <assertj.version>3.24.2</assertj.version>
</properties>

<dependencies>
    <!-- Remove JUnit 4 -->
    <!-- <dependency>
        <groupId>junit</groupId>
        <artifactId>junit</artifactId>
    </dependency> -->

    <!-- Add JUnit 5 -->
    <dependency>
        <groupId>org.junit.jupiter</groupId>
        <artifactId>junit-jupiter</artifactId>
        <version>${junit.version}</version>
        <scope>test</scope>
    </dependency>

    <!-- Migration support (temporary) -->
    <dependency>
        <groupId>org.junit.vintage</groupId>
        <artifactId>junit-vintage-engine</artifactId>
        <version>${junit.version}</version>
        <scope>test</scope>
    </dependency>
</dependencies>
```

**Phase 2: Update test classes**

**Before (JUnit 4):**

```java
import org.junit.Test;
import org.junit.Before;
import org.junit.After;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(SpringRunner.class)
@SpringBootTest
public class ModelServiceTest {

    @Before
    public void setup() {
        createTestConfig();
    }

    @After
    public void teardown() {
        cleanupTestConfig();
    }

    @Test
    public void testCreateModel() {
        // Test implementation
        assertEquals(expected, actual);
    }

    @Test(expected = KylinException.class)
    public void testInvalidModel() {
        // Test implementation
    }
}
```

**After (JUnit 5):**

```java
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import static org.assertj.core.api.Assertions.*;

@SpringJUnitConfig
@Tag("integration")
@DisplayName("Model Service Tests")
public class ModelServiceTest {

    @BeforeEach
    void setup() {
        createTestConfig();
    }

    @AfterEach
    void teardown() {
        cleanupTestConfig();
    }

    @Test
    @DisplayName("Should create model with valid configuration")
    void testCreateModel() {
        // Test implementation - AssertJ for better assertions
        assertThat(actual)
            .isNotNull()
            .isEqualTo(expected);
    }

    @Test
    @DisplayName("Should throw exception for invalid model")
    void testInvalidModel() {
        assertThatThrownBy(() -> modelService.createInvalidModel())
            .isInstanceOf(KylinException.class)
            .hasMessageContaining("invalid model");
    }

    @ParameterizedTest
    @ValueSource(strings = {"BATCH", "STREAMING", "HYBRID"})
    @DisplayName("Should support all model types")
    void testModelTypes(String modelType) {
        assertThat(modelService.supportsType(modelType)).isTrue();
    }
}
```

### 2. Testcontainers Integration

**Add Testcontainers Support:**

```xml
<dependency>
    <groupId>org.testcontainers</groupId>
    <artifactId>testcontainers</artifactId>
    <version>1.19.3</version>
    <scope>test</scope>
</dependency>
<dependency>
    <groupId>org.testcontainers</groupId>
    <artifactId>kafka</artifactId>
    <version>1.19.3</version>
    <scope>test</scope>
</dependency>
<dependency>
    <groupId>org.testcontainers</groupId>
    <artifactId>mysql</artifactId>
    <version>1.19.3</version>
    <scope>test</scope>
</dependency>
```

**Example: Streaming Integration Test**

**Code Reference:** New test class `/streaming-service/src/test/java/org/apache/kylin/streaming/StreamingIntegrationTest.java`

```java
@SpringBootTest
@Testcontainers
@Tag("integration")
@DisplayName("Streaming Integration Tests")
public class StreamingIntegrationTest {

    @Container
    static KafkaContainer kafka = new KafkaContainer(
        DockerImageName.parse("confluentinc/cp-kafka:7.5.0")
    );

    @Container
    static GenericContainer<?> zookeeper = new GenericContainer<>(
        DockerImageName.parse("zookeeper:3.8")
    ).withExposedPorts(2181);

    @DynamicPropertySource
    static void kafkaProperties(DynamicPropertyRegistry registry) {
        registry.add("kafka.bootstrap.servers", kafka::getBootstrapServers);
        registry.add("zookeeper.connect", () ->
            zookeeper.getHost() + ":" + zookeeper.getFirstMappedPort()
        );
    }

    @Autowired
    private StreamingJobManager streamingJobManager;

    @Test
    @DisplayName("Should ingest messages from Kafka and build streaming segment")
    void testKafkaIngestion() throws Exception {
        // 1. Produce test messages to Kafka
        produceTestMessages(kafka.getBootstrapServers(), "sales-events", 1000);

        // 2. Create streaming table
        StreamingTableRequest request = StreamingTableRequest.builder()
            .tableName("sales_stream_test")
            .topic("sales-events")
            .bootstrapServers(kafka.getBootstrapServers())
            .build();

        streamingTableService.createStreamingTable(request);

        // 3. Trigger streaming job
        streamingJobManager.triggerMicroBatch("sales_stream_test");

        // 4. Wait for completion
        await().atMost(Duration.ofMinutes(2))
            .until(() -> getSegmentStatus("sales_stream_test") == SegmentStatus.READY);

        // 5. Verify data ingested
        long rowCount = queryService.countRows("SELECT COUNT(*) FROM sales_stream_test");

        assertThat(rowCount).isEqualTo(1000);
    }

    private void produceTestMessages(String bootstrapServers, String topic, int count) {
        try (KafkaProducer<String, String> producer = createProducer(bootstrapServers)) {
            for (int i = 0; i < count; i++) {
                String message = createTestMessage(i);
                producer.send(new ProducerRecord<>(topic, String.valueOf(i), message));
            }
            producer.flush();
        }
    }
}
```

### 3. Test Organization and Tagging

**Tag Strategy:**

```java
// Unit tests (fast, isolated, no external dependencies)
@Tag("unit")
public class BitmapMeasureTypeTest { }

// Integration tests (moderate speed, test component interactions)
@Tag("integration")
public class QueryServiceTest { }

// End-to-end tests (slow, full system tests)
@Tag("e2e")
public class QueryE2ETest { }

// Performance tests (benchmarks, regression tests)
@Tag("performance")
public class QueryPerformanceTest { }
```

**Maven Surefire Configuration:**

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-surefire-plugin</artifactId>
    <version>3.2.2</version>
    <configuration>
        <!-- By default, run only unit and integration tests -->
        <groups>unit | integration</groups>
        <excludedGroups>e2e | performance</excludedGroups>
    </configuration>
    <executions>
        <!-- Separate execution for E2E tests -->
        <execution>
            <id>e2e-tests</id>
            <goals>
                <goal>test</goal>
            </goals>
            <configuration>
                <groups>e2e</groups>
                <excludedGroups>unit | integration | performance</excludedGroups>
            </configuration>
        </execution>
    </executions>
</plugin>
```

**CI/CD Integration:**

```bash
# Fast feedback: unit tests only (runs on every commit)
mvn test -Dgroups=unit

# Full validation: unit + integration (runs on PR)
mvn test -Dgroups="unit | integration"

# Nightly build: all tests including E2E
mvn test -Dgroups="unit | integration | e2e"

# Performance regression: weekly
mvn test -Dgroups=performance
```

### 4. Performance Regression Testing

**Code Reference:** New module `/performance-tests/`

```java
@Tag("performance")
@DisplayName("Query Performance Regression Tests")
public class QueryPerformanceTest {

    private static final double REGRESSION_THRESHOLD = 1.2;  // 20% slowdown

    @Test
    @DisplayName("Aggregate query performance should not regress")
    void testAggregateQueryPerformance() {
        // Baseline performance (from previous release)
        long baselineMs = getBaselinePerformance("aggregate_query");

        // Current performance
        long currentMs = benchmarkQuery(
            "SELECT region, SUM(sales) FROM sales GROUP BY region"
        );

        // Assert no significant regression
        double ratio = (double) currentMs / baselineMs;

        assertThat(ratio)
            .as("Query performance regression check")
            .isLessThan(REGRESSION_THRESHOLD);

        // Store new baseline if improved
        if (currentMs < baselineMs) {
            updateBaseline("aggregate_query", currentMs);
        }
    }

    private long benchmarkQuery(String sql) {
        // Warm-up
        for (int i = 0; i < 3; i++) {
            queryService.query(sql);
        }

        // Measure
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            long start = System.currentTimeMillis();
            queryService.query(sql);
            long end = System.currentTimeMillis();
            times.add(end - start);
        }

        // Return median time (more stable than average)
        Collections.sort(times);
        return times.get(times.size() / 2);
    }
}
```

### 5. Test Fixtures and Builders

**Problem:** Tests use complex object construction

```java
// Before: Complex test setup
@Test
public void testModelCreation() {
    NDataModel model = new NDataModel();
    model.setAlias("test_model");
    model.setProject("default");
    model.setRootFactTableName("sales_fact");
    model.setModelType(ModelType.BATCH);

    PartitionDesc partition = new PartitionDesc();
    partition.setPartitionDateColumn("order_date");
    partition.setPartitionType("APPEND");
    model.setPartitionDesc(partition);

    // ... 50 more lines of setup
}
```

**Solution: Test Data Builders**

**Code Reference:** New package `/test-utils/src/main/java/org/apache/kylin/test/builders/`

```java
public class NDataModelTestBuilder {

    private String alias = "test_model";
    private String project = "default";
    private String rootFactTable = "sales_fact";
    private ModelType modelType = ModelType.BATCH;
    private List<NamedColumn> dimensions = new ArrayList<>();
    private List<NDataModelMeasure> measures = new ArrayList<>();

    public static NDataModelTestBuilder aModel() {
        return new NDataModelTestBuilder();
    }

    public NDataModelTestBuilder withAlias(String alias) {
        this.alias = alias;
        return this;
    }

    public NDataModelTestBuilder withProject(String project) {
        this.project = project;
        return this;
    }

    public NDataModelTestBuilder withStreamingType() {
        this.modelType = ModelType.STREAMING;
        return this;
    }

    public NDataModelTestBuilder withDimension(String name, String type) {
        this.dimensions.add(createDimension(name, type));
        return this;
    }

    public NDataModelTestBuilder withMeasure(String name, String function, String column) {
        this.measures.add(createMeasure(name, function, column));
        return this;
    }

    public NDataModel build() {
        NDataModel model = new NDataModel();
        model.setAlias(alias);
        model.setProject(project);
        model.setRootFactTableName(rootFactTable);
        model.setModelType(modelType);
        model.setAllNamedColumns(dimensions);
        model.setAllMeasures(measures);
        return model;
    }
}

// Usage in tests:
@Test
void testModelCreation() {
    NDataModel model = aModel()
        .withAlias("sales_model")
        .withStreamingType()
        .withDimension("region", "string")
        .withDimension("product", "string")
        .withMeasure("total_sales", "SUM", "amount")
        .build();

    modelService.createModel(model);

    assertThat(modelManager.getModel(model.getId())).isNotNull();
}
```

### 6. Code Coverage Standards

**Add JaCoCo Plugin:**

```xml
<plugin>
    <groupId>org.jacoco</groupId>
    <artifactId>jacoco-maven-plugin</artifactId>
    <version>0.8.11</version>
    <executions>
        <execution>
            <goals>
                <goal>prepare-agent</goal>
            </goals>
        </execution>
        <execution>
            <id>report</id>
            <phase>test</phase>
            <goals>
                <goal>report</goal>
            </goals>
        </execution>
        <execution>
            <id>check</id>
            <phase>verify</phase>
            <goals>
                <goal>check</goal>
            </goals>
            <configuration>
                <rules>
                    <rule>
                        <element>PACKAGE</element>
                        <limits>
                            <limit>
                                <counter>LINE</counter>
                                <value>COVEREDRATIO</value>
                                <minimum>0.70</minimum> <!-- 70% line coverage -->
                            </limit>
                            <limit>
                                <counter>BRANCH</counter>
                                <value>COVEREDRATIO</value>
                                <minimum>0.60</minimum> <!-- 60% branch coverage -->
                            </limit>
                        </limits>
                    </rule>
                </rules>
            </configuration>
        </execution>
    </executions>
</plugin>
```

## Implementation Plan

### Phase 1: Foundation (Weeks 1-2)
- [ ] Update build dependencies (JUnit 5, Testcontainers, JaCoCo)
- [ ] Enable JUnit Vintage engine for backward compatibility
- [ ] Create test utilities module with builders
- [ ] Document migration guidelines

### Phase 2: Pilot Migration (Weeks 3-4)
- [ ] Migrate 2-3 modules to JUnit 5 (start with core-common)
- [ ] Create testcontainer-based integration tests for one module
- [ ] Establish test tagging conventions
- [ ] Update CI pipeline to run tagged tests separately

### Phase 3: Bulk Migration (Weeks 5-8)
- [ ] Migrate remaining modules to JUnit 5 (automated where possible)
- [ ] Add testcontainer support for Kafka, Zookeeper, MySQL tests
- [ ] Implement performance regression tests for critical queries
- [ ] Achieve 70% code coverage baseline

### Phase 4: Optimization (Weeks 9-10)
- [ ] Optimize slow tests (parallelize, reduce setup time)
- [ ] Create shared test fixtures
- [ ] Implement test result dashboards
- [ ] Document best practices

## Backwards Compatibility

**Gradual migration with vintage engine:**
- JUnit Vintage engine runs existing JUnit 4 tests
- Modules migrate incrementally
- No breaking changes to test infrastructure
- CI/CD pipelines updated gradually

## Success Metrics

**Primary:**
- **100% JUnit 5 migration** within 3 months
- **Test execution time reduced by 30%** through parallelization and optimization
- **70% code coverage** across all modules
- **Zero performance regressions** detected in releases

**Secondary:**
- Testcontainer-based integration tests for Kafka, Zookeeper, MySQL
- Performance regression test suite with 20+ benchmark queries
- Developer satisfaction survey shows improvement

## Open Questions

1. **Test data management:** Centralized test data repository or per-module?
   - **Proposed:** Per-module for ownership, shared utilities in test-utils

2. **Test execution infrastructure:** Run tests in containers in CI?
   - **Proposed:** Yes, use Docker in CI for consistency

3. **Performance baseline storage:** Where to store performance baselines?
   - **Proposed:** Git repository file `/performance-tests/baselines.json`

## References

- JUnit 5 User Guide: https://junit.org/junit5/docs/current/user-guide/
- Testcontainers: https://www.testcontainers.org/
- JaCoCo Code Coverage: https://www.jacoco.org/
- Current test structure: [`/src/*/src/test/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src)
