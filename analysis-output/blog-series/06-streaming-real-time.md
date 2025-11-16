# Streaming and Real-time Analytics in Apache Kylin

**Analysis based on commit:** [`6167a357`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147)

## Introduction

Apache Kylin 5.0 introduced a groundbreaking capability: **real-time analytics on streaming data**. While previous versions focused exclusively on batch processing, Kylin 5.0 brings **fusion models** that combine batch and streaming data, enabling unified analytics across historical and real-time datasets.

This final post in our series explores Kylin's streaming architecture, Kafka integration, micro-batch processing, fusion models, and real-time query capabilities.

## The Streaming Challenge

Traditional OLAP systems face a fundamental tension:

- **Batch processing**: High throughput, high latency (minutes to hours)
- **Stream processing**: Low latency (seconds), complex to build and maintain
- **Unified analytics**: Need to query both historical and real-time data together

Kylin 5.0 solves this with **fusion models** that seamlessly combine:
- Historical data (batch-processed, fully optimized)
- Recent data (streaming micro-batches, near real-time)
- Unified query interface (single SQL query across both)

## Streaming Architecture Overview

```
┌──────────────────────────────────────────────────────────────────┐
│              KYLIN STREAMING ARCHITECTURE                         │
├──────────────────────────────────────────────────────────────────┤
│                                                                    │
│  [Data Sources]                                                   │
│      Apache Kafka Topics                                          │
│          ↓                                                         │
│  [Streaming Ingestion Layer]                                      │
│      ├─ KafkaSourceHandler (consume messages)                    │
│      ├─ Message parsing (JSON/Avro/CSV)                          │
│      └─ Schema validation                                         │
│          ↓                                                         │
│  [Micro-batch Processing]                                         │
│      ├─ StreamingScheduler (trigger builds)                      │
│      ├─ Spark Structured Streaming                               │
│      ├─ Window aggregation (5-15 min windows)                    │
│      └─ Write to streaming segments                              │
│          ↓                                                         │
│  [Streaming Segments]                                             │
│      ├─ Small, frequent segments (micro-batches)                 │
│      ├─ Stored in Delta/Iceberg format                           │
│      └─ Metadata tracking (offsets, watermarks)                  │
│          ↓                                                         │
│  [Segment Merging]                                                │
│      ├─ Merge policies (Normal, Catchup, Peak)                   │
│      ├─ Consolidate small segments → larger segments             │
│      └─ Optimize for query performance                           │
│          ↓                                                         │
│  [Unified Query Layer]                                            │
│      ├─ Query both batch and streaming segments                  │
│      ├─ Union results                                             │
│      └─ Return unified response                                   │
│                                                                    │
└──────────────────────────────────────────────────────────────────┘
```

## Kafka Integration

### 1. Streaming Table Definition

**Code Reference:** [`/streaming/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/streaming) and [`/streaming-service/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/streaming-service)

```java
public class StreamingTableService {

    public void createStreamingTable(StreamingTableRequest request) {
        // Define streaming table
        TableDesc table = TableDesc.builder()
            .name(request.getTableName())
            .database(request.getDatabase())
            .sourceType(ISourceAware.ID_STREAMING)
            .build();

        // Configure Kafka source
        KafkaConfig kafkaConfig = KafkaConfig.builder()
            .bootstrapServers(request.getBootstrapServers())
            .topic(request.getTopic())
            .groupId("kylin-consumer-" + request.getTableName())
            .autoOffsetReset("earliest")
            .parserName(request.getParserType())  // json, csv, avro
            .build();

        // Set timestamp column for event time
        kafkaConfig.setTimestampField(request.getTimestampField());
        kafkaConfig.setTimestampFormat(request.getTimestampFormat());

        table.setKafkaConfig(kafkaConfig);

        // Add columns from schema
        for (ColumnSchema col : request.getSchema()) {
            table.addColumn(ColumnDesc.builder()
                .name(col.getName())
                .datatype(col.getType())
                .nullable(col.isNullable())
                .build());
        }

        // Save to metadata
        tableManager.saveSourceTable(table);
    }
}
```

