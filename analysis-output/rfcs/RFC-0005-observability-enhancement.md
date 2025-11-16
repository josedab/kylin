# RFC-0005: Observability and Monitoring Enhancement

**Status:** Draft
**Author:** Codebase Analysis Team
**Created:** 2024-11-16
**Based on commit:** [`6167a357`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147)

## Summary

Enhance Kylin's observability by implementing structured logging, distributed tracing, comprehensive metrics collection, and integration with modern monitoring stacks (Prometheus, Grafana, Jaeger).

## Motivation

### Current State

- Basic metrics exposed via `/api/metrics` endpoint
- Logging uses SLF4J with Logback
- No distributed tracing across services
- Limited visibility into query execution details
- Manual log analysis required for troubleshooting

### Problems

1. **No distributed tracing** - Hard to trace queries across query/data-loading/metadata servers
2. **Unstructured logs** - Difficult to query and analyze
3. **Limited metrics** - Missing key performance indicators
4. **No alerting framework** - Manual monitoring required
5. **No query profiling** - Can't identify bottlenecks within query execution

## Detailed Design

### 1. Distributed Tracing with OpenTelemetry

**Add dependencies:**

```xml
<dependency>
    <groupId>io.opentelemetry</groupId>
    <artifactId>opentelemetry-api</artifactId>
    <version>1.32.0</version>
</dependency>
<dependency>
    <groupId>io.opentelemetry.instrumentation</groupId>
    <artifactId>opentelemetry-spring-boot-starter</artifactId>
    <version>1.32.0-alpha</version>
</dependency>
```

**Implementation:**

```java
@Component
public class QueryTracing {

    private final Tracer tracer;

    public QueryTracing(Tracer tracer) {
        this.tracer = tracer;
    }

    public SQLResponse executeWithTracing(SQLRequest request) {
        Span span = tracer.spanBuilder("query.execute")
            .setAttribute("query.project", request.getProject())
            .setAttribute("query.sql", maskSensitiveSQL(request.getSql()))
            .setAttribute("query.user", getCurrentUser())
            .startSpan();

        try (Scope scope = span.makeCurrent()) {
            // Parse phase
            Span parseSpan = tracer.spanBuilder("query.parse").startSpan();
            RelNode relNode = parseSQL(request.getSql());
            parseSpan.end();

            // Index selection phase
            Span selectSpan = tracer.spanBuilder("query.indexSelection").startSpan();
            LayoutEntity index = selectIndex(relNode);
            selectSpan.setAttribute("index.id", index.getId());
            selectSpan.setAttribute("index.size", index.getStorageSize());
            selectSpan.end();

            // Execution phase
            Span execSpan = tracer.spanBuilder("query.execution").startSpan();
            SQLResponse response = executeQuery(relNode, index);
            execSpan.setAttribute("query.rowsReturned", response.getResultRowCount());
            execSpan.setAttribute("query.bytesScanned", response.getTotalScanBytes());
            execSpan.end();

            span.setAttribute("query.durationMs", response.getDuration());
            span.setStatus(StatusCode.OK);

            return response;

        } catch (Exception e) {
            span.recordException(e);
            span.setStatus(StatusCode.ERROR, e.getMessage());
            throw e;

        } finally {
            span.end();
        }
    }
}
```

### 2. Structured Logging

**Configure structured JSON logging:**

```xml
<!-- logback-spring.xml -->
<configuration>
    <appender name="JSON" class="ch.qos.logback.core.ConsoleAppender">
        <encoder class="net.logstash.logback.encoder.LogstashEncoder">
            <includeMdc>true</includeMdc>
            <includeContext>false</includeContext>
            <fieldNames>
                <timestamp>timestamp</timestamp>
                <message>message</message>
                <logger>logger</logger>
                <level>level</level>
            </fieldNames>
        </encoder>
    </appender>

    <root level="INFO">
        <appender-ref ref="JSON" />
    </root>
</configuration>
```

**Structured logging in code:**

```java
import net.logstash.logback.argument.StructuredArguments;

@Service
public class QueryService {

    private static final Logger log = LoggerFactory.getLogger(QueryService.class);

    public SQLResponse query(SQLRequest request) {
        String queryId = UUID.randomUUID().toString();

        // Add to MDC for all subsequent logs in this thread
        MDC.put("queryId", queryId);
        MDC.put("project", request.getProject());
        MDC.put("user", getCurrentUser());

        try {
            log.info("Query started",
                StructuredArguments.keyValue("sql", request.getSql()),
                StructuredArguments.keyValue("queryId", queryId)
            );

            SQLResponse response = executeQuery(request);

            log.info("Query completed",
                StructuredArguments.keyValue("queryId", queryId),
                StructuredArguments.keyValue("durationMs", response.getDuration()),
                StructuredArguments.keyValue("rowCount", response.getResultRowCount())
            );

            return response;

        } catch (Exception e) {
            log.error("Query failed",
                StructuredArguments.keyValue("queryId", queryId),
                StructuredArguments.keyValue("error", e.getMessage()),
                e
            );
            throw e;

        } finally {
            MDC.clear();
        }
    }
}
```

### 3. Prometheus Metrics

**Configure Micrometer:**

```xml
<dependency>
    <groupId>io.micrometer</groupId>
    <artifactId>micrometer-registry-prometheus</artifactId>
    <version>1.12.0</version>
</dependency>
```

**Comprehensive metrics:**

