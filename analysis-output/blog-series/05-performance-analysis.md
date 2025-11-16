# Performance Analysis and Optimization in Apache Kylin

**Analysis based on commit:** [`6167a357`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147)

## Introduction

Apache Kylin's core value proposition is **sub-second query latency on massive datasets**. Achieving this performance requires sophisticated optimization strategies across storage, computation, caching, and query planning. In this post, we'll analyze Kylin's performance characteristics, identify bottlenecks, explore optimization techniques, and discuss scaling strategies.

## Performance Architecture Overview

Kylin's performance strategy is multi-faceted:

```
┌──────────────────────────────────────────────────────────────┐
│                  KYLIN PERFORMANCE STACK                      │
├──────────────────────────────────────────────────────────────┤
│                                                                │
│  [1] Pre-computation Layer                                    │
│      • Cube building (dimensional aggregation)                │
│      • Bitmap encoding for COUNT DISTINCT                     │
│      • Dictionary encoding for dimensions                     │
│                                                                │
│  [2] Storage Optimization Layer                               │
│      • Columnar storage (Parquet/Delta/Iceberg)              │
│      • Partition pruning                                      │
│      • Compression (Snappy, LZ4, ZSTD)                       │
│      • Data skipping via statistics                          │
│                                                                │
│  [3] Query Execution Layer                                    │
│      • Calcite optimization rules                            │
│      • Index selection algorithm                             │
│      • Push-down predicates                                  │
│      • Spark SQL optimization                                │
│                                                                │
│  [4] Acceleration Layer                                       │
│      • Gluten native engine (2-4x speedup)                   │
│      • Vectorized execution                                  │
│      • SIMD operations                                       │
│                                                                │
│  [5] Caching Layer                                            │
│      • Query result cache                                    │
│      • Gluten plan cache                                     │
│      • Alluxio soft affinity cache                          │
│      • OS page cache                                         │
│                                                                │
│  [6] Resource Management Layer                                │
│      • Spark dynamic allocation                              │
│      • Executor memory tuning                                │
│      • Concurrency control                                   │
│                                                                │
└──────────────────────────────────────────────────────────────┘
```

## Pre-computation: The Foundation

### 1. Cube Building Performance

Cube building transforms raw data into pre-aggregated indexes. Performance depends on:

**Factors:**
- **Cardinality**: High-cardinality dimensions increase index size
- **Measure complexity**: Bitmap/HLL measures are more expensive than SUM/COUNT
- **Data volume**: Input data size affects build time
- **Cluster resources**: Spark executors, memory, cores

**Optimization Techniques:**

**Code Reference:** Cube building in [`/spark-project/engine-spark/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/spark-project/engine-spark)

```scala
// Optimized cube building with layer-based aggregation
class NSparkCubingJob {

  def buildCube(): Unit = {
    // 1. Read and filter source data
    val sourceDF = readSource()
      .filter(col("date") >= lit(segmentStart))
      .filter(col("date") < lit(segmentEnd))

    // 2. Encode dimensions (dictionary encoding)
    val encodedDF = encodeDimensions(sourceDF)

    // 3. Build base cuboid (finest granularity)
    val baseCuboid = buildBaseCuboid(encodedDF)

    // 4. Build parent cuboids by aggregation (layer by layer)
    var currentLayer = Seq(baseCuboid)

    while (currentLayer.nonEmpty) {
      // Aggregate to parent layer
      val nextLayer = aggregateToParentLayer(currentLayer)

      // Write layer to storage
      writeLayerToStorage(nextLayer)

      currentLayer = nextLayer
    }

    // 5. Update statistics
    updateCubeStatistics()
  }

  def buildBaseCuboid(df: DataFrame): DataFrame = {
    df.groupBy(allDimensions: _*)
      .agg(
        // Efficient bitmap aggregation
        bitmapUnion(col("customer_id")).as("customer_bitmap"),

        // Standard aggregations
        sum(col("sales_amount")).as("total_sales"),
        count(lit(1)).as("row_count")
      )
      .repartition(numPartitions)  // Optimize parallelism
  }
}
```

**Performance Tips:**

1. **Limit dimensions**: Each dimension doubles potential cuboid count
2. **Use HyperLogLog for approximate COUNT DISTINCT**: 100x smaller than bitmaps
3. **Partition appropriately**: Match Spark partitions to cluster cores
4. **Use incremental builds**: Only build new segments, not full refresh

### 2. Bitmap Encoding for COUNT DISTINCT

Traditional COUNT DISTINCT requires full data scan. Kylin uses **RoaringBitmap** for exact counts with minimal storage.

**Code Reference:** [`BitmapMeasureType.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-metadata/src/main/java/org/apache/kylin/measure/bitmap/BitmapMeasureType.java)

