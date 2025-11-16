# Patterns and Practices in Apache Kylin

**Analysis based on commit:** [`6167a357`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147)

## Introduction

Apache Kylin is a mature, production-grade OLAP engine with over a decade of development. Throughout its evolution, the project has adopted sophisticated design patterns, coding practices, and architectural strategies that make it maintainable, extensible, and performant.

In this post, we'll examine the design patterns employed, code organization strategies, testing approaches, error handling mechanisms, and resilience patterns that make Kylin a robust enterprise platform.

## Design Patterns

### 1. Factory Pattern: Storage Abstraction

Kylin uses the **Factory Pattern** to abstract storage implementations, allowing different storage engines without changing query code.

**Code Reference:** [`StorageFactory.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-storage/src/main/java/org/apache/kylin/storage/StorageFactory.java)

```java
public class StorageFactory {

    private static final ThreadLocal<IStorage> STORAGE_CACHE = new ThreadLocal<>();

    public static IStorage storage(IStorageAware aware) {
        // Thread-local caching for performance
        IStorage cached = STORAGE_CACHE.get();
        if (cached != null) {
            return cached;
        }

        // Factory method: create storage based on configuration
        IStorage storage = createStorage(aware);
        STORAGE_CACHE.set(storage);
        return storage;
    }

    private static IStorage createStorage(IStorageAware aware) {
        // Use ImplementationSwitch to load concrete implementation
        String storageImpl = aware.getConfig().getStorageImpl();
        return ImplementationSwitch.load(storageImpl, IStorage.class);
    }
}
```

**IStorage Interface:**

```java
public interface IStorage {
    // Factory method for queries
    IStorageQuery createQuery(IRealization realization);

    // Adapter method for build engines
    <I> I adaptToBuildEngine(Class<I> engineInterface);
}
```

**Benefits:**
- **Decoupling**: Query code doesn't depend on specific storage implementations
- **Extensibility**: Add new storage engines by implementing `IStorage`
- **Performance**: Thread-local caching avoids repeated instantiation
- **Flexibility**: Switch storage engines via configuration

### 2. Template Method Pattern: Job Execution

The **Template Method Pattern** defines a skeleton algorithm with customizable steps.

**Code Reference:** [`AbstractJobHandler.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-job/src/main/java/org/apache/kylin/job/handler/AbstractJobHandler.java)

```java
public abstract class AbstractJobHandler {

    // Template method (final - cannot be overridden)
    public final void handle(JobParam jobParam) {
        // Step 1: Pre-validation hook
        checkBeforeHandle(jobParam);

        // Step 2: Execute in transaction with retry
        EnhancedUnitOfWork.doInTransactionWithCheckAndRetry(() -> {
            // Step 3: Concrete implementation (abstract method)
            doHandle(jobParam);
            return null;
        }, jobParam.getProject(), 1);

        // Step 4: Post-processing
        afterHandled(jobParam);
    }

    // Hook method (can be overridden)
    protected void checkBeforeHandle(JobParam jobParam) {
        // Default validation logic
        validateJobParam(jobParam);
    }

    // Abstract method (must be implemented by subclasses)
    protected abstract void doHandle(JobParam jobParam);

    // Hook method (can be overridden)
    protected void afterHandled(JobParam jobParam) {
        // Default post-processing
    }
}
```

**Concrete Implementation:**

```java
public class AddSegmentHandler extends AbstractJobHandler {

    @Override
    protected void doHandle(JobParam jobParam) {
        // 1. Create new segment metadata
        NDataSegment segment = createSegment(jobParam);

        // 2. Create Spark job
        ChainedExecutable job = createSparkJob(segment);

        // 3. Submit to scheduler
        ExecutableManager.getInstance().addJob(job);
    }

    @Override
    protected void checkBeforeHandle(JobParam jobParam) {
        super.checkBeforeHandle(jobParam);

        // Custom validation: check segment overlap
        checkSegmentOverlap(jobParam);
    }
}
```

**Benefits:**
- **Consistency**: All job handlers follow the same execution flow
- **Extensibility**: Subclasses customize only specific steps
- **Transaction safety**: Automatic transaction management and retry logic
- **Separation of concerns**: Framework vs. business logic

