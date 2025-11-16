# Extending and Integrating Apache Kylin

**Analysis based on commit:** [`6167a357`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147)

## Introduction

Apache Kylin is designed as an extensible platform that integrates with the broader big data ecosystem. Whether you're building custom authorization logic, adding new data sources, implementing custom aggregation functions, or integrating Kylin into your analytics stack, the platform provides well-defined extension points and integration mechanisms.

In this post, we'll explore Kylin's extension architecture, REST API design, JDBC driver implementation, data source integration patterns, and real-world integration examples.

## Extension Points and Plugin Architecture

### 1. KylinExtension Base Interface

All Kylin extensions implement the `KylinExtension` base interface:

**Code Reference:** [`KylinExtension.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-common/src/main/java/org/apache/kylin/common/extension/KylinExtension.java)

```java
public interface KylinExtension {

    /**
     * Version of the extension implementation
     */
    default String getExtensionVersion() {
        return "5.0.0";
    }

    /**
     * Vendor/provider of the extension
     */
    default String getExtensionVendor() {
        return "ASF";
    }
}
```

### 2. Table and Column Authorization Extension

Implement custom authorization logic for fine-grained access control:

**Code Reference:** [`TableColumnAuthExtension.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-common/src/main/java/org/apache/kylin/query/engine/TableColumnAuthExtension.java)

```java
public interface TableColumnAuthExtension extends KylinExtension {

    /**
     * Check if user/groups have access to specified columns
     *
     * @param kylinConfig  Configuration
     * @param projectName  Project name
     * @param user         Username
     * @param groups       User groups
     * @param columns      Columns to check (format: table.column)
     * @return true if authorized
     */
    boolean isColumnsAuthorized(KylinConfig kylinConfig,
                                String projectName,
                                String user,
                                Set<String> groups,
                                Set<String> columns);
}
```

**Implementation Example:**

```java
@Component
public class LDAPColumnAuthExtension implements TableColumnAuthExtension {

    @Override
    public boolean isColumnsAuthorized(KylinConfig config,
                                       String project,
                                       String user,
                                       Set<String> groups,
                                       Set<String> columns) {
        // Integration with LDAP or external auth system
        for (String column : columns) {
            String[] parts = column.split("\\.");
            String table = parts[0];
            String col = parts[1];

            // Check ACL from external system
            if (!ldapClient.hasAccess(user, groups, table, col)) {
                log.warn("User {} denied access to {}", user, column);
                return false;
            }
        }

        return true;
    }

    @Override
    public String getExtensionVendor() {
        return "MyCompany";
    }

    @Override
    public String getExtensionVersion() {
        return "1.0.0";
    }
}
```

**Registration:**

Extensions are auto-discovered via Spring component scanning:

```java
@ComponentScan(basePackages = {
    "org.apache.kylin",
    "com.mycompany.kylin.extensions"  // Custom extension package
})
public class KylinConfiguration {
}
```

### 3. Custom Measure Types

Extend Kylin's aggregation capabilities with custom measure types:

**Code Reference:** [`MeasureType.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-metadata/src/main/java/org/apache/kylin/measure/MeasureType.java)

```java
public interface MeasureType<T> {

    /**
     * Aggregate two values
     */
    void aggregate(T sum, Object value);

    /**
     * Deserialize from storage
     */
    T deserialize(ByteBuffer buffer);

    /**
     * Serialize to storage
     */
    void serialize(T value, ByteBuffer buffer);

    /**
     * Estimated storage size
     */
    int getStorageBytesEstimate();

    /**
     * Create new aggregator instance
     */
    T newAggregator();
}
```

**Custom Implementation: Moving Average**

```java
public class MovingAverageMeasureType implements MeasureType<MovingAverageCounter> {

    private final int windowSize;

    public MovingAverageMeasureType(int windowSize) {
        this.windowSize = windowSize;
    }

    @Override
    public MovingAverageCounter newAggregator() {
        return new MovingAverageCounter(windowSize);
    }

    @Override
    public void aggregate(MovingAverageCounter sum, Object value) {
        if (value instanceof Number) {
            sum.add(((Number) value).doubleValue());
        } else if (value instanceof MovingAverageCounter) {
            sum.merge((MovingAverageCounter) value);
        }
    }

    @Override
    public MovingAverageCounter deserialize(ByteBuffer buffer) {
        int size = buffer.getInt();
        double[] values = new double[size];
        for (int i = 0; i < size; i++) {
            values[i] = buffer.getDouble();
        }
        return new MovingAverageCounter(windowSize, values);
    }

    @Override
    public void serialize(MovingAverageCounter value, ByteBuffer buffer) {
        double[] values = value.getValues();
        buffer.putInt(values.length);
        for (double v : values) {
            buffer.putDouble(v);
        }
    }

    @Override
    public int getStorageBytesEstimate() {
        return 4 + windowSize * 8;  // 4 bytes size + windowSize doubles
    }
}
```

**Supporting Counter Class:**

```java
public class MovingAverageCounter {

    private final int windowSize;
    private final Queue<Double> values;
    private double sum;

    public MovingAverageCounter(int windowSize) {
        this.windowSize = windowSize;
        this.values = new LinkedList<>();
        this.sum = 0;
    }

    public void add(double value) {
        values.offer(value);
        sum += value;

        if (values.size() > windowSize) {
            sum -= values.poll();
        }
    }

    public void merge(MovingAverageCounter other) {
        for (double value : other.values) {
            add(value);
        }
    }

    public double getAverage() {
        return values.isEmpty() ? 0 : sum / values.size();
    }

    public double[] getValues() {
        return values.stream().mapToDouble(Double::doubleValue).toArray();
    }
}
```

**Registration in Model:**

```json
{
  "measures": [
    {
      "name": "moving_avg_sales",
      "function": {
        "expression": "MOVING_AVG",
        "parameter": {
          "type": "column",
          "value": "SALES_AMOUNT"
        },
        "returnType": "double",
        "configuration": {
          "window_size": "7"
        }
      }
    }
  ]
}
```

### 4. Custom Data Sources

Implement the data source SDK to add new source types:

**Code Reference:** [`/datasource-sdk/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/datasource-sdk)

```java
public interface ISource {

    /**
     * Read source table metadata
     */
    SourceMetadata loadTableMetadata(String database, String table);

    /**
     * Sample table data
     */
    DataFrame sampleData(String database, String table, int rows);

    /**
     * Get readable implementation for queries
     */
    ISourceReader getSourceReader();
}
```

**Example: MongoDB Data Source**

```java
public class MongoDBSource implements ISource {

    private final MongoClient mongoClient;

    public MongoDBSource(MongoConfig config) {
        this.mongoClient = MongoClients.create(config.getConnectionString());
    }

    @Override
    public SourceMetadata loadTableMetadata(String database, String collection) {
        MongoDatabase db = mongoClient.getDatabase(database);
        MongoCollection<Document> coll = db.getCollection(collection);

        // Infer schema from sample documents
        Document sample = coll.find().first();
        List<ColumnMetadata> columns = inferSchema(sample);

        return SourceMetadata.builder()
            .database(database)
            .table(collection)
            .columns(columns)
            .build();
    }

    @Override
    public DataFrame sampleData(String database, String collection, int rows) {
        MongoDatabase db = mongoClient.getDatabase(database);
        MongoCollection<Document> coll = db.getCollection(collection);

        List<Document> documents = coll.find()
            .limit(rows)
            .into(new ArrayList<>());

        return convertToDataFrame(documents);
    }

    @Override
    public ISourceReader getSourceReader() {
        return new MongoDBSourceReader(mongoClient);
    }

    private List<ColumnMetadata> inferSchema(Document document) {
        List<ColumnMetadata> columns = new ArrayList<>();

        for (Map.Entry<String, Object> entry : document.entrySet()) {
            String name = entry.getKey();
            String type = inferType(entry.getValue());

            columns.add(new ColumnMetadata(name, type));
        }

        return columns;
    }

    private String inferType(Object value) {
        if (value instanceof Integer || value instanceof Long) {
            return "bigint";
        } else if (value instanceof Double || value instanceof Float) {
            return "double";
        } else if (value instanceof Date) {
            return "timestamp";
        } else {
            return "string";
        }
    }
}
```

## REST API Design and Integration

### 1. API Structure

Kylin's REST APIs follow RESTful principles:

| Resource | Endpoint | Methods | Description |
|----------|----------|---------|-------------|
| **Projects** | `/api/projects` | GET, POST, PUT, DELETE | Project management |
| **Models** | `/api/models` | GET, POST, PUT, DELETE | Data model CRUD |
| **Queries** | `/api/query` | POST | SQL query execution |
| **Jobs** | `/api/jobs` | GET, POST, PUT, DELETE | Job management |
| **Segments** | `/api/segments` | GET, POST, DELETE | Segment operations |
| **Indexes** | `/api/index_plans` | GET, POST, PUT | Index management |
| **Streaming** | `/api/streaming_jobs` | GET, POST, PUT | Streaming job management |