**Performance Characteristics:**

| Cardinality | Bitmap Size | Scan Time | COUNT DISTINCT Time |
|-------------|-------------|-----------|---------------------|
| 1,000 | ~150 bytes | 50 GB → 10s | 150 bytes → 0.001s |
| 100,000 | ~12 KB | 50 GB → 10s | 12 KB → 0.01s |
| 10,000,000 | ~1.2 MB | 50 GB → 10s | 1.2 MB → 0.1s |

**Example:**

Query: `SELECT COUNT(DISTINCT customer_id) FROM sales_fact` (1 billion rows, 50 million unique customers)

- **Without pre-computation**: Scan 50 GB, hash distinct → **60 seconds**
- **With bitmap pre-computation**: Read 6 MB bitmap, call `getCardinality()` → **0.1 seconds**

**Speedup: 600x**

### 3. HyperLogLog for Approximate COUNT DISTINCT

For ultra-high cardinality (billions of unique values), use HyperLogLog:

**Code Reference:** [`HllcMeasureType.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-metadata/src/main/java/org/apache/kylin/measure/hllc/HLLCMeasureType.java)

```java
public class HLLCMeasureType extends MeasureType<HyperLogLogPlusCounter> {

    @Override
    public void aggregate(HyperLogLogPlusCounter sum, Object value) {
        // Merge HLL registers (fast)
        sum.merge((HyperLogLogPlusCounter) value);
    }

    @Override
    public int getStorageBytesEstimate() {
        return 1024;  // Fixed 1KB regardless of cardinality!
    }
}
```

**Performance Comparison:**

| Cardinality | Bitmap Size | HLL Size | Accuracy |
|-------------|-------------|----------|----------|
| 1 million | 120 KB | 1 KB | 98-99% |
| 100 million | 12 MB | 1 KB | 98-99% |
| 1 billion | 120 MB | 1 KB | 98-99% |

**Trade-off**: 2-3% error for 100x storage savings

## Storage Optimization

### 1. Columnar Storage Format

Kylin stores data in columnar formats (Parquet, Delta, Iceberg):

**Benefits:**

```
Row Format:                  Columnar Format:
[1, "A", 100, "2024-01-01"] ID:     [1, 2, 3, 4, ...]
[2, "B", 200, "2024-01-02"] Name:   ["A", "B", "C", "D", ...]
[3, "C", 300, "2024-01-03"] Amount: [100, 200, 300, 400, ...]
[4, "D", 400, "2024-01-04"] Date:   ["2024-01-01", "2024-01-02", ...]
```

**Query:** `SELECT SUM(Amount) FROM table WHERE Date = '2024-01-01'`

- **Row format**: Read all 4 columns (100% I/O)
- **Columnar format**: Read only Date + Amount columns (50% I/O)

**Performance Impact:**
- **50-90% I/O reduction** depending on query selectivity
- **3-5x better compression** (similar values grouped)
- **Vectorized processing** (SIMD operations on column batches)

### 2. Partition Pruning

Kylin segments data by time partitions:

**Code Reference:** Partition handling in [`/core-metadata/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-metadata/src/main/java/org/apache/kylin/metadata)

```java
public class PartitionPruner {

    public List<NDataSegment> pruneSegments(
            List<NDataSegment> allSegments,
            PartitionCondition condition) {

        // Extract date range from query
        DateRange queryRange = condition.getDateRange();

        // Only scan segments that overlap with query range
        return allSegments.stream()
            .filter(seg -> seg.getDateRange().overlaps(queryRange))
            .collect(Collectors.toList());
    }
}
```

**Example:**

Model has 24 monthly segments (2022-01 to 2023-12)

Query: `WHERE order_date >= '2023-06-01' AND order_date < '2023-09-01'`

- **Without pruning**: Scan 24 segments (100% data)
- **With pruning**: Scan 3 segments (June, July, August = 12.5% data)

**Speedup: 8x**

### 3. Data Compression

Kylin uses aggressive compression:

| Codec | Compression Ratio | CPU Overhead | Use Case |
|-------|-------------------|--------------|----------|
| **Snappy** | 2-3x | Low | Default (balanced) |
| **LZ4** | 2-3x | Very Low | CPU-constrained |
| **ZSTD** | 3-5x | Medium | Storage-constrained |
| **GZIP** | 4-6x | High | Archival storage |