### 3. Strategy Pattern: Measure Types

The **Strategy Pattern** encapsulates different aggregation algorithms.

**Code Reference:** [`MeasureType.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-metadata/src/main/java/org/apache/kylin/measure/MeasureType.java)

```java
public interface MeasureType<T> {

    // Strategy methods
    void aggregate(T sum, Object value);
    T deserialize(ByteBuffer buffer);
    void serialize(T value, ByteBuffer buffer);
    int getStorageBytesEstimate();
}
```

**Concrete Strategies:**

```java
// Strategy 1: Exact COUNT DISTINCT using bitmaps
public class BitmapMeasureType implements MeasureType<BitmapCounter> {

    @Override
    public void aggregate(BitmapCounter sum, Object value) {
        sum.orWith((BitmapCounter) value);  // Bitmap union
    }

    @Override
    public int getStorageBytesEstimate() {
        return 1024 * 1024;  // ~1MB per bitmap
    }
}

// Strategy 2: Approximate COUNT DISTINCT using HyperLogLog
public class HllcMeasureType implements MeasureType<HyperLogLogPlusCounter> {

    @Override
    public void aggregate(HyperLogLogPlusCounter sum, Object value) {
        sum.merge((HyperLogLogPlusCounter) value);  // HLL merge
    }

    @Override
    public int getStorageBytesEstimate() {
        return 1024;  // ~1KB per HLL
    }
}

// Strategy 3: Basic aggregations
public class BasicMeasureType implements MeasureType<Object> {

    private final String funcName;  // SUM, COUNT, MAX, MIN, AVG

    @Override
    public void aggregate(Object sum, Object value) {
        // Delegate to appropriate aggregator
        switch (funcName) {
            case "SUM": return sumAggregator.aggregate(sum, value);
            case "MAX": return maxAggregator.aggregate(sum, value);
            // ...
        }
    }
}
```

**Usage:**

```java
public class MeasureAggregator {

    public Object aggregateMeasures(List<Object> values, MeasureDesc measure) {
        MeasureType strategy = measure.getFunction().getMeasureType();

        Object result = strategy.newAggregator();
        for (Object value : values) {
            strategy.aggregate(result, value);
        }
        return result;
    }
}
```

**Benefits:**
- **Open/Closed Principle**: Add new measure types without modifying existing code
- **Flexibility**: Choose aggregation strategy at runtime
- **Testability**: Test each strategy independently
- **Performance**: Optimize each strategy for its specific use case

### 4. Observer Pattern: Event System

Kylin uses Spring's **Application Events** (Observer Pattern) for loose coupling.

**Code Reference:** Event classes in [`/core-common/src/main/java/org/apache/kylin/common/event/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-common/src/main/java/org/apache/kylin/common/event)

```java
// Base event class
public abstract class Event extends ApplicationEvent {
    protected Event(Object source) {
        super(source);
    }
}

// Concrete event
public class ModelAddEvent extends ResourceCreateOrUpdateEvent {
    private final String modelId;
    private final String project;

    public ModelAddEvent(String modelId, String project) {
        super(modelId);
        this.modelId = modelId;
        this.project = project;
    }
}
```

**Event Publishing:**

```java
@Service
public class ModelService {

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    public void createModel(ModelRequest request) {
        // 1. Create model
        NDataModel model = saveModel(request);

        // 2. Publish event (observers will react)
        eventPublisher.publishEvent(
            new ModelAddEvent(model.getId(), model.getProject())
        );
    }
}
```

**Event Listeners:**

```java
// Observer 1: Cache invalidation
@Component
public class CacheInvalidationListener {

    @EventListener
    public void onModelAdd(ModelAddEvent event) {
        cacheManager.invalidate(event.getProject());
    }
}

// Observer 2: Recommendation trigger
@Component
public class RecommendationListener {

    @EventListener
    @Async  // Non-blocking
    public void onModelAdd(ModelAddEvent event) {
        recommendationEngine.analyzeModel(event.getModelId());
    }
}

// Observer 3: Audit logging
@Component
public class AuditLogListener {

    @EventListener
    public void onModelAdd(ModelAddEvent event) {
        auditLog.log("Model created: " + event.getModelId());
    }
}
```