### 2. Query API Integration

**Code Reference:** [`NQueryControllerV2.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-server/src/main/java/org/apache/kylin/rest/controller/NQueryControllerV2.java)

**Execute Query:**

```http
POST /api/query
Content-Type: application/json

{
  "sql": "SELECT region, SUM(sales) FROM sales_fact GROUP BY region",
  "project": "default",
  "offset": 0,
  "limit": 1000,
  "acceptPartial": false
}
```

**Response:**

```json
{
  "columnMetas": [
    {
      "name": "REGION",
      "columnType": 12,
      "columnTypeName": "VARCHAR",
      "precision": 50
    },
    {
      "name": "SUM_SALES",
      "columnType": 8,
      "columnTypeName": "DOUBLE",
      "precision": 19
    }
  ],
  "results": [
    ["North America", 1500000.50],
    ["Europe", 1200000.75],
    ["Asia Pacific", 2100000.25]
  ],
  "affectedRowCount": 0,
  "isException": false,
  "exceptionMessage": null,
  "duration": 215,
  "hitCache": false,
  "storageCacheUsed": false,
  "totalScanCount": 3,
  "totalScanBytes": 245760
}
```

### 3. Client Integration Example: Python

```python
import requests
import json

class KylinClient:

    def __init__(self, host, port, username, password):
        self.base_url = f"http://{host}:{port}/kylin/api"
        self.session = requests.Session()
        self.session.auth = (username, password)

    def query(self, sql, project="default", limit=10000):
        """Execute SQL query"""
        url = f"{self.base_url}/query"

        payload = {
            "sql": sql,
            "project": project,
            "limit": limit
        }

        response = self.session.post(url, json=payload)
        response.raise_for_status()

        return response.json()

    def get_models(self, project="default"):
        """List all models in project"""
        url = f"{self.base_url}/models"
        params = {"project": project}

        response = self.session.get(url, params=params)
        response.raise_for_status()

        return response.json()

    def build_segment(self, model_name, start, end, project="default"):
        """Build segment for date range"""
        url = f"{self.base_url}/segments/{model_name}"

        payload = {
            "project": project,
            "start": start,
            "end": end
        }

        response = self.session.post(url, json=payload)
        response.raise_for_status()

        return response.json()

# Usage
client = KylinClient("kylin-server", 7070, "ADMIN", "KYLIN")

# Execute query
result = client.query("SELECT * FROM sales_fact LIMIT 10")
print(f"Found {len(result['results'])} rows")

# Get models
models = client.get_models()
print(f"Found {len(models)} models")

# Build segment
job = client.build_segment("sales_model", "2024-01-01", "2024-01-31")
print(f"Job submitted: {job['uuid']}")
```

### 4. Job Management Integration

```python
def wait_for_job(client, job_id, timeout=3600, poll_interval=5):
    """Wait for job to complete"""
    import time

    start_time = time.time()

    while time.time() - start_time < timeout:
        status = client.get_job_status(job_id)

        if status["job_status"] == "FINISHED":
            return True
        elif status["job_status"] in ["ERROR", "DISCARDED"]:
            raise Exception(f"Job failed: {status['error_message']}")

        time.sleep(poll_interval)

    raise TimeoutError(f"Job {job_id} did not complete in {timeout}s")

# Usage
job = client.build_segment("sales_model", "2024-02-01", "2024-02-29")
wait_for_job(client, job["uuid"])
print("Segment built successfully!")
```

## JDBC Driver Integration

Kylin provides a standard JDBC driver for SQL client integration.

### 1. JDBC Driver Architecture

**Code Reference:** [`/jdbc/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/jdbc/src/main/java/org/apache/kylin/jdbc)

```
Kylin JDBC Driver
    ├── Based on Apache Calcite Avatica
    ├── Implements java.sql.Driver
    ├── Remote protocol (HTTP/JSON)
    └── Metadata support (DatabaseMetaData)
```

### 2. Connection Example

```java
import java.sql.*;

public class KylinJdbcExample {

    public static void main(String[] args) throws Exception {
        // Load driver
        Class.forName("org.apache.kylin.jdbc.Driver");

        // Connection string
        String url = "jdbc:kylin://<host>:<port>/<project>";
        String user = "ADMIN";
        String password = "KYLIN";

        // Connect
        try (Connection conn = DriverManager.getConnection(url, user, password)) {

            // Execute query
            String sql = "SELECT region, SUM(sales_amount) as total " +
                        "FROM sales_fact " +
                        "GROUP BY region " +
                        "ORDER BY total DESC";

            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(sql)) {

                // Process results
                while (rs.next()) {
                    String region = rs.getString("region");
                    double total = rs.getDouble("total");
                    System.out.printf("%s: $%.2f%n", region, total);
                }
            }
        }
    }
}
```