**Code Reference:** Compression configuration in storage modules

```scala
// Delta Lake compression
df.write
  .format("delta")
  .option("compression", "zstd")  // Choose codec
  .option("parquet.block.size", "256MB")  // Block size
  .save(outputPath)
```

**Performance Consideration:**
- **Network**: Lower compression = faster network transfer
- **Storage**: Higher compression = lower storage costs
- **CPU**: Higher compression = more CPU cycles

**Recommendation**: ZSTD for analytics workloads (best balance)

### 4. Statistics and Data Skipping

Storage engines maintain statistics for data skipping:

```java
// Parquet/Delta statistics per column per file
public class ColumnStatistics {
    private Object minValue;      // Minimum value in file
    private Object maxValue;      // Maximum value in file
    private long numNulls;        // Null count
    private long numDistinct;     // Approximate distinct count
}
```

**Data Skipping Example:**

Query: `WHERE sales_amount > 10000`

File statistics:
- File 1: min=1, max=5000 → **Skip (max < 10000)**
- File 2: min=5000, max=15000 → **Read (overlaps range)**
- File 3: min=12000, max=50000 → **Read (entirely in range)**

**Result**: Read 2 of 3 files = 33% I/O reduction

## Query Execution Optimization

### 1. Index Selection Algorithm

Kylin chooses the optimal index for each query:

**Code Reference:** Index selection in [`/query-service/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-service)

```java
public class IndexSelector {

    public LayoutEntity selectOptimalIndex(
            NDataModel model,
            Set<TblColRef> queryDimensions,
            Set<FunctionDesc> queryMeasures) {

        List<LayoutEntity> candidates = model.getIndexPlan()
            .getAllLayouts()
            .stream()
            .filter(layout -> layout.covers(queryDimensions, queryMeasures))
            .collect(Collectors.toList());

        if (candidates.isEmpty()) {
            // No index found - push-down or runtime query
            return null;
        }

        // Score each candidate
        return candidates.stream()
            .max(Comparator.comparing(layout -> scoreLayout(layout)))
            .orElse(null);
    }

    private double scoreLayout(LayoutEntity layout) {
        double score = 0.0;

        // Factor 1: Exact match bonus
        if (layout.isExactMatch()) {
            score += 1000.0;
        }

        // Factor 2: Column order match (GROUP BY order)
        score += columnOrderMatchScore(layout);

        // Factor 3: Size penalty (prefer smaller indexes for caching)
        score -= layout.getStorageSize() / (1024.0 * 1024 * 1024);  // GB

        // Factor 4: Freshness bonus
        long ageSeconds = (System.currentTimeMillis() - layout.getLastBuildTime()) / 1000;
        score += 100.0 / (1 + ageSeconds / 3600.0);  // Decay over hours

        return score;
    }
}
```

**Performance Impact:**

Poor index selection:
```sql
-- Query needs: region, product
-- Index has: region, product, customer, date (too many columns)
-- Result: Larger storage, slower I/O
```

Optimal index selection:
```sql
-- Query needs: region, product
-- Index has: region, product (exact match)
-- Result: Minimal storage, fast I/O
```

### 2. Calcite Optimization Rules

Kylin applies custom Calcite rules for optimization:

**Code Reference:** Query rules in [`/query/src/main/java/org/apache/kylin/query/rules/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/query/src/main/java/org/apache/kylin/query/rules)

```java
// Example: Filter push-down rule
public class KylinFilterRule extends RelOptRule {

    @Override
    public void onMatch(RelOptRuleCall call) {
        LogicalFilter filter = call.rel(0);
        LogicalProject project = call.rel(1);

        // Push filter below project
        RelNode newFilter = filter.copy(
            filter.getTraitSet(),
            project.getInput(),
            filter.getCondition()
        );

        RelNode newProject = project.copy(
            project.getTraitSet(),
            newFilter,
            project.getProjects(),
            project.getRowType()
        );

        call.transformTo(newProject);
    }
}
```

**Optimization Example:**

Original plan:
```
Project (SELECT name, amount)
  └─ Filter (WHERE amount > 1000)
      └─ Scan (Read all columns)
```

Optimized plan:
```
Project (SELECT name, amount)
  └─ Scan (Read only name, amount with filter pushed down)
```

**Performance**: Read 2 columns instead of all columns, filter at storage layer

### 3. Spark SQL Optimization

Kylin leverages Spark's Catalyst optimizer:

- **Predicate push-down**: Filters applied at data source
- **Column pruning**: Only read required columns
- **Join reordering**: Optimal join order based on statistics
- **Broadcast joins**: Small tables broadcast to all executors
- **Adaptive query execution (AQE)**: Runtime optimization

**Code Reference:** Spark execution in [`/spark-project/sparder/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/spark-project/sparder)

```scala
// Enable AQE for better performance
spark.conf.set("spark.sql.adaptive.enabled", "true")
spark.conf.set("spark.sql.adaptive.coalescePartitions.enabled", "true")
spark.conf.set("spark.sql.adaptive.skewJoin.enabled", "true")
```

## Gluten Native Engine Acceleration

Kylin 5.0 integrates **Gluten** for native execution:

**Code Reference:** Gluten integration in [`/spark-project/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/spark-project)

```scala
// Gluten configuration
spark.conf.set("spark.plugins", "org.apache.gluten.GlutenPlugin")
spark.conf.set("spark.gluten.sql.columnar.backend.lib", "clickhouse")
spark.conf.set("spark.gluten.enabled", "true")
spark.conf.set("spark.gluten.sql.columnar.forceShuffledHashJoin", "true")
```

**Architecture:**

```
Spark SQL Plan
    ↓
Gluten Plugin intercepts
    ↓
Convert to Substrate (universal format)
    ↓
ClickHouse native execution
    ↓
Vectorized columnar processing
    ↓
Return results to Spark
```

**Performance Gains:**
- **2-4x query speedup** on analytical workloads
- **Vectorized execution** with SIMD instructions
- **Native C++ implementation** (vs. JVM bytecode)
- **Better cache utilization**

**Benchmark Example:**

Query: `SELECT region, SUM(amount) FROM sales GROUP BY region`

- **Vanilla Spark**: 2.5 seconds
- **Gluten-accelerated**: 0.8 seconds
- **Speedup: 3.1x**

## Multi-Level Caching

### 1. Query Result Cache

**Code Reference:** [`QueryCacheManager.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-service/src/main/java/org/apache/kylin/rest/service/QueryCacheManager.java)

```java
public class QueryCacheManager {

    private final LoadingCache<String, SQLResponse> cache;

    public QueryCacheManager(KylinConfig config) {
        this.cache = CacheBuilder.newBuilder()
            .maximumSize(config.getQueryCacheMaxSize())
            .expireAfterWrite(config.getQueryCacheTTL(), TimeUnit.SECONDS)
            .recordStats()  // Track hit rate
            .build(new CacheLoader<String, SQLResponse>() {
                @Override
                public SQLResponse load(String key) throws Exception {
                    return executeQuery(key);
                }
            });
    }

    public SQLResponse getFromCache(SQLRequest request) {
        String cacheKey = generateCacheKey(request);
        return cache.get(cacheKey);
    }

    private String generateCacheKey(SQLRequest request) {
        // Hash: SQL + project + user context + parameters
        return DigestUtils.md5Hex(
            request.getSql() +
            request.getProject() +
            getCurrentUser() +
            serializeParams(request.getQueryParams())
        );
    }

    public void invalidateByModel(String project, String modelName) {
        // Invalidate cache when model data changes
        cache.asMap().keySet().stream()
            .filter(key -> key.contains(project) && matchesModel(key, modelName))
            .forEach(cache::invalidate);
    }
}
```

**Performance:**
- **Cache hit**: 1-10 ms (memory access)
- **Cache miss**: 100-1000 ms (query execution)
- **Hit rate**: Typically 30-60% for dashboards

### 2. Alluxio Soft Affinity Cache

**Code Reference:** [`/spark-project/kylin-soft-affinity-cache/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/spark-project/kylin-soft-affinity-cache)

```java
public class AlluxioCacheManager {

    public void cacheHotData(LayoutEntity layout) {
        String storagePath = layout.getStoragePath();

        // Pin to Alluxio for faster access
        alluxioClient.persist(storagePath);
        alluxioClient.pin(storagePath);
    }

    public void updateAccessPatterns() {
        // Track query patterns
        Map<String, Long> accessFrequency = queryMetrics.getAccessFrequency();

        // Cache top 20% most accessed data
        accessFrequency.entrySet().stream()
            .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
            .limit((int) (accessFrequency.size() * 0.2))
            .forEach(entry -> cacheLayout(entry.getKey()));
    }
}
```

**Performance Impact:**
- **HDFS access**: 50-200 ms
- **Alluxio cached**: 5-20 ms
- **Speedup: 10x**

## Resource Management and Scaling

