# Deep Dive: Apache Kylin Query Execution Engine

**Analysis based on commit:** [`6167a357`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147)

## Introduction

In our previous post, we explored Apache Kylin's architecture and core concepts. Now we'll dive deep into one of Kylin's most critical components: the **query execution engine**. Understanding how Kylin processes SQL queries, selects optimal execution paths, and achieves sub-second response times on massive datasets is key to mastering this powerful OLAP platform.

This post will walk through the entire query lifecycle—from SQL submission to result delivery—with real code examples, architectural patterns, and performance considerations.

## Query Execution: The Big Picture

When a SQL query enters Kylin, it goes through several stages:

```
SQL Query Submission
    ↓
[1] REST API Reception
    ↓
[2] SQL Parsing (Apache Calcite)
    ↓
[3] Query Context Setup
    ↓
[4] Model & Index Selection
    ↓
[5] Query Plan Optimization
    ↓
[6] Execution Path Selection
    │
    ├─→ [6a] Pre-computed Index Query (Fastest)
    ├─→ [6b] Push-down Query (Source delegation)
    └─→ [6c] Runtime Query (On-demand computation)
    ↓
[7] Spark SQL Execution
    ↓
[8] Result Masking & Authorization
    ↓
[9] Caching & Response
```

Let's examine each stage in detail.

## Stage 1: REST API Reception

Queries enter through the `NQueryControllerV2` REST controller:

**Code Reference:** [`NQueryControllerV2.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-server/src/main/java/org/apache/kylin/rest/controller/NQueryControllerV2.java)

```java
@RestController
@RequestMapping("/api")
public class NQueryControllerV2 extends NBasicController {

    @PostMapping("/query")
    public SQLResponse query(@RequestBody SQLRequest sqlRequest) {
        // Set query context
        QueryContext.current().setProject(sqlRequest.getProject());

        // Execute query through QueryService
        return queryService.queryWithCache(sqlRequest);
    }
}
```

The controller:
1. Receives `SQLRequest` containing SQL, project, query parameters
2. Sets up thread-local `QueryContext` for request isolation
3. Delegates to `QueryService` for actual execution
4. Returns `SQLResponse` with results and metadata

### SQLRequest Structure

```java
public class SQLRequest {
    private String sql;              // SQL query text
    private String project;          // Target project
    private Integer offset;          // Pagination offset
    private Integer limit;           // Result limit
    private boolean acceptPartial;   // Allow partial results
    private String backdoorToggles;  // Debug flags
    private Map<String, String> queryParams; // Additional parameters
}
```

## Stage 2: SQL Parsing with Apache Calcite

Kylin leverages **Apache Calcite** for SQL parsing and optimization. Calcite converts SQL text into a **relational algebra tree** (RelNode).

**Code Reference:** Calcite integration in [`/query/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/query/src/main/java/org/apache/kylin/query)

```java
// Simplified parsing flow
public class KylinSqlParser {

    public RelNode parse(String sql) {
        // 1. Lex and parse SQL into AST
        SqlNode sqlNode = SqlParser.create(sql, parserConfig).parseQuery();

        // 2. Validate against schema
        SqlNode validatedNode = validator.validate(sqlNode);

        // 3. Convert to relational algebra
        RelRoot relRoot = sqlToRelConverter.convertQuery(validatedNode);

        return relRoot.rel;
    }
}
```

**Parsing Example:**

Input SQL:
```sql
SELECT product_category, SUM(sales_amount)
FROM sales_fact
WHERE order_date >= '2024-01-01'
GROUP BY product_category;
```

Resulting RelNode tree:
```
LogicalSort (ORDER BY implicit)
  └─ LogicalAggregate (GROUP BY product_category)
      └─ LogicalProject (SELECT product_category, sales_amount)
          └─ LogicalFilter (WHERE order_date >= '2024-01-01')
              └─ LogicalTableScan (FROM sales_fact)
```

## Stage 3: Query Context Setup

`QueryContext` is a thread-local container holding query execution state:

**Code Reference:** [`QueryContext.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-common/src/main/java/org/apache/kylin/query/util/QueryContext.java)

```java
public class QueryContext {
    // Thread-local storage
    private static final ThreadLocal<QueryContext> THREAD_LOCAL = new ThreadLocal<>();

    private String queryId;
    private String project;
    private String userSQL;
    private SQLResponse response;
    private long startTime;
    private Map<String, String> metrics;
    private Set<String> scannedSegments;

    public static QueryContext current() {
        return THREAD_LOCAL.get();
    }

    public static void reset() {
        THREAD_LOCAL.remove();
    }
}
```

Why thread-local context?
- **Isolation**: Each query has independent state
- **Traceability**: Track query lifecycle across components
- **Metrics**: Collect execution statistics
- **Security**: Maintain user context for authorization

## Stage 4: Model & Index Selection

This is where Kylin's intelligence shines. The system must:
1. Find models matching the query's tables and columns
2. Select optimal indexes covering required dimensions/measures
3. Determine if pre-computed data can answer the query

### Model Selection Process

**Code Reference:** Model selection logic in [`ModelQueryService.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-service/src/main/java/org/apache/kylin/rest/service/ModelQueryService.java)

```java
public class ModelQueryService {

    public List<NDataModel> getMatchingModels(RelNode relNode, String project) {
        // Extract tables and columns from query
        Set<String> queryTables = extractTables(relNode);
        Set<TblColRef> queryColumns = extractColumns(relNode);

        // Get all models in project
        List<NDataModel> allModels = modelManager.listAllModels(project);

        // Filter models that can answer the query
        return allModels.stream()
            .filter(model -> model.isOnline())
            .filter(model -> model.containsAllTables(queryTables))
            .filter(model -> model.containsAllColumns(queryColumns))
            .collect(Collectors.toList());
    }
}
```

### Index Selection Algorithm

Once a model is selected, Kylin must choose the best index:

```java
public class IndexSelector {

    public LayoutEntity selectBestIndex(NDataModel model,
                                        Set<TblColRef> dimensions,
                                        Set<FunctionDesc> measures) {
        // Get all indexes for the model
        List<LayoutEntity> layouts = model.getIndexPlan().getAllLayouts();

        // Score each layout
        return layouts.stream()
            .filter(layout -> layout.covers(dimensions, measures))
            .max(Comparator.comparing(layout -> scoreLayout(layout, dimensions, measures)))
            .orElse(null);
    }

    private double scoreLayout(LayoutEntity layout,
                               Set<TblColRef> dims,
                               Set<FunctionDesc> measures) {
        // Scoring factors:
        // - Exact match bonus (all dims/measures covered)
        // - Column order bonus (matches query GROUP BY order)
        // - Size penalty (prefer smaller indexes for cache efficiency)
        // - Freshness bonus (prefer recently built segments)

        double score = 0.0;

        if (layout.exactMatch(dims, measures)) {
            score += 1000.0;
        }

        score += columnOrderScore(layout, dims);
        score -= layout.getStorageSize() / 1_000_000_000.0; // Size in GB
        score += layout.getLastBuildTime() / 1_000_000.0;   // Recency

        return score;
    }
}
```

**Index Selection Example:**

Query needs: `[region, product_category]` dimensions, `SUM(sales_amount)` measure

Available indexes:
1. **Index A**: `[region, product_category, date]` + `SUM(sales_amount)` → **SELECTED** (exact match on needed dims)
2. **Index B**: `[region]` + `SUM(sales_amount)` → Not selected (missing product_category)
3. **Index C**: `[region, product_category, customer, date]` + all measures → Not selected (too broad, larger size)

## Stage 5: Query Plan Optimization

Kylin applies Calcite optimization rules to transform the relational algebra tree:

### Built-in Optimization Rules

**Code Reference:** Query rules in [`/query/src/main/java/org/apache/kylin/query/rules/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/query/src/main/java/org/apache/kylin/query/rules)

Key optimization rules include:

1. **KylinAggregateRule**: Matches aggregate queries to pre-computed indexes
2. **KylinFilterRule**: Pushes filters down to storage layer
3. **KylinProjectRule**: Eliminates unnecessary column projections
4. **KylinJoinRule**: Optimizes join strategies based on metadata
5. **KylinSortRule**: Optimizes sorting using index column order

```java
public class KylinAggregateRule extends RelOptRule {

    @Override
    public void onMatch(RelOptRuleCall call) {
        LogicalAggregate aggregate = call.rel(0);

        // Check if pre-computed index exists
        LayoutEntity index = findMatchingIndex(aggregate);

        if (index != null) {
            // Replace with index scan
            RelNode indexScan = createIndexScan(index, aggregate);
            call.transformTo(indexScan);
        }
    }
}
```

### Example: Query Rewrite

Original query:
```sql
SELECT region, COUNT(DISTINCT customer_id)
FROM sales_fact
GROUP BY region;
```

Naive execution plan:
```
Aggregate (COUNT DISTINCT customer_id)
  └─ Scan sales_fact (100M rows)
```

Optimized plan with index:
```
IndexScan (pre_computed_bitmap_index)
  └─ Read bitmap for each region (1000 rows)
  └─ Deserialize RoaringBitmap
  └─ Call bitmap.getCardinality()
```

**Performance:** 100M row scan → 1000 row index scan = ~100,000x reduction!

## Stage 6: Execution Path Selection

Kylin supports three execution paths:

### Path 6a: Pre-computed Index Query (Default)

**When used:**
- Query matches existing index
- All dimensions/measures are covered
- Data is up-to-date

**Code Reference:** Sparder execution in [`/spark-project/sparder/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/spark-project/sparder/src/main/scala/org/apache/kylin/query/runtime)