### 3. Prepared Statements

```java
String sql = "SELECT * FROM sales_fact WHERE region = ? AND sales_amount > ?";

try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
    pstmt.setString(1, "North America");
    pstmt.setDouble(2, 1000.0);

    try (ResultSet rs = pstmt.executeQuery()) {
        while (rs.next()) {
            // Process results
        }
    }
}
```

### 4. Metadata Queries

```java
DatabaseMetaData metadata = conn.getMetaData();

// Get tables
try (ResultSet tables = metadata.getTables(null, null, "%", new String[]{"TABLE"})) {
    while (tables.next()) {
        String tableName = tables.getString("TABLE_NAME");
        System.out.println("Table: " + tableName);
    }
}

// Get columns
try (ResultSet columns = metadata.getColumns(null, null, "SALES_FACT", "%")) {
    while (columns.next()) {
        String columnName = columns.getString("COLUMN_NAME");
        String dataType = columns.getString("TYPE_NAME");
        System.out.printf("  Column: %s (%s)%n", columnName, dataType);
    }
}
```

## BI Tool Integration

### 1. Tableau Integration

Kylin provides native Tableau integration via BISync:

**Code Reference:** Tableau sync in [`/modeling-service/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/modeling-service)

```java
public class TableauSyncService {

    public void syncModelToTableau(String modelId, TableauConfig config) {
        // 1. Export Kylin model as Tableau Data Source (TDS)
        NDataModel model = modelManager.getModel(modelId);
        TableauDataSource tds = convertToTableauDS(model);

        // 2. Upload to Tableau Server
        tableauClient.publishDataSource(
            config.getServerUrl(),
            config.getProjectName(),
            tds
        );

        // 3. Set refresh schedule
        tableauClient.setRefreshSchedule(
            tds.getId(),
            config.getRefreshSchedule()
        );
    }

    private TableauDataSource convertToTableauDS(NDataModel model) {
        TableauDataSource tds = new TableauDataSource();

        // Set connection
        tds.setConnection(TableauConnection.builder()
            .type("kylin")
            .server(kylinConfig.getServerAddress())
            .port(kylinConfig.getPort())
            .database(model.getProject())
            .build());

        // Add dimensions
        for (NamedColumn dim : model.getAllNamedColumns()) {
            if (dim.isDimension()) {
                tds.addDimension(dim.getName(), dim.getDataType());
            }
        }

        // Add measures
        for (NDataModelMeasure measure : model.getAllMeasures()) {
            tds.addMeasure(measure.getName(), measure.getFunction());
        }

        return tds;
    }
}
```

### 2. Apache Superset Integration

```python
from superset.db_engine_specs.base import BaseEngineSpec

class KylinEngineSpec(BaseEngineSpec):
    """Superset engine spec for Apache Kylin"""

    engine = "kylin"
    engine_name = "Apache Kylin"

    _time_grain_expressions = {
        None: "{col}",
        "PT1S": "DATE_TRUNC('second', {col})",
        "PT1M": "DATE_TRUNC('minute', {col})",
        "PT1H": "DATE_TRUNC('hour', {col})",
        "P1D": "DATE_TRUNC('day', {col})",
        "P1W": "DATE_TRUNC('week', {col})",
        "P1M": "DATE_TRUNC('month', {col})",
        "P1Y": "DATE_TRUNC('year', {col})",
    }

    @classmethod
    def get_datatype(cls, type_code):
        """Map Kylin types to Superset types"""
        type_map = {
            "VARCHAR": "STRING",
            "BIGINT": "BIGINT",
            "DOUBLE": "DOUBLE",
            "TIMESTAMP": "TIMESTAMP",
        }
        return type_map.get(type_code, "STRING")

    @classmethod
    def epoch_to_dttm(cls):
        return "from_unixtime({col})"

# Register in Superset configuration
SQLALCHEMY_DATABASE_URI = "kylin://admin:kylin@kylin-server:7070/default"
```

## Streaming Integration: Kafka

### 1. Kafka Source Configuration

**Code Reference:** [`/streaming/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/streaming)

