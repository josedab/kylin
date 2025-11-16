# Understanding Apache Kylin 5.0: Architecture and Core Concepts

**Analysis based on commit:** [`6167a357`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147)

## Introduction

Apache Kylin is a distributed analytics engine designed to provide sub-second SQL query latency on multi-dimensional analysis of massive datasets. First created by eBay in 2014 and graduated as an Apache Top-Level Project in 2015, Kylin has evolved into a sophisticated OLAP (Online Analytical Processing) platform capable of handling trillions of records with remarkable efficiency.

In this first post of our technical blog series, we'll explore Kylin 5.0's architecture, understand its core concepts, examine key design decisions, and see how different components work together to deliver blazing-fast analytics at scale.

## What Problem Does Kylin Solve?

Traditional big data query engines face a fundamental challenge: **query latency grows linearly with data volume**. If analyzing 100 million records takes 1 minute, querying 10 billion records could take over an hour. For enterprises with years of accumulated data and complex multi-dimensional queries, this becomes untenable.

Kylin's solution is **pre-computation**: instead of scanning raw data at query time, it pre-aggregates data into optimized index structures (called CUBEs). When queries arrive, Kylin routes them to pre-computed results, achieving sub-second response times even on petabyte-scale datasets.

## High-Level Architecture

Apache Kylin 5.0 implements a **microservices-based layered architecture** with multiple specialized servers:

```
┌─────────────────────────────────────────────────────────────────┐
│                  KYLIN 5.0 DISTRIBUTED ARCHITECTURE              │
├─────────────────────────────────────────────────────────────────┤
│                                                                   │
│  ┌──────────────┐  ┌──────────────┐  ┌─────────────────────┐   │
│  │ Query Server │  │ Data Loading │  │  Metadata/Admin     │   │
│  │  (Sparder)   │  │   Server     │  │     Server          │   │
│  │              │  │              │  │                     │   │
│  │ • Query Exec │  │ • Job Submit │  │ • Model Management  │   │
│  │ • Caching    │  │ • Cube Build │  │ • Table Management  │   │
│  │ • Push-down  │  │ • Spark Jobs │  │ • Access Control    │   │
│  └──────────────┘  └──────────────┘  └─────────────────────┘   │
│                                                                   │
│  ┌──────────────┐  ┌──────────────────────────────────────┐    │
│  │  Ops Server  │  │  Recommendation Server               │    │
│  │ (Operations) │  │  (Smart/ML Engine)                   │    │
│  │              │  │                                       │    │
│  │ • Admin APIs │  │ • Model Proposals                    │    │
│  │ • Monitoring │  │ • Index Recommendations              │    │
│  │ • Maintenance│  │ • Query Analysis                     │    │
│  └──────────────┘  └──────────────────────────────────────┘    │
│                                                                   │
│  ┌────────────────────────────────────────────────────────┐     │
│  │         Shared Infrastructure Layer                    │     │
│  │  • Metadata Repository  • Event Bus                    │     │
│  │  • Service Discovery    • Distributed Locking          │     │
│  └────────────────────────────────────────────────────────┘     │
│                                                                   │
│  ┌────────────────────────────────────────────────────────┐     │
│  │         External Systems Integration                   │     │
│  │  • HDFS/S3/Cloud Storage  • Kafka (Streaming)          │     │
│  │  • Hive Metastore         • Spark Cluster              │     │
│  └────────────────────────────────────────────────────────┘     │
│                                                                   │
└─────────────────────────────────────────────────────────────────┘
```

### Server Responsibilities

1. **Query Server** - Handles SQL query execution using Sparder (Spark-based query engine), manages query caching, and implements push-down optimizations.

2. **Data Loading Server** - Manages cube building jobs, orchestrates Spark-based data processing, and handles segment lifecycle.

3. **Metadata/Admin Server** - Centralized model and table management, user access control, index planning, and metadata operations.

4. **Ops Server** - System administration, monitoring, maintenance tasks, and operational APIs.

5. **Recommendation Server** - AI/ML-powered model and index recommendations, query pattern analysis, and performance optimization suggestions.

## Core Concepts

### 1. Models

A **Model** in Kylin represents a star or snowflake schema built from related tables. It defines:

- **Fact Table**: The central table containing metrics
- **Dimension Tables**: Lookup tables joined to the fact table
- **Dimensions**: Attributes used for grouping (e.g., product category, date)
- **Measures**: Aggregatable metrics (e.g., sales amount, transaction count)
- **Join Relationships**: How tables connect to each other

**Model Types** (since Kylin 5.0):
- `BATCH` - Traditional batch-processed models
- `STREAMING` - Real-time streaming models (Kafka integration)
- `HYBRID` - Combines batch and streaming for unified analytics

**Code Reference:** [`NDataModel.java:96`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-metadata/src/main/java/org/apache/kylin/metadata/model/NDataModel.java#L96)

```java
public enum ModelType {
    BATCH(0), STREAMING(1), HYBRID(2);
    // ...
}
```

### 2. Indexes (CUBEs)

Indexes are pre-computed aggregations that accelerate queries. Kylin 5.0 supports two index types:

**Aggregate Index**: Pre-aggregated combinations of dimensions and measures
- Answers aggregate queries like "total sales by region and product category"
- Uses dimension encoding and bitmap/HyperLogLog for COUNT DISTINCT
- Stored in columnar format (Parquet/Delta/Iceberg)

**Table Index**: Multi-level index on detailed data
- Handles detail queries like "last 100 transactions for user X"
- Maintains row-level granularity with efficient filtering

**Storage Formats**:
- **V1 Storage** (Legacy): Dictionary-encoded format
- **DELTA Storage** (Current): Delta Lake with ACID transactions and time travel
- **ICEBERG Storage** (Modern): Apache Iceberg for schema evolution and partitioning

**Code Reference:** [`NDataModel.java:103`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-metadata/src/main/java/org/apache/kylin/metadata/model/NDataModel.java#L103)

```java
public enum DataStorageType {
    V1(1), DELTA(3), ICEBERG(3);
    // DELTA and ICEBERG both use storage version 3
}
```

### 3. Segments

**Segments** are time-partitioned subsets of model data. For example, a model might have:
- Segment 1: 2024-01-01 to 2024-01-31
- Segment 2: 2024-02-01 to 2024-02-28
- Segment 3: 2024-03-01 to 2024-03-31

Benefits:
- **Incremental building**: Only new data needs processing
- **Parallel processing**: Multiple segments build concurrently
- **Efficient updates**: Refresh specific time periods without full rebuilds
- **Merge optimization**: Small segments consolidate into larger ones

### 4. Measures and Aggregations

Kylin provides a rich set of measure types:

| Measure Type | Use Case | Implementation |
|--------------|----------|----------------|
| **Basic** | SUM, COUNT, MAX, MIN, AVG | Native Spark aggregations |
| **Bitmap** | COUNT DISTINCT (exact) | RoaringBitmap |
| **HyperLogLog** | COUNT DISTINCT (approximate) | HLL cardinality estimation |
| **TopN** | Top K aggregations | Streaming TopN algorithm |
| **Percentile** | Quantile calculations | T-Digest sketches |
| **CollectSet** | Array/set aggregations | Spark array functions |

**Code Reference:** Measure types in [`/core-metadata/src/main/java/org/apache/kylin/measure/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-metadata/src/main/java/org/apache/kylin/measure/)

### 5. Realizations

A **Realization** is Kylin's abstraction for any queryable data structure. Models, CUBEs, and materialized views all implement the `IRealization` interface:

**Code Reference:** [`IRealization.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-metadata/src/main/java/org/apache/kylin/metadata/realization/IRealization.java)

```java
public interface IRealization extends IStorageAware {
    String getType();
    NDataModel getModel();
    Set<TblColRef> getAllColumns();
    List<MeasureDesc> getMeasures();
    boolean isOnline();
    boolean isStreaming();
}
```

## Layered Architecture Pattern

Kylin follows a classic **4-layer architecture**:

```
┌──────────────────────────────────────────────────────────────┐
│ PRESENTATION LAYER (REST Controllers)                         │
│  • NQueryControllerV2, NModelControllerV2                     │
│  • SegmentControllerV2, JobResourceController                 │
├──────────────────────────────────────────────────────────────┤
│ SERVICE LAYER (Business Logic)                                │
│  • QueryService, ModelQueryService, JobService                │
│  • StreamingJobManager, GlutenCacheService                    │
├──────────────────────────────────────────────────────────────┤
│ DOMAIN LAYER (Core Logic)                                     │
│  • NDataModel, NDataModelManager (Metadata)                   │
│  • AbstractJobHandler implementations (Job processing)        │
│  • Measure types, Query optimization rules                    │
├──────────────────────────────────────────────────────────────┤
│ PERSISTENCE LAYER (Data Access)                               │
│  • IStorage abstraction, StorageFactory                       │
│  • MyBatis mappers, Metadata repository                       │
│  • Cache layer (QueryCacheManager)                            │
└──────────────────────────────────────────────────────────────┘
```

## Multi-Module Maven Structure

Kylin's codebase is organized into **43+ Maven modules** grouped by concern:

### Core Infrastructure
- `core-common`: Foundational utilities, configuration, events
- `core-metadata`: Metadata models, dimensions, measures
- `core-storage`: Storage abstraction layer
- `core-job`: Job execution framework
- `core-metrics`: Metrics and monitoring

### Query Processing
- `query`: Core query execution utilities, rules, UDFs
- `query-service`: Query service implementation, caching
- `query-server`: REST controllers for query APIs
- `query-booter`: Query server bootstrap

### Data Loading
- `data-loading-service`: Data loading orchestration
- `data-loading-server`: REST controllers for loading APIs
- `data-loading-booter`: Data loading server bootstrap

### Spark Integration
- `spark-project/sparder`: Spark-based query engine
- `spark-project/engine-spark`: Spark cubing engine
- `spark-project/kylin-internal-catalog`: Spark catalog integration
- `spark-project/kylin-soft-affinity-cache`: Alluxio-based caching

### Streaming
- `streaming`: Kafka streaming integration
- `streaming-service`: Streaming job management
- `streaming-sdk`: Streaming data source handlers

### Recommendation
- `rec-service`: Model and index recommendation engine
- `rec-server`: REST controllers for recommendations
- `rec-booter`: Recommendation server bootstrap

**Code Organization:** All modules reside in [`/src/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src)

## Key Design Decisions

### 1. Microservices Architecture

**Why separate servers?**
- **Independent scaling**: Query-heavy workloads scale separately from build jobs
- **Resource isolation**: Build jobs won't impact query performance
- **Specialized optimization**: Each server can be tuned for its workload
- **Deployment flexibility**: Deploy only needed components

### 2. Storage Format Evolution

**From V1 to DELTA/ICEBERG:**
- **V1** (Legacy): Custom dictionary encoding, limited to HDFS
- **DELTA** (Current): Delta Lake provides ACID transactions, time travel, cloud storage support
- **ICEBERG** (Modern): Schema evolution, partition management, multi-cloud compatibility

This evolution allows gradual migration while supporting legacy deployments.

### 3. Hybrid Query Strategy

Kylin doesn't force all queries through pre-computed indexes:

1. **Index Query**: Use pre-built CUBE (fastest, most common)
2. **Push-down Query**: Delegate to source systems (Hive, JDBC)
3. **Runtime Query**: Compute on-demand for ad-hoc analysis
4. **Hybrid**: Combine index and runtime computation

**Code Reference:** [`StorageFactory.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-storage/src/main/java/org/apache/kylin/storage/StorageFactory.java)

### 4. Event-Driven Design

Kylin uses Spring's event system for loose coupling:

- `ModelAddEvent`: Triggers recommendations, cache invalidation
- `ModelDropEvent`: Cleanup, resource release
- `SourceUsageUpdateReqEvent`: Usage tracking
- `SnapshotBuildFinishedEvent`: Downstream processing

**Code Reference:** Event classes in [`/core-common/src/main/java/org/apache/kylin/common/event/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-common/src/main/java/org/apache/kylin/common/event)

### 5. Extension Points

Kylin provides multiple extension mechanisms:

**KylinExtension Interface:**
```java
public interface KylinExtension {
    default String getExtensionVersion() { return "5.0.0"; }
    default String getExtensionVendor() { return "ASF"; }
}
```

Extensions include:
- `TableColumnAuthExtension`: Custom authorization logic
- `SchemaMapExtension`: Schema mapping customization
- `QuerySmartSupporter`: Query optimization hooks

**Code Reference:** [`KylinExtension.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-common/src/main/java/org/apache/kylin/common/extension/KylinExtension.java)

## Technology Stack

| Layer | Technology | Version |
|-------|-----------|---------|
| **Framework** | Spring Boot | 2.x |
| **Security** | Spring Security | 5.x |
| **SQL Engine** | Apache Calcite | 1.30.0-kylin |
| **Compute Engine** | Apache Spark | 3.3.0-kylin |
| **Storage** | Delta Lake / Iceberg | 2.3.0 / 1.4.1 |
| **Streaming** | Apache Kafka | 2.8.2 |
| **Acceleration** | Gluten-ClickHouse | 1.3.0-kylin |
| **Caching** | Alluxio | 2.7.4 |
| **Coordination** | Zookeeper | Latest |
| **Metadata ORM** | MyBatis | 3.x |

## Data Flow Example: Query Execution

Let's trace a sample query through the system:

```sql
SELECT region, product_category, SUM(sales_amount) as total_sales
FROM sales_fact
JOIN dimension_region ON sales_fact.region_id = dimension_region.id
WHERE order_date >= '2024-01-01'
GROUP BY region, product_category
ORDER BY total_sales DESC
LIMIT 10;
```

**Flow:**

1. **REST API**: `NQueryControllerV2.query()` receives SQL
2. **SQL Parsing**: Calcite parses SQL into abstract syntax tree
3. **Query Context**: Sets up query context with project, user, permissions
4. **Model Selection**: Finds matching model covering required tables/columns
5. **Index Selection**: Chooses optimal index based on dimensions/measures
6. **Cache Check**: `QueryCacheManager` looks for cached results
7. **Query Planning**: `CalciteToSparkPlaner` converts to Spark logical plan
8. **Execution**: Spark SQL executes against pre-computed index files
9. **Result Masking**: Apply data masking/authorization filters
10. **Response**: Return results with metadata and execution stats

**Code Reference:** [`QueryService.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-service/src/main/java/org/apache/kylin/rest/service/QueryService.java)

## What's New in Kylin 5.0

### Internal Tables

Store data directly in Kylin without external data sources:
- Flexible query without pre-computation
- Lakehouse-style architecture
- Native support for data ingestion

### Model & Index Recommendations

AI-powered optimization:
- Auto-generate models from SQL queries
- Recommend indexes based on query patterns
- Optimize existing models for better performance

### Native Compute Engine (Gluten)

Integrated Gluten-ClickHouse backend:
- 2-4x performance improvement over vanilla Spark
- Vectorized columnar execution
- Transparent to users (no code changes)

### Streaming Data Support

Kafka integration for real-time analytics:
- Fusion models combining batch and streaming
- Micro-batch processing
- Automatic segment merging

## Key Takeaways

1. **Kylin is a distributed OLAP engine** that achieves sub-second query latency through pre-computation and intelligent indexing.

2. **Microservices architecture** enables independent scaling, resource isolation, and specialized optimization for different workloads.

3. **Multi-modal data access** supports pre-computed indexes, push-down queries, and runtime computation for flexibility.

4. **Modern storage formats** (Delta Lake, Iceberg) provide ACID transactions, schema evolution, and cloud-native capabilities.

5. **Extension points** throughout the architecture allow customization of authorization, storage, query optimization, and more.

6. **Kylin 5.0 introduces** streaming support, AI-powered recommendations, native compute acceleration, and internal table management.

## Coming Up Next

In the next post, we'll take a **deep dive into Kylin's query execution engine**, exploring how SQL queries are parsed, planned, optimized, and executed against pre-computed indexes. We'll trace code paths, examine optimization rules, and understand how Kylin achieves such impressive query performance.

## Additional Resources

- [Apache Kylin Official Documentation](https://kylin.apache.org/docs/)
- [Kylin 5.0 Release Notes](https://kylin.apache.org/docs/release_notes/)
- [GitHub Repository](https://github.com/apache/kylin)
- [Kylin Architecture Overview](https://kylin.apache.org/docs/overview)