**REST API Example:**

```http
POST /api/streaming_tables
Content-Type: application/json

{
  "table_name": "sales_stream",
  "database": "default",
  "topic": "sales-events",
  "bootstrap_servers": "kafka-broker1:9092,kafka-broker2:9092",
  "parser_type": "json",
  "timestamp_field": "event_timestamp",
  "timestamp_format": "yyyy-MM-dd'T'HH:mm:ss'Z'",
  "schema": [
    {"name": "transaction_id", "type": "string"},
    {"name": "customer_id", "type": "bigint"},
    {"name": "product_id", "type": "bigint"},
    {"name": "amount", "type": "double"},
    {"name": "region", "type": "string"},
    {"name": "event_timestamp", "type": "timestamp"}
  ]
}
```

### 2. Message Parsing

**Code Reference:** [`KafkaSourceHandler.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/streaming-sdk/src/main/java/org/apache/kylin/source/kafka/KafkaSourceHandler.java)

```java
public class KafkaSourceHandler {

    public DataFrame readStream(SparkSession spark, KafkaConfig config) {
        // Read from Kafka
        DataFrame kafkaDF = spark.readStream()
            .format("kafka")
            .option("kafka.bootstrap.servers", config.getBootstrapServers())
            .option("subscribe", config.getTopic())
            .option("startingOffsets", config.getStartingOffsets())
            .option("failOnDataLoss", "false")
            .load();

        // Parse message based on format
        DataFrame parsedDF = parseMessages(kafkaDF, config);

        // Extract event timestamp
        DataFrame withEventTime = parsedDF
            .withColumn("event_time",
                to_timestamp(col(config.getTimestampField()),
                            config.getTimestampFormat()));

        return withEventTime;
    }

    private DataFrame parseMessages(DataFrame kafkaDF, KafkaConfig config) {
        String parserType = config.getParserName();

        switch (parserType) {
            case "json":
                return parseJSON(kafkaDF, config.getSchema());

            case "avro":
                return parseAvro(kafkaDF, config.getSchema());

            case "csv":
                return parseCSV(kafkaDF, config.getSchema());

            default:
                throw new IllegalArgumentException("Unsupported parser: " + parserType);
        }
    }

    private DataFrame parseJSON(DataFrame kafkaDF, StructType schema) {
        // Parse JSON from Kafka value
        return kafkaDF
            .select(from_json(col("value").cast("string"), schema).as("data"))
            .select("data.*");
    }
}
```

## Fusion Models: Batch + Streaming

### 1. Model Configuration

**Code Reference:** Model configuration in [`/core-metadata/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-metadata)

```java
public class FusionModelManager {

    public NDataModel createFusionModel(FusionModelRequest request) {
        NDataModel model = NDataModel.builder()
            .modelType(ModelType.HYBRID)  // Fusion model
            .alias(request.getModelName())
            .project(request.getProject())
            .build();

        // Set batch table as root fact table
        model.setRootFactTableName(request.getBatchTable());

        // Add streaming table
        model.addStreamingTable(request.getStreamingTable());

        // Configure partition column for batch data
        model.setPartitionDesc(PartitionDesc.builder()
            .partitionDateColumn("order_date")
            .partitionType("APPEND")
            .partitionDateFormat("yyyy-MM-dd")
            .build());

        // Configure streaming settings
        StreamingConfig streamingConfig = StreamingConfig.builder()
            .streamingTable(request.getStreamingTable())
            .windowSize(Duration.ofMinutes(5))      // 5-minute micro-batches
            .watermark(Duration.ofMinutes(2))       // 2-minute late data tolerance
            .mergeThreshold(10)                     // Merge after 10 micro-batches
            .build();

        model.setStreamingConfig(streamingConfig);

        // Define dimensions and measures (same for batch and streaming)
        model.setAllNamedColumns(request.getDimensions());
        model.setAllMeasures(request.getMeasures());

        return modelManager.createModel(model);
    }
}
```

**Model Example:**