```scala
// Sparder execution (Scala)
object SparkEngine {

  def executeIndexQuery(layout: LayoutEntity, filters: Seq[Expression]): DataFrame = {
    // 1. Get storage path for index
    val storagePath = layout.getStoragePath()

    // 2. Read pre-computed parquet/delta files
    val df = spark.read
      .format(layout.getStorageFormat()) // "delta", "parquet", or "iceberg"
      .load(storagePath)

    // 3. Apply runtime filters
    val filtered = filters.foldLeft(df)((acc, filter) => acc.filter(filter))

    // 4. Apply additional aggregations if needed
    val result = applyRuntimeAggregations(filtered, query)

    result
  }
}
```

### Path 6b: Push-down Query

**When used:**
- No matching index exists
- Query requires latest data (no index built yet)
- Ad-hoc analysis on small data subset

**Code Reference:** [`PushDownRunnerSparkImpl.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-service/src/main/java/org/apache/kylin/rest/service/PushDownRunnerSparkImpl.java)

```java
public class PushDownRunnerSparkImpl implements PushDownRunner {

    @Override
    public SQLResponse executeQuery(String sql, String project) {
        // 1. Get data source configuration
        DataSourceConfig config = getDataSourceConfig(project);

        // 2. Create Spark connection to source
        DataFrame sourceDF = spark.read()
            .format(config.getSourceType()) // "hive", "jdbc", etc.
            .options(config.getConnectionOptions())
            .load();

        // 3. Register as temp view
        sourceDF.createOrReplaceTempView("source_table");

        // 4. Execute query against source
        DataFrame result = spark.sql(sql);

        return convertToSQLResponse(result);
    }
}
```

### Path 6c: Runtime Query (Internal Tables)

**When used:**
- Internal tables (Kylin 5.0 feature)
- Lakehouse-style queries without pre-computation

Similar to push-down but queries Kylin-managed storage directly.

## Stage 7: Spark SQL Execution

Regardless of path, most queries execute through Spark SQL:

### Calcite to Spark Plan Conversion

**Code Reference:** [`CalciteToSparkPlaner.scala`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/spark-project/sparder/src/main/scala/org/apache/kylin/query/runtime/CalciteToSparkPlaner.scala)

```scala
class CalciteToSparkPlaner {

  def convertToSparkPlan(relNode: RelNode): LogicalPlan = relNode match {

    case scan: TableScan =>
      // Convert to Spark relation
      LogicalRelation(getSparkRelation(scan.getTable))

    case filter: Filter =>
      // Convert filter conditions to Spark expressions
      val child = convertToSparkPlan(filter.getInput)
      val condition = convertRexToExpression(filter.getCondition)
      Filter(condition, child)

    case agg: Aggregate =>
      // Convert aggregations
      val child = convertToSparkPlan(agg.getInput)
      val grouping = convertGrouping(agg.getGroupSet)
      val aggExprs = convertAggregates(agg.getAggCallList)
      Aggregate(grouping, aggExprs, child)

    case join: Join =>
      // Convert joins
      val left = convertToSparkPlan(join.getLeft)
      val right = convertToSparkPlan(join.getRight)
      val condition = convertRexToExpression(join.getCondition)
      Join(left, right, joinType(join), Some(condition))

    case _ =>
      // Handle other node types
      convertGeneric(relNode)
  }
}
```

### Gluten Acceleration (Optional)

Kylin 5.0 integrates **Gluten** for native execution:

```java
// Gluten configuration
spark.conf.set("spark.plugins", "org.apache.gluten.GlutenPlugin")
spark.conf.set("spark.gluten.sql.columnar.backend.lib", "clickhouse")
spark.conf.set("spark.gluten.enabled", "true")
```

Gluten translates Spark plans to ClickHouse native format for 2-4x speedup.

## Stage 8: Result Masking & Authorization

Before returning results, Kylin applies security policies:

**Code Reference:** [`QuerySensitiveDataMask.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-service/src/main/java/org/apache/kylin/rest/service/QuerySensitiveDataMask.java)