```json
{
  "streaming_source": {
    "type": "kafka",
    "config": {
      "bootstrap.servers": "kafka-broker1:9092,kafka-broker2:9092",
      "topic": "sales-events",
      "group.id": "kylin-consumer",
      "auto.offset.reset": "earliest",
      "enable.auto.commit": "false"
    },
    "parser": {
      "type": "json",
      "timestamp_field": "event_time",
      "timestamp_format": "yyyy-MM-dd HH:mm:ss"
    }
  }
}
```

### 2. Streaming Table Definition

```java
public class StreamingTableService {

    public void createStreamingTable(StreamingTableRequest request) {
        // Define table schema from Kafka messages
        TableDesc table = TableDesc.builder()
            .name(request.getTableName())
            .database(request.getDatabase())
            .sourceType(ISourceAware.ID_STREAMING)
            .build();

        // Add columns (inferred from Kafka message schema)
        for (ColumnSchema col : request.getSchema()) {
            table.addColumn(ColumnDesc.builder()
                .name(col.getName())
                .datatype(col.getType())
                .build());
        }

        // Configure Kafka source
        table.setKafkaConfig(KafkaConfig.builder()
            .bootstrapServers(request.getBootstrapServers())
            .topic(request.getTopic())
            .parserName(request.getParserType())
            .build());

        // Save to metadata
        tableManager.saveSourceTable(table);
    }
}
```

### 3. Fusion Model (Batch + Streaming)

```java
public void createFusionModel(String modelName, String batchTable, String streamingTable) {
    NDataModel model = NDataModel.builder()
        .modelType(ModelType.HYBRID)  // Fusion model
        .alias(modelName)
        .build();

    // Add batch partition
    model.addPartitionDesc(PartitionDesc.builder()
        .partitionDateColumn("order_date")
        .partitionType("APPEND")
        .build());

    // Add streaming segment strategy
    model.setStreamingConfig(StreamingConfig.builder()
        .streamingTable(streamingTable)
        .windowSize(Duration.ofMinutes(5))  // 5-minute micro-batches
        .watermark(Duration.ofMinutes(1))    // 1-minute late data tolerance
        .build());

    // Configure fusion join
    model.setRootFactTable(batchTable);
    model.addStreamingTable(streamingTable);

    modelManager.createModel(model);
}
```

## Spark Integration for Custom Processing

### 1. Custom Spark Job

```scala
// Custom Spark job for complex transformations
class CustomCubingJob extends NSparkCubingJob {

  override def execute(): Unit = {
    // 1. Read source data
    val sourceDF = spark.read
      .format(config.getSourceType)
      .options(config.getSourceOptions)
      .load(config.getSourcePath)

    // 2. Apply custom transformations
    val transformedDF = sourceDF
      .withColumn("normalized_amount", col("amount") / lit(1000))
      .withColumn("category_encoded", udf(encodeCategory)(col("category")))
      .filter(col("status") === "COMPLETED")

    // 3. Aggregate to cube
    val cubeDF = transformedDF
      .groupBy(config.getDimensions: _*)
      .agg(config.getAggregations: _*)

    // 4. Write to storage
    cubeDF.write
      .format("delta")  // or "parquet", "iceberg"
      .mode("overwrite")
      .save(config.getOutputPath)

    // 5. Update metadata
    updateSegmentMetadata()
  }

  def encodeCategory(category: String): Int = {
    // Custom encoding logic
    categoryMap.getOrElse(category, 0)
  }
}
```

## Key Takeaways

1. **Extension points are well-defined** - KylinExtension base interface, measure types, data sources, and authorization hooks enable customization.

2. **RESTful API design** - Consistent, resource-oriented APIs support integration with any HTTP client.

3. **JDBC driver compatibility** - Standard JDBC interface enables integration with SQL tools, BI platforms, and applications.

4. **BI tool integration** - Native support for Tableau, Superset, and other analytics platforms via JDBC or custom connectors.

5. **Streaming integration** - Kafka source support enables real-time analytics with fusion models combining batch and streaming.

6. **Spark extensibility** - Custom Spark jobs allow complex transformations and domain-specific processing.

7. **Plugin architecture** - Spring component scanning and ServiceLoader pattern enable discovery and registration of extensions.

## Coming Up Next

In the next post, we'll analyze **Performance Optimization in Apache Kylin**, examining performance characteristics, bottlenecks, optimization techniques, and scaling strategies.

## Additional Resources

- [Kylin REST API Documentation](https://kylin.apache.org/docs/api/)
- [Kylin JDBC Driver Guide](https://kylin.apache.org/docs/tutorial/jdbc)
- [Apache Kafka Documentation](https://kafka.apache.org/documentation/)
- [Apache Spark Integration](https://spark.apache.org/)