```json
{
  "model_name": "sales_fusion_model",
  "model_type": "HYBRID",
  "root_fact_table": "sales_fact",
  "streaming_table": "sales_stream",
  "partition_column": "order_date",
  "streaming_config": {
    "window_size_minutes": 5,
    "watermark_minutes": 2,
    "merge_threshold": 10
  },
  "dimensions": [
    "region",
    "product_category",
    "customer_segment"
  ],
  "measures": [
    {
      "name": "total_sales",
      "function": "SUM",
      "parameter": "amount"
    },
    {
      "name": "unique_customers",
      "function": "COUNT_DISTINCT",
      "parameter": "customer_id"
    }
  ]
}
```

### 2. Unified Query Execution

When querying a fusion model, Kylin automatically queries both batch and streaming segments:

```java
public class FusionModelQueryService {

    public SQLResponse queryFusionModel(SQLRequest request, NDataModel model) {
        // 1. Parse query and extract time range
        DateRange queryRange = extractDateRange(request.getSql());

        // 2. Determine batch vs streaming segments
        SegmentSplit split = splitSegments(model, queryRange);

        // 3. Query batch segments (historical data)
        DataFrame batchDF = queryBatchSegments(
            split.getBatchSegments(),
            request.getSql()
        );

        // 4. Query streaming segments (recent data)
        DataFrame streamingDF = queryStreamingSegments(
            split.getStreamingSegments(),
            request.getSql()
        );

        // 5. Union results
        DataFrame resultDF = batchDF.union(streamingDF);

        // 6. Apply final aggregations if needed
        DataFrame finalDF = applyFinalAggregations(resultDF, request);

        return convertToSQLResponse(finalDF);
    }

    private SegmentSplit splitSegments(NDataModel model, DateRange queryRange) {
        List<NDataSegment> allSegments = model.getSegments();

        // Streaming segments: data from last N hours
        long streamingCutoff = System.currentTimeMillis() -
            model.getStreamingConfig().getStreamingWindow();

        List<NDataSegment> batchSegments = allSegments.stream()
            .filter(seg -> !seg.isStreaming())
            .filter(seg -> seg.overlaps(queryRange))
            .collect(Collectors.toList());

        List<NDataSegment> streamingSegments = allSegments.stream()
            .filter(seg -> seg.isStreaming())
            .filter(seg -> seg.getCreateTime() > streamingCutoff)
            .filter(seg -> seg.overlaps(queryRange))
            .collect(Collectors.toList());

        return new SegmentSplit(batchSegments, streamingSegments);
    }
}
```

**Query Example:**

```sql
SELECT
    region,
    DATE_TRUNC('hour', order_timestamp) as hour,
    SUM(amount) as total_sales,
    COUNT(DISTINCT customer_id) as unique_customers
FROM sales_fusion_model
WHERE order_timestamp >= CURRENT_TIMESTAMP - INTERVAL 24 HOURS
GROUP BY region, DATE_TRUNC('hour', order_timestamp)
ORDER BY hour DESC;
```

**Execution:**
- Batch segments: Data from 24 hours ago to 6 hours ago (fully optimized)
- Streaming segments: Data from last 6 hours (micro-batches)
- Union: Combine results transparently

## Micro-batch Processing

### 1. Streaming Job Scheduler

