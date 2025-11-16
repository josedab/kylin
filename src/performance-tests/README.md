# Kylin Performance Tests

Performance regression testing framework for Apache Kylin.

## Overview

This module provides automated performance regression testing to ensure that code changes don't negatively impact query performance.

## Features

- **Baseline tracking** - Store and compare performance baselines
- **Automated regression detection** - Fail tests if performance degrades >20%
- **Median-based measurement** - More stable than averages
- **Warm-up phase** - Ensures JIT compilation doesn't skew results
- **Baseline auto-update** - Updates baselines when performance improves

## Running Performance Tests

Performance tests are tagged with `@Tag("performance")` and are **not** run by default.

### Run all performance tests

```bash
mvn test -Dgroups=performance -pl src/performance-tests
```

### Run specific performance test

```bash
mvn test -Dtest=QueryPerformanceTest -pl src/performance-tests
```

### Run from root

```bash
mvn test -Dgroups=performance
```

## Writing Performance Tests

### Basic Performance Test

```java
@Tag("performance")
public class MyPerformanceTest extends PerformanceTestBase {

    @Test
    void testMyQueryPerformance() {
        String testName = "my_query";
        String sql = "SELECT * FROM my_table WHERE condition = true";

        // Benchmark the query
        long currentMs = benchmarkQuery(() -> executeQuery(sql));

        // Assert no regression
        assertNoRegression(testName, currentMs);
    }

    private void executeQuery(String sql) {
        // Your query execution logic
    }
}
```

### How It Works

1. **First run**: No baseline exists
   - Query is benchmarked
   - Result is saved as baseline
   - Test passes

2. **Subsequent runs**: Baseline exists
   - Query is benchmarked
   - Compared to baseline
   - If >20% slower, test fails
   - If faster, baseline is updated

3. **Benchmarking process**:
   - 3 warm-up iterations (results discarded)
   - 10 measurement iterations
   - Returns median time (middle value when sorted)

## Baseline Management

### Baseline Storage

Baselines are stored in `baselines.json`:

```json
{
  "aggregate_query": 150,
  "join_query": 320,
  "complex_aggregation": 580
}
```

Times are in milliseconds (median of 10 runs).

### Viewing Baselines

```bash
cat src/performance-tests/baselines.json
```

### Resetting Baselines

To reset all baselines:

```bash
echo "{}" > src/performance-tests/baselines.json
```

To reset specific baseline, edit `baselines.json` and remove the entry.

### Committing Baselines

**Important**: Commit `baselines.json` to Git to track performance over time.

```bash
git add src/performance-tests/baselines.json
git commit -m "Update performance baselines"
```

## Regression Threshold

The regression threshold is 20% (1.2x) by default. This means:

- Performance degradation <20%: Test passes
- Performance degradation ≥20%: Test fails

To change the threshold, modify `REGRESSION_THRESHOLD` in `PerformanceTestBase`:

```java
protected static final double REGRESSION_THRESHOLD = 1.2;  // 20% slowdown
```

## Example Tests

### QueryPerformanceTest

Example tests for common query patterns:

1. **Aggregate query** - Simple GROUP BY aggregation
2. **Join query** - Table joins with aggregation
3. **Complex aggregation** - Multiple aggregations with HAVING clause

Run it:

```bash
mvn test -Dtest=QueryPerformanceTest -pl src/performance-tests
```

## CI/CD Integration

### Weekly Performance Testing

```yaml
# .github/workflows/performance.yml
name: Performance Tests

on:
  schedule:
    # Run every Sunday at 2 AM
    - cron: '0 2 * * 0'

jobs:
  performance:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v3
      - name: Set up JDK
        uses: actions/setup-java@v3
        with:
          java-version: '8'
      - name: Run performance tests
        run: mvn test -Dgroups=performance
      - name: Upload baseline changes
        if: failure()
        run: |
          git config user.name "Performance Bot"
          git config user.email "bot@kylin.apache.org"
          git add src/performance-tests/baselines.json
          git commit -m "Update performance baselines" || true
          git push
```

### Performance Reporting

To track performance trends over time:

1. Run performance tests regularly (e.g., weekly)
2. Commit baseline updates
3. Use Git history to track changes:

```bash
# View baseline history
git log -p src/performance-tests/baselines.json

# Compare baselines between commits
git diff commit1 commit2 src/performance-tests/baselines.json
```

## Advanced Usage

### Custom Benchmark Configuration

```java
@Test
void testWithCustomConfig() {
    String testName = "custom_query";

    // Custom benchmarking
    List<Long> times = new ArrayList<>();

    // Custom warm-up
    for (int i = 0; i < 5; i++) {
        executeQuery(sql);
    }

    // Custom measurement (20 iterations)
    for (int i = 0; i < 20; i++) {
        long start = System.nanoTime();
        executeQuery(sql);
        long end = System.nanoTime();
        times.add((end - start) / 1_000_000); // Convert to ms
    }

    // Get median
    Collections.sort(times);
    long medianMs = times.get(times.size() / 2);

    // Check regression
    assertNoRegression(testName, medianMs);
}
```

### Conditional Baseline Updates

```java
@Test
void testConditionalUpdate() {
    String testName = "conditional_query";
    long currentMs = benchmarkQuery(() -> executeQuery(sql));
    long baselineMs = getBaselinePerformance(testName);

    // Only update if improvement is significant (>10%)
    if (currentMs < baselineMs * 0.9) {
        updateBaseline(testName, currentMs);
        System.out.println("Significant improvement, updating baseline");
    }

    // Check regression
    if (isRegression(testName, currentMs)) {
        fail("Performance regression detected");
    }
}
```

## Best Practices

1. **Name tests descriptively** - Use clear test names that describe what's being measured
2. **Use realistic queries** - Test queries that represent actual usage patterns
3. **Test critical paths** - Focus on queries that impact user experience
4. **Run regularly** - Schedule weekly performance test runs
5. **Monitor baselines** - Review baseline changes in code reviews
6. **Isolate tests** - Ensure tests don't interfere with each other
7. **Use test data** - Use consistent, representative test data
8. **Document expectations** - Add comments explaining expected performance

## Troubleshooting

### Test Variability

If tests are flaky due to performance variability:

1. **Increase iterations** - More samples = more stable median
2. **Increase warm-up** - More warm-up iterations for JIT
3. **Check system load** - Run on dedicated test infrastructure
4. **Use percentiles** - Consider P95/P99 instead of median

### Baseline Drift

If baselines keep changing slightly:

1. **Check test environment** - Ensure consistent hardware/configuration
2. **Increase threshold** - Consider 30% threshold if 20% is too strict
3. **Use percentile bands** - Allow ±10% variation within threshold

### Memory Issues

For memory-intensive performance tests:

```java
@BeforeEach
void setup() {
    // Force GC before each test
    System.gc();
    Thread.sleep(100);
}
```

## Future Enhancements

Potential improvements to consider:

- [ ] Percentile-based assertions (P50, P95, P99)
- [ ] Throughput testing (queries per second)
- [ ] Memory consumption tracking
- [ ] Concurrent query performance
- [ ] Performance trend visualization
- [ ] Automatic baseline recommendations
- [ ] Performance budget enforcement

## License

Apache License 2.0
