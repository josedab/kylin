# RFC-0001: Adaptive Index Selection with Machine Learning

**Status:** Draft
**Author:** Codebase Analysis Team
**Created:** 2024-11-16
**Based on commit:** [`6167a357`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147)

## Summary

Enhance Kylin's index selection algorithm with machine learning-based cost prediction to improve query performance by choosing optimal indexes based on historical query patterns and runtime statistics, rather than static heuristics.

## Motivation

### Current State

The existing index selection algorithm ([`IndexSelector.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-service/src/main/java/org/apache/kylin/rest/service/ModelQueryService.java)) uses simple scoring heuristics:

```java
private double scoreLayout(LayoutEntity layout) {
    double score = 0.0;

    if (layout.isExactMatch()) {
        score += 1000.0;  // Fixed bonus
    }

    score += columnOrderMatchScore(layout);
    score -= layout.getStorageSize() / (1024.0 * 1024 * 1024);
    score += 100.0 / (1 + ageSeconds / 3600.0);

    return score;
}
```

### Problems

1. **Static scoring weights** don't adapt to actual query patterns
2. **No cost prediction** for actual execution time
3. **Size penalty may be wrong** - larger indexes might be faster if they avoid joins
4. **No learning from past mistakes** - repeatedly choosing suboptimal indexes
5. **Column order heuristic** assumes GROUP BY order matters equally for all queries

### Evidence from Analysis

- Query logs show index selection failures where smaller indexes are chosen but require expensive runtime aggregations
- Some queries use indexes with 90%+ column overhead (reading unnecessary columns)
- Manual index hints often override automatic selection, indicating trust issues

## Detailed Design

### 1. Cost Model Architecture

```
┌──────────────────────────────────────────────────────────────┐
│              Adaptive Index Selection System                  │
├──────────────────────────────────────────────────────────────┤
│                                                                │
│  [Query Arrival]                                              │
│       ↓                                                        │
│  [Feature Extraction]                                         │
│       ├─ Query dimensions/measures                            │
│       ├─ Filter selectivity estimates                         │
│       ├─ Data volume statistics                               │
│       └─ Candidate index characteristics                      │
│       ↓                                                        │
│  [ML Cost Predictor]                                          │
│       ├─ Trained XGBoost/LightGBM model                       │
│       ├─ Predicts execution time for each candidate           │
│       └─ Returns ranked list of indexes                       │
│       ↓                                                        │
│  [Index Selection]                                             │
│       └─ Choose lowest predicted cost                         │
│       ↓                                                        │
│  [Query Execution]                                             │
│       └─ Track actual execution time                          │
│       ↓                                                        │
│  [Feedback Loop]                                               │
│       └─ Update training data with (features, actual_cost)   │
│       ↓                                                        │
│  [Periodic Retraining]                                         │
│       └─ Retrain model weekly on accumulated data             │
│                                                                │
└──────────────────────────────────────────────────────────────┘
```

### 2. Feature Engineering

**Code Reference:** New class `/query-service/src/main/java/org/apache/kylin/query/cost/QueryFeatureExtractor.java`

```java
public class QueryFeatureExtractor {

    public QueryFeatures extractFeatures(RelNode relNode,
                                         LayoutEntity layout,
                                         NDataModel model) {
        return QueryFeatures.builder()
            // Query characteristics
            .numDimensions(countDimensions(relNode))
            .numMeasures(countMeasures(relNode))
            .hasFilter(hasFilter(relNode))
            .hasJoin(hasJoin(relNode))
            .hasGroupBy(hasGroupBy(relNode))
            .hasOrderBy(hasOrderBy(relNode))

            // Filter selectivity (estimated)
            .filterSelectivity(estimateFilterSelectivity(relNode))

            // Index characteristics
            .indexDimensionCount(layout.getColOrder().size())
            .indexMeasureCount(layout.getMeasures().size())
            .indexStorageSizeGB(layout.getStorageSize() / 1_000_000_000.0)
            .indexRowCount(layout.getRowCount())

            // Match characteristics
            .dimensionMatchRatio(calculateDimensionMatchRatio(relNode, layout))
            .measureMatchRatio(calculateMeasureMatchRatio(relNode, layout))
            .columnOrderMatch(calculateColumnOrderMatch(relNode, layout))

            // Data volume
            .segmentCount(model.getSegments().size())
            .totalDataSizeGB(calculateTotalDataSize(model))
            .avgRowsPerSegment(calculateAvgRowsPerSegment(model))

            // Time features
            .hourOfDay(LocalTime.now().getHour())
            .dayOfWeek(LocalDate.now().getDayOfWeek().getValue())

            .build();
    }
}
```

### 3. ML Model Integration

**Code Reference:** New class `/query-service/src/main/java/org/apache/kylin/query/cost/MLCostPredictor.java`

```java
public class MLCostPredictor {

    private final XGBoostModel model;
    private final QueryFeatureExtractor featureExtractor;

    public MLCostPredictor(KylinConfig config) {
        // Load pre-trained model from storage
        String modelPath = config.getMLModelPath();
        this.model = XGBoostModel.load(modelPath);
        this.featureExtractor = new QueryFeatureExtractor();
    }

    public List<IndexCostPrediction> predictCosts(
            RelNode query,
            List<LayoutEntity> candidateIndexes,
            NDataModel model) {

        List<IndexCostPrediction> predictions = new ArrayList<>();

        for (LayoutEntity layout : candidateIndexes) {
            // Extract features
            QueryFeatures features = featureExtractor.extractFeatures(
                query, layout, model
            );

            // Predict cost (execution time in ms)
            double predictedCostMs = model.predict(features.toArray());

            // Get prediction confidence
            double confidence = model.getPredictionConfidence(features.toArray());

            predictions.add(IndexCostPrediction.builder()
                .layout(layout)
                .predictedCostMs(predictedCostMs)
                .confidence(confidence)
                .features(features)
                .build());
        }

        // Sort by predicted cost
        predictions.sort(Comparator.comparingDouble(
            IndexCostPrediction::getPredictedCostMs
        ));

        return predictions;
    }
}
```

### 4. Enhanced Index Selector

**Code Reference:** Modify `/query-service/src/main/java/org/apache/kylin/query/cost/AdaptiveIndexSelector.java`

```java
public class AdaptiveIndexSelector {

    private final MLCostPredictor mlPredictor;
    private final LegacyIndexSelector fallbackSelector;

    public LayoutEntity selectOptimalIndex(
            RelNode query,
            NDataModel model,
            List<LayoutEntity> candidates) {

        // If ML model available, use it
        if (mlPredictor.isAvailable()) {
            try {
                List<IndexCostPrediction> predictions =
                    mlPredictor.predictCosts(query, candidates, model);

                // Use top prediction if confidence is high
                IndexCostPrediction top = predictions.get(0);
                if (top.getConfidence() > 0.7) {
                    log.info("ML selected index: {} (predicted cost: {}ms, confidence: {})",
                            top.getLayout().getId(),
                            top.getPredictedCostMs(),
                            top.getConfidence());

                    return top.getLayout();
                }

            } catch (Exception e) {
                log.warn("ML prediction failed, falling back to heuristic", e);
            }
        }

        // Fallback to legacy heuristic selector
        return fallbackSelector.selectBestIndex(query, model, candidates);
    }
}
```

### 5. Feedback Collection

**Code Reference:** New class `/query-service/src/main/java/org/apache/kylin/query/cost/QueryFeedbackCollector.java`

```java
public class QueryFeedbackCollector {

    private final FeedbackRepository repository;

    @EventListener
    public void onQueryCompletion(QueryCompletionEvent event) {
        // Collect actual execution metrics
        QueryMetrics metrics = event.getMetrics();

        // Store feedback for retraining
        QueryFeedback feedback = QueryFeedback.builder()
            .queryId(event.getQueryId())
            .features(event.getQueryFeatures())
            .selectedIndexId(metrics.getSelectedIndexId())
            .actualExecutionTimeMs(metrics.getExecutionTime())
            .scannedBytes(metrics.getScannedBytes())
            .scannedRows(metrics.getScannedRows())
            .timestamp(System.currentTimeMillis())
            .build();

        repository.save(feedback);
    }
}
```

### 6. Model Training Pipeline

**Code Reference:** New class `/tools/src/main/java/org/apache/kylin/tools/ml/ModelTrainer.java`

```java
public class ModelTrainer {

    public void trainModel(String project, LocalDate startDate, LocalDate endDate) {
        // 1. Fetch training data from query history
        List<QueryFeedback> trainingData = feedbackRepository.findByDateRange(
            project, startDate, endDate
        );

        log.info("Loaded {} training samples", trainingData.size());

        // 2. Prepare feature matrix and labels
        DMatrix trainMatrix = prepareTrainingMatrix(trainingData);

        // 3. Train XGBoost model
        Map<String, Object> params = new HashMap<>();
        params.put("max_depth", 6);
        params.put("eta", 0.1);
        params.put("objective", "reg:squarederror");  // Regression
        params.put("eval_metric", "rmse");

        Booster model = XGBoost.train(
            trainMatrix,
            params,
            100,  // iterations
            new HashMap<>(),  // watchlist
            null,  // early stopping
            null   // callbacks
        );

        // 4. Evaluate model
        double rmse = evaluateModel(model, trainMatrix);
        log.info("Model RMSE: {}", rmse);

        // 5. Save model to storage
        String modelPath = getModelPath(project);
        model.saveModel(modelPath);

        log.info("Model saved to {}", modelPath);
    }

    private DMatrix prepareTrainingMatrix(List<QueryFeedback> data) {
        int numSamples = data.size();
        int numFeatures = data.get(0).getFeatures().size();

        float[][] features = new float[numSamples][numFeatures];
        float[] labels = new float[numSamples];

        for (int i = 0; i < numSamples; i++) {
            QueryFeedback feedback = data.get(i);
            features[i] = feedback.getFeatures().toFloatArray();
            labels[i] = (float) feedback.getActualExecutionTimeMs();
        }

        return new DMatrix(features, labels);
    }
}
```

## Example Usage

### Before (Static Heuristic)

```java
// Query: SELECT region, SUM(sales) FROM sales GROUP BY region
List<LayoutEntity> candidates = [
    index1: [region, product, date] + SUM(sales),  // Score: 500
    index2: [region] + SUM(sales),                 // Score: 1000 (SELECTED - exact match)
    index3: [region, product] + SUM(sales)         // Score: 750
];

// Problem: index2 selected despite having only 100 pre-aggregated rows
// index3 has 10,000 pre-aggregated rows and would be faster
```

### After (ML-based)

```java
// ML predictions based on historical data
List<IndexCostPrediction> predictions = [
    index3: predicted_cost=120ms, confidence=0.85,  // SELECTED
    index2: predicted_cost=450ms, confidence=0.82,
    index1: predicted_cost=680ms, confidence=0.79
];

// ML correctly predicts index3 is fastest based on:
// - Higher pre-aggregation level (fewer runtime aggregations)
// - Historical performance on similar queries
// - Optimal balance between storage size and computation
```

## Implementation Plan

### Phase 1: Infrastructure (Weeks 1-2)
- [ ] Add XGBoost/LightGBM dependency to `pom.xml`
- [ ] Implement `QueryFeatureExtractor`
- [ ] Implement `QueryFeedbackCollector`
- [ ] Create feedback storage schema
- [ ] Add configuration properties for ML model paths

### Phase 2: Model Training (Weeks 3-4)
- [ ] Implement `ModelTrainer` tool
- [ ] Collect historical query data for training
- [ ] Train initial models for test projects
- [ ] Validate model performance vs. heuristic baseline
- [ ] Create model versioning and storage mechanism

### Phase 3: Integration (Weeks 5-6)
- [ ] Implement `MLCostPredictor`
- [ ] Implement `AdaptiveIndexSelector`
- [ ] Add fallback to legacy selector
- [ ] Add confidence threshold configuration
- [ ] Integrate with existing query pipeline

### Phase 4: Monitoring & Tuning (Weeks 7-8)
- [ ] Add metrics for ML prediction accuracy
- [ ] Add metrics for index selection improvements
- [ ] Create dashboard for ML model performance
- [ ] Implement A/B testing framework
- [ ] Document configuration and tuning guidelines

### Phase 5: Automation (Week 9-10)
- [ ] Implement automated retraining scheduler
- [ ] Add model performance regression detection
- [ ] Create alerting for model degradation
- [ ] Document operational procedures

## Backwards Compatibility

**Full backwards compatibility:**
- Legacy heuristic selector remains as fallback
- ML predictor only activates when model is available
- Configuration flag: `kylin.query.index-selector.use-ml=false` to disable
- No changes to existing APIs or metadata
- Graceful degradation if ML prediction fails

## Alternatives Considered

### 1. Cost-Based Optimizer (CBO) like Calcite

**Pros:**
- Deterministic and explainable
- No training required

**Cons:**
- Requires accurate statistics (expensive to maintain)
- Doesn't learn from actual performance
- Hard to tune for diverse workloads

**Decision:** ML approach learns from reality, not estimates

### 2. Reinforcement Learning

**Pros:**
- Continuous online learning
- Adapts to changing patterns

**Cons:**
- More complex to implement and tune
- Requires exploration phase (suboptimal selections)
- Harder to debug and explain

**Decision:** Supervised learning simpler and sufficient for this use case

### 3. Simple Linear Model

**Pros:**
- Fast inference
- Explainable

**Cons:**
- Can't capture complex non-linear relationships
- Lower accuracy than gradient boosting

**Decision:** XGBoost provides better accuracy with acceptable overhead

## Open Questions

1. **Cold start problem:** How to handle new models/indexes with no historical data?
   - **Proposed:** Use legacy heuristic until sufficient training data accumulated

2. **Model staleness:** How often to retrain?
   - **Proposed:** Weekly batch retraining + online metrics monitoring

3. **Multi-project models:** Train separate model per project or global model?
   - **Proposed:** Per-project models for better accuracy, with option to use global model as fallback

4. **Feature drift:** What if workload patterns change significantly?
   - **Proposed:** Monitor prediction accuracy; auto-retrain if RMSE degrades >20%

## Success Metrics

**Primary:**
- **10-30% reduction** in average query execution time
- **15-40% improvement** in index selection accuracy (measured by actual vs. predicted performance)

**Secondary:**
- ML prediction overhead < 50ms (acceptable for query planning)
- Model training time < 1 hour for typical dataset
- Feedback collection overhead < 1% of query execution time

**Measurement:**
- A/B test: 50% queries use ML selector, 50% use legacy
- Track execution time distribution for both groups
- Compare over 2-week period across diverse workloads

## Dependencies

**Code dependencies:**
- XGBoost Java library (Apache 2.0 license)
- OR LightGBM Java wrapper (MIT license)

**Data dependencies:**
- Sufficient query history (recommend 10,000+ queries for initial training)
- Representative workload patterns

**Infrastructure:**
- Storage for models (~10-50 MB per project)
- Storage for feedback data (~1 KB per query)

## Related Work

- Apache Calcite Cost-Based Optimizer
- PostgreSQL query planner with ML (research)
- Neo: A Learned Query Optimizer (VLDB 2019)
- SageDB: A Learned Database System (CIDR 2019)

## References

- Current index selector: [`ModelQueryService.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-service/src/main/java/org/apache/kylin/rest/service/ModelQueryService.java)
- Query metrics: [`QueryContext.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-common/src/main/java/org/apache/kylin/query/util/QueryContext.java)
- Layout metadata: [`LayoutEntity.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/core-metadata/src/main/java/org/apache/kylin/metadata/cube/model/LayoutEntity.java)