```java
@Component
public class QueryMetricsCollector {

    private final MeterRegistry registry;
    private final Counter queryCounter;
    private final Timer queryTimer;
    private final DistributionSummary queryResultSize;
    private final Gauge activeQueries;

    public QueryMetricsCollector(MeterRegistry registry) {
        this.registry = registry;

        this.queryCounter = Counter.builder("kylin.query.total")
            .description("Total number of queries executed")
            .tag("type", "sql")
            .register(registry);

        this.queryTimer = Timer.builder("kylin.query.duration")
            .description("Query execution time")
            .publishPercentiles(0.5, 0.95, 0.99)
            .register(registry);

        this.queryResultSize = DistributionSummary.builder("kylin.query.result.size")
            .description("Query result row count")
            .publishPercentiles(0.5, 0.95, 0.99)
            .register(registry);

        this.activeQueries = Gauge.builder("kylin.query.active", activeQueryCounter::get)
            .description("Number of currently executing queries")
            .register(registry);

        // Index metrics
        Gauge.builder("kylin.index.total", this::getTotalIndexCount)
            .description("Total number of indexes")
            .register(registry);

        Gauge.builder("kylin.index.storage.bytes", this::getTotalIndexStorage)
            .description("Total index storage in bytes")
            .register(registry);

        // Segment metrics
        Gauge.builder("kylin.segment.total", this::getTotalSegmentCount)
            .description("Total number of segments")
            .tag("type", "batch")
            .register(registry);

        Gauge.builder("kylin.segment.total", this::getStreamingSegmentCount)
            .description("Total number of segments")
            .tag("type", "streaming")
            .register(registry);

        // Cache metrics
        Gauge.builder("kylin.cache.hit.rate", this::getCacheHitRate)
            .description("Query cache hit rate")
            .register(registry);
    }

    public void recordQuery(SQLRequest request, SQLResponse response) {
        queryCounter.increment();

        queryTimer.record(response.getDuration(), TimeUnit.MILLISECONDS);

        queryResultSize.record(response.getResultRowCount());

        // Per-project metrics
        registry.counter("kylin.query.total",
            "project", request.getProject()
        ).increment();

        // Per-model metrics
        registry.counter("kylin.query.total",
            "model", response.getModelName()
        ).increment();

        // Cache hit tracking
        if (response.isHitCache()) {
            registry.counter("kylin.cache.hits").increment();
        } else {
            registry.counter("kylin.cache.misses").increment();
        }
    }
}
```

**Metrics endpoint:**

```java
@RestController
@RequestMapping("/api/metrics")
public class MetricsController {

    @Autowired
    private PrometheusMeterRegistry prometheusRegistry;

    @GetMapping(value = "/prometheus", produces = "text/plain")
    public String prometheus() {
        return prometheusRegistry.scrape();
    }
}
```

### 4. Grafana Dashboards

**Example dashboard JSON:**

```json
{
  "dashboard": {
    "title": "Kylin Query Performance",
    "panels": [
      {
        "title": "Query Rate",
        "targets": [
          {
            "expr": "rate(kylin_query_total[5m])"
          }
        ]
      },
      {
        "title": "Query Duration (p99)",
        "targets": [
          {
            "expr": "histogram_quantile(0.99, kylin_query_duration_bucket)"
          }
        ]
      },
      {
        "title": "Cache Hit Rate",
        "targets": [
          {
            "expr": "kylin_cache_hit_rate"
          }
        ]
      },
      {
        "title": "Active Queries",
        "targets": [
          {
            "expr": "kylin_query_active"
          }
        ]
      }
    ]
  }
}
```

### 5. Alerting Rules

**Prometheus alert rules:**

```yaml
groups:
  - name: kylin_alerts
    rules:
      - alert: HighQueryLatency
        expr: histogram_quantile(0.95, kylin_query_duration_bucket) > 5000
        for: 5m
        labels:
          severity: warning
        annotations:
          summary: "High query latency detected"
          description: "95th percentile query latency is {{ $value }}ms"

      - alert: LowCacheHitRate
        expr: kylin_cache_hit_rate < 0.3
        for: 10m
        labels:
          severity: warning
        annotations:
          summary: "Low cache hit rate"
          description: "Cache hit rate is {{ $value }}"

      - alert: HighActiveQueries
        expr: kylin_query_active > 50
        for: 2m
        labels:
          severity: critical
        annotations:
          summary: "Too many concurrent queries"
          description: "{{ $value }} queries currently executing"
```

## Implementation Plan

### Phase 1: Tracing (Weeks 1-2)
- [ ] Add OpenTelemetry dependencies
- [ ] Instrument query execution path
- [ ] Set up Jaeger backend
- [ ] Create tracing documentation

### Phase 2: Structured Logging (Week 3)
- [ ] Configure Logstash encoder
- [ ] Update logging statements
- [ ] Set up log aggregation (ELK/Loki)
- [ ] Create log query examples

### Phase 3: Metrics (Weeks 4-5)
- [ ] Implement comprehensive metrics
- [ ] Configure Prometheus scraping
- [ ] Create Grafana dashboards
- [ ] Document metrics catalog

### Phase 4: Alerting (Week 6)
- [ ] Define alert rules
- [ ] Configure Alertmanager
- [ ] Set up notification channels
- [ ] Create runbooks

## Success Metrics

- **100% query traces** captured
- **<5s** to identify query bottlenecks
- **Alerts triggered** within 2 minutes of issues
- **Mean time to resolution reduced by 50%**

## References

- OpenTelemetry: https://opentelemetry.io/
- Micrometer: https://micrometer.io/
- Current metrics: [`/api/metrics`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/common-server/src/main/java/org/apache/kylin/rest/controller)