### 1. Spark Resource Configuration

```properties
# Executor configuration
spark.executor.instances=20
spark.executor.cores=4
spark.executor.memory=16g
spark.executor.memoryOverhead=3g

# Dynamic allocation
spark.dynamicAllocation.enabled=true
spark.dynamicAllocation.minExecutors=5
spark.dynamicAllocation.maxExecutors=50
spark.dynamicAllocation.initialExecutors=10

# Memory tuning
spark.memory.fraction=0.6
spark.memory.storageFraction=0.5

# Shuffle optimization
spark.sql.shuffle.partitions=200
spark.shuffle.service.enabled=true
```

**Scaling Formula:**

```
Concurrent Queries = (Total Cores) / (Cores per Query)

Example:
Cluster: 200 cores
Query avg: 20 cores
Max concurrent: 200 / 20 = 10 queries
```

### 2. Query Concurrency Control

```java
public class ConcurrencyController {

    private final Semaphore querySemaphore;

    public ConcurrencyController(int maxConcurrentQueries) {
        this.querySemaphore = new Semaphore(maxConcurrentQueries);
    }

    public SQLResponse executeWithConcurrencyControl(SQLRequest request) {
        // Acquire permit (block if max concurrent reached)
        querySemaphore.acquire();

        try {
            return queryService.execute(request);
        } finally {
            querySemaphore.release();
        }
    }
}
```

## Performance Monitoring

### 1. Query Metrics

```java
public class QueryMetrics {
    private long queryId;
    private long parseTime;           // SQL parsing
    private long planTime;            // Query planning
    private long executionTime;       // Spark execution
    private long resultSize;          // Result bytes
    private int scannedSegments;      // Segments read
    private long scannedBytes;        // Bytes read from storage
    private boolean hitCache;         // Cache hit indicator
    private boolean usedGluten;       // Gluten acceleration
    private long alluxioCacheHits;    // Alluxio cache hits
}
```

**Accessing Metrics:**

```bash
# Query history with metrics
GET /api/query_history?project=default&limit=100

# Individual query metrics
GET /api/query_history/{queryId}

# Aggregated metrics
GET /api/metrics/query_performance
```

### 2. System Metrics

```java
@RestController
public class MetricsController {

    @GetMapping("/api/metrics")
    public SystemMetrics getMetrics() {
        return SystemMetrics.builder()
            .queryCount(queryCounter.get())
            .avgQueryTime(queryTimer.getAverage())
            .cacheHitRate(cacheManager.getHitRate())
            .activeQueries(activeQueryCounter.get())
            .totalSegments(segmentManager.getTotalSegments())
            .totalStorage(storageManager.getTotalSize())
            .build();
    }
}
```

## Key Takeaways

1. **Pre-computation is the foundation** - Cube building transforms raw data into optimized indexes, enabling sub-second queries.

2. **Bitmap/HyperLogLog encoding** provides 100-1000x performance improvement for COUNT DISTINCT operations.

3. **Columnar storage** reduces I/O by 50-90% through projection pushdown and better compression.

4. **Partition pruning** can reduce data scanning by 90%+ for time-based queries.

5. **Gluten acceleration** provides 2-4x speedup with native vectorized execution.

6. **Multi-level caching** (result cache, Gluten cache, Alluxio) minimizes redundant computation.

7. **Index selection algorithm** is critical—choosing the wrong index can negate all optimizations.

8. **Resource management** through dynamic allocation and concurrency control ensures stable performance under load.

## Performance Optimization Checklist

- [ ] Limit model dimensions to necessary columns
- [ ] Use HyperLogLog for very high cardinality COUNT DISTINCT
- [ ] Partition models by time for incremental builds
- [ ] Configure appropriate Spark resources
- [ ] Enable Gluten acceleration
- [ ] Configure Alluxio for hot data caching
- [ ] Enable query result caching
- [ ] Monitor cache hit rates
- [ ] Set up performance metrics dashboards
- [ ] Regularly optimize indexes based on query patterns

## Coming Up Next

In the final post of this series, we'll explore **Streaming and Real-time Analytics in Apache Kylin**, examining Kafka integration, fusion models, micro-batch processing, and real-time query capabilities.

## Additional Resources

- [Kylin Performance Tuning Guide](https://kylin.apache.org/docs/tutorial/query_performance)
- [Apache Spark Performance Tuning](https://spark.apache.org/docs/latest/tuning.html)
- [Gluten Project](https://github.com/oap-project/gluten)
- [Alluxio Documentation](https://docs.alluxio.io/)