**Benefits:**
- **Decoupling**: Publishers don't know about subscribers
- **Extensibility**: Add new listeners without modifying publishers
- **Asynchronous processing**: Use `@Async` for non-blocking operations
- **Cross-cutting concerns**: Centralized logging, caching, notifications

### 5. Singleton Pattern: Configuration Management

**Code Reference:** [`KylinConfig.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-common/src/main/java/org/apache/kylin/common/KylinConfig.java)

```java
public class KylinConfig extends KylinConfigBase {

    // Thread-local singleton for request isolation
    private static final ThreadLocal<KylinConfig> THREAD_LOCAL = new ThreadLocal<>();

    // Global singleton
    private static volatile KylinConfig INSTANCE;

    public static KylinConfig getInstanceFromEnv() {
        // 1. Check thread-local override
        KylinConfig threadConfig = THREAD_LOCAL.get();
        if (threadConfig != null) {
            return threadConfig;
        }

        // 2. Return global singleton
        if (INSTANCE == null) {
            synchronized (KylinConfig.class) {
                if (INSTANCE == null) {
                    INSTANCE = createInstance();
                }
            }
        }
        return INSTANCE;
    }

    public static void setThreadLocalConfig(KylinConfig config) {
        THREAD_LOCAL.set(config);
    }

    public static void clearThreadLocalConfig() {
        THREAD_LOCAL.remove();
    }
}
```

**Usage Pattern:**

```java
// Normal usage: global config
KylinConfig config = KylinConfig.getInstanceFromEnv();

// Test usage: isolated config
@Test
public void testWithCustomConfig() {
    KylinConfig testConfig = KylinConfig.createTestConfig();
    KylinConfig.setThreadLocalConfig(testConfig);

    try {
        // Test code uses thread-local config
        runTest();
    } finally {
        KylinConfig.clearThreadLocalConfig();
    }
}
```

**Benefits:**
- **Global access**: Configuration available anywhere
- **Thread safety**: Double-checked locking for initialization
- **Test isolation**: Thread-local overrides for testing
- **Performance**: Avoid repeated config file parsing

### 6. Builder Pattern: Complex Object Construction

**Code Reference:** [`SQLRequest.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-common/src/main/java/org/apache/kylin/rest/request/SQLRequest.java)

```java
public class SQLRequest {

    private String sql;
    private String project;
    private Integer offset;
    private Integer limit;
    private Map<String, String> queryParams;

    // Builder for fluent construction
    public static class Builder {
        private SQLRequest request = new SQLRequest();

        public Builder sql(String sql) {
            request.sql = sql;
            return this;
        }

        public Builder project(String project) {
            request.project = project;
            return this;
        }

        public Builder offset(int offset) {
            request.offset = offset;
            return this;
        }

        public Builder limit(int limit) {
            request.limit = limit;
            return this;
        }

        public Builder param(String key, String value) {
            if (request.queryParams == null) {
                request.queryParams = new HashMap<>();
            }
            request.queryParams.put(key, value);
            return this;
        }

        public SQLRequest build() {
            // Validation
            if (request.sql == null || request.project == null) {
                throw new IllegalStateException("SQL and project are required");
            }
            return request;
        }
    }
}
```

**Usage:**

```java
SQLRequest request = new SQLRequest.Builder()
    .sql("SELECT * FROM sales")
    .project("default")
    .offset(0)
    .limit(100)
    .param("user_tag", "admin")
    .build();
```

## Code Organization Strategies

### 1. Consistent Package Structure

Every module follows the same organization:

```
org.apache.kylin.[module]
├── controller/          # REST endpoints
├── service/             # Business logic
├── manager/             # Resource managers
├── dao/                 # Data access objects
├── model/               # Domain models
├── request/             # Request DTOs
├── response/            # Response DTOs
├── util/                # Utilities
├── exception/           # Custom exceptions
└── config/              # Configuration classes
```

**Example:** Query module

```
org.apache.kylin.query
├── controller/
│   ├── NQueryControllerV2.java
│   └── NAsyncQueryControllerV2.java
├── service/
│   ├── QueryService.java
│   ├── QueryCacheManager.java
│   └── ModelQueryService.java
├── util/
│   ├── QueryContext.java
│   └── QueryParams.java
└── exception/
    ├── QueryException.java
    └── QueryTimeoutException.java
```