**Code Reference:** [`StreamingJobManager.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/streaming-service/src/main/java/org/apache/kylin/rest/service/StreamingJobManager.java)

```java
public class StreamingJobManager {

    @Scheduled(fixedDelay = 60000)  // Check every minute
    public void scheduleStreamingJobs() {
        // Get all streaming models
        List<NDataModel> streamingModels = modelManager.listStreamingModels();

        for (NDataModel model : streamingModels) {
            StreamingConfig config = model.getStreamingConfig();

            // Check if it's time to trigger next micro-batch
            long lastBuildTime = getLastStreamingSegmentTime(model);
            long timeSinceLastBuild = System.currentTimeMillis() - lastBuildTime;

            if (timeSinceLastBuild >= config.getWindowSize().toMillis()) {
                // Trigger micro-batch build
                triggerMicroBatch(model);
            }
        }
    }

    private void triggerMicroBatch(NDataModel model) {
        // Calculate segment time range
        long now = System.currentTimeMillis();
        long windowSize = model.getStreamingConfig().getWindowSize().toMillis();
        long segmentStart = now - windowSize;
        long segmentEnd = now;

        // Create streaming segment
        NDataSegment segment = createStreamingSegment(
            model,
            segmentStart,
            segmentEnd
        );

        // Submit Spark Streaming job
        submitStreamingJob(model, segment);
    }

    private void submitStreamingJob(NDataModel model, NDataSegment segment) {
        StreamingJobHandler handler = new StreamingJobHandler();

        JobParam param = JobParam.builder()
            .model(model)
            .segment(segment)
            .build();

        handler.handle(param);
    }
}
```

### 2. Spark Structured Streaming Job

**Code Reference:** Streaming jobs in [`/spark-project/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/spark-project)

```scala
class NSparkStreamingJob extends Serializable {

  def buildStreamingSegment(model: NDataModel, segment: NDataSegment): Unit = {
    val spark = SparkSession.active

    // 1. Read from Kafka stream
    val kafkaDF = spark.readStream
      .format("kafka")
      .option("kafka.bootstrap.servers", getBootstrapServers(model))
      .option("subscribe", getTopic(model))
      .option("startingOffsets", getStartingOffset(segment))
      .load()

    // 2. Parse messages
    val parsedDF = parseMessages(kafkaDF, model)

    // 3. Apply watermark for late data handling
    val watermarkedDF = parsedDF
      .withWatermark("event_time", getWatermark(model))

    // 4. Aggregate by dimensions
    val aggregatedDF = watermarkedDF
      .groupBy(
        window(col("event_time"), getWindowSize(model)),
        getDimensions(model): _*
      )
      .agg(
        getMeasureAggregations(model): _*
      )

    // 5. Write to streaming segment (micro-batch)
    val query = aggregatedDF.writeStream
      .format("delta")  // or parquet
      .option("checkpointLocation", getCheckpointPath(segment))
      .option("path", getSegmentStoragePath(segment))
      .outputMode("append")
      .trigger(Trigger.ProcessingTime(getWindowSize(model)))
      .start()

    // 6. Wait for completion (one micro-batch)
    query.awaitTermination(getTimeout(model))

    // 7. Update metadata
    updateSegmentMetadata(segment, query.lastProgress)
  }

  def getMeasureAggregations(model: NDataModel): Seq[Column] = {
    model.getAllMeasures.map { measure =>
      measure.getFunction.getExpression match {
        case "SUM" =>
          sum(col(measure.getFunction.getParameter.getValue))
            .as(measure.getName)

        case "COUNT_DISTINCT" =>
          // Use HyperLogLog for streaming COUNT DISTINCT
          approx_count_distinct(col(measure.getFunction.getParameter.getValue))
            .as(measure.getName)

        case "COUNT" =>
          count(lit(1)).as(measure.getName)

        case "MAX" =>
          max(col(measure.getFunction.getParameter.getValue))
            .as(measure.getName)

        case "MIN" =>
          min(col(measure.getFunction.getParameter.getValue))
            .as(measure.getName)
      }
    }
  }
}
```

### 3. Watermarks and Late Data Handling

Watermarks define how long to wait for late-arriving data:

```scala
// Watermark example: 2-minute tolerance
val watermarkedDF = parsedDF
  .withWatermark("event_time", "2 minutes")

// Events more than 2 minutes late are dropped
// Events within 2 minutes are included in correct window
```

**Example:**

```
Current time: 10:05:00
Window: 10:00 - 10:05
Watermark: 2 minutes

Event arrives at 10:05:30:
  - Event time: 10:04:45 → Included (within watermark)
  - Event time: 10:02:30 → Dropped (beyond watermark)
```

## Segment Merging Strategies

Small streaming segments must be merged for query performance:

**Code Reference:** [`StreamingSegmentManager.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/streaming-service/src/main/java/org/apache/kylin/rest/service/StreamingSegmentManager.java)

```java
public class StreamingSegmentManager {

    public void checkAndMergeSegments(NDataModel model) {
        List<NDataSegment> streamingSegments = getStreamingSegments(model);

        // Apply merge policy
        MergePolicy policy = selectMergePolicy(model, streamingSegments);
        List<SegmentMergeGroup> mergeGroups = policy.suggestMergeGroups(streamingSegments);

        for (SegmentMergeGroup group : mergeGroups) {
            if (shouldMerge(group)) {
                mergeSegments(model, group.getSegments());
            }
        }
    }

    private MergePolicy selectMergePolicy(NDataModel model,
                                          List<NDataSegment> segments) {
        // Determine merge strategy based on conditions

        // 1. Normal merge: regular consolidation
        if (segments.size() >= model.getStreamingConfig().getMergeThreshold()) {
            return new NormalMergePolicy();
        }

        // 2. Catchup merge: system is behind, aggressive merging
        long lag = calculateIngestionLag(model);
        if (lag > getMaxAcceptableLag()) {
            return new CatchupMergePolicy();
        }

        // 3. Peak merge: high query load, optimize for query performance
        if (isHighQueryLoad()) {
            return new PeakMergePolicy();
        }

        return new NormalMergePolicy();
    }
}
```

**Merge Policies:**

1. **NormalMergePolicy**: Merge every 10-20 micro-batches
2. **CatchupMergePolicy**: Aggressive merging to reduce lag
3. **PeakMergePolicy**: Optimize for query performance during peak hours

```java
public class NormalMergePolicy implements MergePolicy {

    @Override
    public List<SegmentMergeGroup> suggestMergeGroups(List<NDataSegment> segments) {
        List<SegmentMergeGroup> groups = new ArrayList<>();

        // Group consecutive segments up to merge threshold
        int groupSize = 0;
        List<NDataSegment> currentGroup = new ArrayList<>();

        for (NDataSegment segment : segments) {
            currentGroup.add(segment);
            groupSize++;

            if (groupSize >= getMergeThreshold()) {
                groups.add(new SegmentMergeGroup(currentGroup));
                currentGroup = new ArrayList<>();
                groupSize = 0;
            }
        }

        return groups;
    }

    private int getMergeThreshold() {
        return 10;  // Merge every 10 micro-batches
    }
}
```

## Real-world Streaming Example

### E-commerce Real-time Dashboard

**Scenario**: Real-time sales dashboard showing metrics for last 24 hours

**Setup:**

1. **Streaming table** from Kafka topic `sales-events`
2. **Fusion model** combining historical sales + streaming sales
3. **Micro-batches** every 5 minutes
4. **Dashboard** refreshing every 30 seconds

**Model configuration:**

```json
{
  "model_name": "sales_realtime",
  "model_type": "HYBRID",
  "root_fact_table": "sales_fact",
  "streaming_table": "sales_stream",
  "streaming_config": {
    "window_size_minutes": 5,
    "watermark_minutes": 2,
    "merge_threshold": 12
  },
  "dimensions": ["region", "product_category", "hour"],
  "measures": [
    {"name": "total_sales", "function": "SUM", "parameter": "amount"},
    {"name": "order_count", "function": "COUNT"},
    {"name": "unique_customers", "function": "COUNT_DISTINCT", "parameter": "customer_id"}
  ]
}
```

**Dashboard query:**

```sql
SELECT
    region,
    product_category,
    DATE_TRUNC('hour', event_time) as hour,
    SUM(total_sales) as revenue,
    SUM(order_count) as orders,
    SUM(unique_customers) as customers
FROM sales_realtime
WHERE event_time >= CURRENT_TIMESTAMP - INTERVAL 24 HOURS
GROUP BY region, product_category, DATE_TRUNC('hour', event_time)
ORDER BY hour DESC;
```

**Data freshness:**
- Historical data: Updated once per day (batch build)
- Recent data: Updated every 5 minutes (streaming micro-batches)
- Query latency: ~500ms (queries pre-aggregated data)

**Benefits:**
- Near real-time analytics (5-minute latency)
- Sub-second query response
- Unified view of historical + real-time data
- No complex streaming infrastructure needed

## Monitoring Streaming Jobs

### 1. Streaming Metrics

```java
public class StreamingMetrics {
    private String modelId;
    private long ingestionLag;          // Time behind Kafka
    private long lastBuildTime;         // Last micro-batch completion
    private int activeSegments;         // Number of streaming segments
    private long totalRecordsIngested;  // Records processed
    private double recordsPerSecond;    // Ingestion rate
    private Map<String, Long> kafkaOffsets;  // Current Kafka offsets
}
```

**API Access:**

```bash
GET /api/streaming_jobs/stats?model=sales_realtime

Response:
{
  "model_id": "sales_realtime",
  "ingestion_lag_seconds": 45,
  "last_build_time": "2024-11-16T10:35:00Z",
  "active_segments": 15,
  "total_records_ingested": 12450000,
  "records_per_second": 4150.5,
  "kafka_offsets": {
    "partition_0": 1245000,
    "partition_1": 1248500,
    "partition_2": 1242000
  }
}
```

### 2. Alerting on Lag

```java
@Scheduled(fixedDelay = 60000)
public void checkStreamingHealth() {
    for (NDataModel model : listStreamingModels()) {
        long lag = calculateIngestionLag(model);

        if (lag > getMaxAcceptableLag()) {
            alertManager.sendAlert(
                "Streaming lag exceeded",
                String.format("Model %s is %d seconds behind Kafka",
                             model.getAlias(), lag)
            );
        }
    }
}
```

## Key Takeaways

1. **Fusion models unify batch and streaming** - Single SQL query across historical and real-time data.

2. **Micro-batch architecture** provides near real-time analytics (5-15 minute latency) without complex streaming infrastructure.

3. **Kafka integration** is straightforward with built-in message parsing for JSON, Avro, and CSV.

4. **Watermarks handle late data** - Configure tolerance for late-arriving events (typically 1-5 minutes).

5. **Segment merging optimizes performance** - Small streaming segments consolidated into larger segments automatically.

6. **Query performance remains excellent** - Sub-second queries even with streaming segments due to pre-aggregation.

7. **Monitoring is essential** - Track ingestion lag, segment counts, and Kafka offsets to ensure health.

## Streaming Best Practices

- [ ] Set appropriate window sizes (5-15 minutes for most use cases)
- [ ] Configure watermarks based on expected late data patterns
- [ ] Monitor ingestion lag and set up alerts
- [ ] Use HyperLogLog for streaming COUNT DISTINCT (exact bitmaps too expensive)
- [ ] Merge streaming segments regularly (every 10-20 micro-batches)
- [ ] Plan batch segment boundaries to align with streaming segments
- [ ] Test failover and recovery scenarios
- [ ] Monitor Kafka consumer lag
- [ ] Set up checkpointing for exactly-once semantics

## Conclusion

This concludes our technical blog series on Apache Kylin. We've explored:

1. **Architecture and Core Concepts** - Understanding Kylin's design
2. **Query Execution** - Deep dive into query processing
3. **Patterns and Practices** - Design patterns and code organization
4. **Extending and Integrating** - Plugin architecture and integrations
5. **Performance Analysis** - Optimization techniques and scaling
6. **Streaming Analytics** - Real-time capabilities with fusion models

Apache Kylin 5.0 represents a mature, production-ready OLAP platform with sophisticated performance optimizations, extensible architecture, and groundbreaking streaming capabilities. Whether you're building analytics dashboards, data warehouses, or real-time monitoring systems, Kylin provides the tools and performance to handle massive-scale analytics workloads.

## Additional Resources

- [Kylin Streaming Documentation](https://kylin.apache.org/docs/model/streaming/intro)
- [Apache Kafka Documentation](https://kafka.apache.org/documentation/)
- [Spark Structured Streaming](https://spark.apache.org/docs/latest/structured-streaming-programming-guide.html)
- [Kylin Community](https://kylin.apache.org/community)