```java
public class QueryResultMasks {

    public SQLResponse applyMasks(SQLResponse response, String user) {
        // 1. Column-level authorization
        List<String> authorizedColumns = getAuthorizedColumns(user);
        response.filterColumns(authorizedColumns);

        // 2. Row-level security
        Predicate<Row> rowFilter = getRowFilter(user);
        response.filterRows(rowFilter);

        // 3. Data masking (e.g., credit card numbers)
        Map<String, MaskingRule> maskingRules = getMaskingRules();
        response.applyMasking(maskingRules);

        return response;
    }
}
```

### Column-Level Authorization

```java
public interface TableColumnAuthExtension extends KylinExtension {

    boolean isColumnsAuthorized(KylinConfig config,
                                String project,
                                String user,
                                Set<String> groups,
                                Set<String> columns);
}
```

Custom extensions can implement fine-grained authorization logic.

## Stage 9: Caching & Response

Kylin employs **multi-level caching**:

### Level 1: Query Result Cache

**Code Reference:** [`QueryCacheManager.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-service/src/main/java/org/apache/kylin/rest/service/QueryCacheManager.java)

```java
public class QueryCacheManager {

    private Cache<String, SQLResponse> cache;

    public SQLResponse getFromCache(SQLRequest request) {
        String cacheKey = generateCacheKey(request);
        return cache.getIfPresent(cacheKey);
    }

    public void putToCache(SQLRequest request, SQLResponse response) {
        String cacheKey = generateCacheKey(request);
        cache.put(cacheKey, response);
    }

    private String generateCacheKey(SQLRequest request) {
        // Hash SQL + project + user context
        return DigestUtils.md5Hex(
            request.getSql() +
            request.getProject() +
            getCurrentUser()
        );
    }

    public void invalidate(String project, String modelName) {
        // Invalidate cache when model data changes
        cache.asMap().keySet().stream()
            .filter(key -> key.contains(project) && key.contains(modelName))
            .forEach(cache::invalidate);
    }
}
```

### Level 2: Gluten Cache

Native plan caching for repeated query patterns.

### Level 3: Soft Affinity Cache (Alluxio)

**Code Reference:** [`/spark-project/kylin-soft-affinity-cache/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/spark-project/kylin-soft-affinity-cache)

Caches hot data files closer to compute nodes:

```java
public class AlluxioCacheManager {

    public void cacheLayoutData(LayoutEntity layout) {
        String storagePath = layout.getStoragePath();

        // Pin frequently accessed data to Alluxio
        alluxioClient.persist(storagePath);
        alluxioClient.pin(storagePath);
    }
}
```

Benefits:
- Reduced HDFS/S3 network traffic
- Lower query latency for hot data
- Automatic eviction of cold data

## Performance Optimizations

### 1. Bitmap Encoding for COUNT DISTINCT

Traditional COUNT DISTINCT scans all rows. Kylin uses **RoaringBitmap**:

**Code Reference:** [`BitmapMeasureType.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-metadata/src/main/java/org/apache/kylin/measure/bitmap/BitmapMeasureType.java)

```java
public class BitmapMeasureType extends MeasureType<BitmapCounter> {

    @Override
    public void aggregate(BitmapCounter sum, Object value) {
        if (value instanceof BitmapCounter) {
            // Bitmap union (fast bitwise OR)
            sum.orWith((BitmapCounter) value);
        } else {
            // Add individual value
            sum.add(convertToLong(value));
        }
    }

    @Override
    public BitmapCounter deserialize(ByteBuffer buffer) {
        // Efficient deserialization from storage
        RoaringBitmap bitmap = new RoaringBitmap();
        bitmap.deserialize(buffer);
        return new BitmapCounter(bitmap);
    }
}
```

**Example Performance:**

Query: `SELECT COUNT(DISTINCT customer_id) FROM sales_fact` (100M rows)

- **Naive approach**: Scan 100M rows, hash distinct values → **60 seconds**
- **Bitmap approach**: Read pre-computed bitmap (10 MB), call `getCardinality()` → **0.1 seconds**

### 2. Dictionary Encoding

Dimension values are encoded as integers:

```
"Electronics" → 1
"Clothing"    → 2
"Food"        → 3
```

Benefits:
- Smaller storage (4 bytes vs. variable length strings)
- Faster comparisons (integer vs. string comparison)
- Better compression ratios

### 3. Columnar Storage

Kylin stores data in **columnar format** (Parquet/Delta):

```
Row format:        Column format:
[1, "A", 100]     ID:     [1, 2, 3, ...]
[2, "B", 200]     Name:   ["A", "B", "C", ...]
[3, "C", 300]     Amount: [100, 200, 300, ...]
```

Benefits:
- **Read only needed columns** (projection pushdown)
- **Better compression** (similar values together)
- **Vectorized processing** (SIMD operations)

### 4. Partition Pruning

Segments are time-partitioned:

Query: `WHERE order_date = '2024-03-15'`

Kylin only scans March 2024 segment, skipping other months.

## Real-World Example: E-commerce Analytics

Let's trace a real query through the system:

```sql
SELECT
    p.category,
    DATE_TRUNC('month', s.order_date) as month,
    COUNT(DISTINCT s.customer_id) as unique_customers,
    SUM(s.amount) as total_revenue,
    AVG(s.amount) as avg_order_value
FROM sales_fact s
JOIN product_dim p ON s.product_id = p.id
WHERE s.order_date >= '2024-01-01'
  AND p.category IN ('Electronics', 'Clothing')
GROUP BY p.category, DATE_TRUNC('month', s.order_date)
ORDER BY total_revenue DESC;
```

### Execution Breakdown

1. **Parsing**: Calcite generates join → filter → aggregate → sort plan
2. **Model Selection**: Finds "sales_analysis" model with fact table `sales_fact` joined to `product_dim`
3. **Index Selection**: Chooses aggregate index with:
   - Dimensions: `[product.category, order_date_month]`
   - Measures: `[COUNT_DISTINCT(customer_id) as bitmap, SUM(amount), COUNT(amount)]`
4. **Optimization**: Applies filter pushdown, column pruning
5. **Execution**:
   - Scans pre-computed index files (2024-01 to 2024-12 segments)
   - Applies category filter (`Electronics`, `Clothing`)
   - Deserializes bitmaps for `COUNT DISTINCT`
   - Aggregates `SUM` and computes `AVG` = `SUM / COUNT`
6. **Result**: Returns aggregated data in ~200ms

**Data Scanned:**
- Without index: ~500M sales records (~50 GB)
- With index: ~24 pre-aggregated rows (~1 MB)

**Speedup: 50,000x**

## Monitoring Query Performance

Kylin provides query metrics:

```java
public class QueryMetrics {
    private long parseTime;           // SQL parsing time
    private long planTime;            // Query planning time
    private long executionTime;       // Spark execution time
    private long resultSize;          // Result set size
    private int scannedSegments;      // Number of segments scanned
    private long scannedBytes;        // Bytes read from storage
    private boolean hitCache;         // Cache hit indicator
}
```

Access via:
- Query history API: `GET /api/query_history/{id}`
- Logs: `kylin.log` with query tracing
- Metrics endpoint: `GET /api/metrics`

## Key Takeaways

1. **Apache Calcite provides** SQL parsing, validation, and optimization foundation.

2. **Model and index selection** is critical for performance—Kylin intelligently matches queries to optimal pre-computed indexes.

3. **Three execution paths** (index query, push-down, runtime) provide flexibility for different query patterns.

4. **Multi-level caching** (result cache, Gluten cache, Alluxio) minimizes redundant computation.

5. **Bitmap encoding and columnar storage** enable massive performance gains for analytical queries.

6. **Security is integrated** throughout the query pipeline with column/row-level authorization.

7. **Gluten acceleration** provides 2-4x speedup with native ClickHouse execution engine.

## Coming Up Next

In the next post, we'll explore **Patterns and Practices in Apache Kylin**, examining design patterns, code organization strategies, testing approaches, and error handling patterns used throughout the codebase.

## Additional Resources

- [Apache Calcite Documentation](https://calcite.apache.org/docs/)
- [Kylin Query Performance Tuning](https://kylin.apache.org/docs/tutorial/query_performance)
- [Gluten: Vectorized Engine](https://github.com/oap-project/gluten)
- [RoaringBitmap](https://roaringbitmap.org/)