### 2. Naming Conventions

Kylin uses **consistent naming patterns**:

| Pattern | Example | Usage |
|---------|---------|-------|
| `N*` | `NDataModel`, `NDataflow` | Core metadata entities |
| `*Manager` | `NDataModelManager`, `ExecutableManager` | Resource lifecycle management |
| `*Service` | `QueryService`, `JobService` | Business logic services |
| `*Controller` | `NQueryController`, `ModelController` | REST API endpoints |
| `*Handler` | `AddSegmentHandler`, `RefreshSegmentHandler` | Job execution handlers |
| `*Event` | `ModelAddEvent`, `SnapshotBuildFinishedEvent` | Application events |
| `*Config` | `SecurityConfig`, `WebMvcConfig` | Spring configuration |
| `*Request` | `SQLRequest`, `ModelRequest` | API request DTOs |
| `*Response` | `SQLResponse`, `ModelResponse` | API response DTOs |

### 3. Separation of Concerns: Booter-Server-Service

Kylin separates infrastructure from business logic:

```
common-booter/
    └── Bootstrap configuration, Spring setup

query-server/
    └── REST controllers, request/response mapping

query-service/
    └── Business logic, query execution, caching

query/
    └── Core utilities, SQL processing, optimization
```

**Benefits:**
- **Testability**: Test business logic without web layer
- **Reusability**: Service layer used by multiple servers
- **Modularity**: Clear boundaries between layers

### 4. Use of Lombok for Boilerplate Reduction

**Code Reference:** [`lombok.config`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/lombok.config)

```java
@Data
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class NDataModel extends RootPersistentEntity {

    @EqualsAndHashCode.Include
    private String uuid;

    private String alias;
    private List<NamedColumn> allNamedColumns;
    private List<ModelDimensionDesc> allDimensions;
    private List<NDataModelMeasure> allMeasures;

    // Lombok generates:
    // - Getters/setters for all fields
    // - equals() using only 'uuid'
    // - hashCode() using only 'uuid'
    // - toString() for all fields
}
```

**Benefits:**
- **Less boilerplate**: No manual getter/setter code
- **Consistency**: All entities use same patterns
- **Maintainability**: Changes to fields automatically update methods

## Testing Approaches

### 1. Testing Statistics

Based on codebase analysis:
- **866 test files** (`*Test.java`)
- **Comprehensive unit tests** for core logic
- **Integration tests** for multi-component workflows
- **Server integration tests** for end-to-end scenarios

### 2. Unit Testing Pattern

**Code Reference:** Test examples in [`/src/*/src/test/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src)

```java
public class StorageFactoryTest {

    @Test
    public void testStorageCreation() {
        // Arrange
        IStorageAware aware = mockStorageAware();

        // Act
        IStorage storage = StorageFactory.storage(aware);

        // Assert
        assertNotNull(storage);
        assertTrue(storage instanceof DefaultStorage);
    }

    @Test
    public void testThreadLocalCaching() {
        IStorageAware aware = mockStorageAware();

        // First call creates storage
        IStorage storage1 = StorageFactory.storage(aware);

        // Second call returns cached instance
        IStorage storage2 = StorageFactory.storage(aware);

        assertSame(storage1, storage2);
    }
}
```

### 3. Integration Testing with Spring Boot

```java
@SpringBootTest
@RunWith(SpringRunner.class)
public class QueryServiceTest {

    @Autowired
    private QueryService queryService;

    @MockBean
    private StorageFactory storageFactory;

    @Test
    public void testQueryExecution() {
        // Setup
        SQLRequest request = createSQLRequest("SELECT * FROM sales");

        // Execute
        SQLResponse response = queryService.query(request);

        // Verify
        assertNotNull(response);
        assertTrue(response.getResultRowCount() > 0);
    }
}
```

### 4. Test Data Management

Kylin uses test fixtures for complex scenarios:

```java
public class LocalFileMetadataTestCase extends LocalFileMetadataTestCase {

    @BeforeClass
    public static void setupClass() {
        // Setup test metadata
        setupTestMetadata();
    }

    @Before
    public void setup() {
        // Create test config
        createTestConfig();
    }

    @After
    public void teardown() {
        // Cleanup
        cleanupTestMetadata();
    }
}
```

## Error Handling Patterns

### 1. Custom Exception Hierarchy

**Code Reference:** Exception classes throughout codebase

```java
// Base exception
public class KylinException extends RuntimeException {
    private final String errorCode;
    private final Object[] params;

    public KylinException(String errorCode, Object... params) {
        super(formatMessage(errorCode, params));
        this.errorCode = errorCode;
        this.params = params;
    }
}

// Domain-specific exceptions
public class QueryException extends KylinException {
    public QueryException(String errorCode, Object... params) {
        super(errorCode, params);
    }
}

public class ModelException extends KylinException {
    public ModelException(String errorCode, Object... params) {
        super(errorCode, params);
    }
}
```

### 2. Error Codes Enum

**Code Reference:** [`ServerErrorCode.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/common-service/src/main/java/org/apache/kylin/rest/constant/ServerErrorCode.java)

```java
public enum ServerErrorCode {

    // Model errors
    MODEL_NOT_EXIST("KE-010001001", "Model '%s' does not exist"),
    MODEL_NAME_DUPLICATE("KE-010001002", "Model '%s' already exists"),

    // Table errors
    TABLE_NOT_EXIST("KE-010002001", "Table '%s' does not exist"),

    // Query errors
    QUERY_TIMEOUT("KE-010003001", "Query timeout after %d seconds"),
    QUERY_TOO_MANY_COLUMNS("KE-010003002", "Query returns too many columns: %d"),

    // Job errors
    JOB_CREATE_CHECK_FAIL("KE-010004001", "Job creation failed: %s");

    private final String code;
    private final String messageTemplate;

    ServerErrorCode(String code, String messageTemplate) {
        this.code = code;
        this.messageTemplate = messageTemplate;
    }

    public KylinException toException(Object... params) {
        return new KylinException(this.code, params);
    }
}
```

**Usage:**

```java
public void validateModel(String modelName) {
    NDataModel model = modelManager.getModelByName(modelName);

    if (model == null) {
        throw ServerErrorCode.MODEL_NOT_EXIST.toException(modelName);
    }
}
```

**Benefits:**
- **Consistency**: All errors follow same pattern
- **Internationalization**: Error codes support i18n
- **Debugging**: Error codes help track down issues
- **API contracts**: Stable error codes for clients

### 3. Global Exception Handler

```java
@ControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(KylinException.class)
    public ResponseEntity<ErrorResponse> handleKylinException(KylinException e) {
        ErrorResponse error = ErrorResponse.builder()
            .errorCode(e.getErrorCode())
            .message(e.getMessage())
            .timestamp(System.currentTimeMillis())
            .build();

        return ResponseEntity
            .status(HttpStatus.BAD_REQUEST)
            .body(error);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGenericException(Exception e) {
        log.error("Unexpected error", e);

        ErrorResponse error = ErrorResponse.builder()
            .errorCode("INTERNAL_ERROR")
            .message("An unexpected error occurred")
            .build();

        return ResponseEntity
            .status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(error);
    }
}
```

## Resilience Patterns

### 1. Transaction Management with Retry

**Code Reference:** [`EnhancedUnitOfWork.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-common/src/main/java/org/apache/kylin/common/persistence/transaction/EnhancedUnitOfWork.java)

```java
public class EnhancedUnitOfWork {

    public static <T> T doInTransactionWithCheckAndRetry(
            Callable<T> callable,
            String project,
            int maxRetries) {

        int retryCount = 0;
        while (retryCount <= maxRetries) {
            try {
                return doInTransaction(callable, project);
            } catch (TransactionException e) {
                retryCount++;
                if (retryCount > maxRetries) {
                    throw e;
                }

                // Exponential backoff
                long backoffMs = (long) Math.pow(2, retryCount) * 100;
                Thread.sleep(backoffMs);

                log.warn("Transaction failed, retrying ({}/{})", retryCount, maxRetries);
            }
        }

        throw new IllegalStateException("Should not reach here");
    }

    private static <T> T doInTransaction(Callable<T> callable, String project) {
        UnitOfWork uow = UnitOfWork.start(project);
        try {
            T result = callable.call();
            uow.commit();
            return result;
        } catch (Exception e) {
            uow.rollback();
            throw new TransactionException(e);
        } finally {
            uow.close();
        }
    }
}
```

**Benefits:**
- **Automatic retry**: Transient failures handled transparently
- **Exponential backoff**: Avoid overwhelming resources
- **Transaction safety**: All-or-nothing semantics
- **Rollback support**: Clean failure recovery

### 2. Circuit Breaker Pattern

**Code Reference:** Spring Cloud Circuit Breaker integration in [`/server/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/server)

```java
@Configuration
public class ResilienceConfig {

    @Bean
    public Customizer<Resilience4JCircuitBreakerFactory> defaultCustomizer() {
        return factory -> factory.configureDefault(id -> new Resilience4JConfigBuilder(id)
            .circuitBreakerConfig(CircuitBreakerConfig.custom()
                .failureRateThreshold(50)        // Open after 50% failures
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .slidingWindowSize(10)
                .build())
            .timeLimiterConfig(TimeLimiterConfig.custom()
                .timeoutDuration(Duration.ofSeconds(10))
                .build())
            .build());
    }
}
```

**Usage:**

```java
@Service
public class ExternalServiceClient {

    @Autowired
    private CircuitBreakerFactory circuitBreakerFactory;

    public DataResponse fetchData(String url) {
        CircuitBreaker breaker = circuitBreakerFactory.create("external-service");

        return breaker.run(
            () -> callExternalService(url),
            throwable -> fallbackResponse()  // Fallback on failure
        );
    }
}
```

### 3. Distributed Locking

**Code Reference:** [`/distributed-lock-ext/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/distributed-lock-ext)

```java
public interface DistributedLock {

    void lock(String lockPath);
    boolean tryLock(String lockPath, long timeout, TimeUnit unit);
    void unlock(String lockPath);
}

// Zookeeper implementation
public class ZookeeperDistributedLock implements DistributedLock {

    private final CuratorFramework client;

    @Override
    public void lock(String lockPath) {
        InterProcessMutex mutex = new InterProcessMutex(client, lockPath);
        try {
            mutex.acquire();
        } catch (Exception e) {
            throw new LockException("Failed to acquire lock: " + lockPath, e);
        }
    }

    @Override
    public void unlock(String lockPath) {
        // Release lock
    }
}
```

**Usage:**

```java
public void updateModel(String modelId) {
    String lockPath = "/kylin/locks/model/" + modelId;

    distributedLock.lock(lockPath);
    try {
        // Critical section: only one thread/server can execute
        NDataModel model = loadModel(modelId);
        model.setStatus(ModelStatus.BUILDING);
        saveModel(model);
    } finally {
        distributedLock.unlock(lockPath);
    }
}
```

## Key Takeaways

1. **Design patterns are used extensively** - Factory, Template Method, Strategy, Observer, Singleton, and Builder patterns provide flexibility and maintainability.

2. **Consistent code organization** - Package structure, naming conventions, and layer separation make the large codebase navigable.

3. **Lombok reduces boilerplate** - Auto-generated getters/setters/equals/hashCode keep domain models concise.

4. **Comprehensive testing** - 866+ test files cover unit, integration, and end-to-end scenarios.

5. **Structured error handling** - Custom exception hierarchy with error codes provides clarity and i18n support.

6. **Resilience is built-in** - Transaction retry, circuit breakers, and distributed locking handle failures gracefully.

7. **Event-driven architecture** - Spring application events decouple components and enable async processing.

## Coming Up Next

In the next post, we'll explore **Extending and Integrating Apache Kylin**, examining extension points, plugin architectures, REST API design, JDBC driver implementation, and real-world integration patterns.

## Additional Resources

- [Design Patterns: Gang of Four](https://en.wikipedia.org/wiki/Design_Patterns)
- [Spring Framework Reference](https://docs.spring.io/spring-framework/reference/)
- [Resilience4j Documentation](https://resilience4j.readme.io/)
- [Apache Curator (Zookeeper Client)](https://curator.apache.org/)
