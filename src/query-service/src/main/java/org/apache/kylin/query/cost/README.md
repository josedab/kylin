# Adaptive Index Selection with Machine Learning

This package implements RFC-0001: Adaptive Index Selection with ML for Apache Kylin.

## Overview

The Adaptive Index Selection system uses machine learning (XGBoost) to predict query execution costs and select optimal indexes, improving upon static heuristic-based selection.

## Architecture

```
Query → FeatureExtractor → MLCostPredictor → AdaptiveIndexSelector → Selected Index
                                                      ↓
                                           QueryFeedbackCollector
                                                      ↓
                                              Feedback Storage
                                                      ↓
                                               ModelTrainer
```

## Components

### Core Classes

1. **QueryFeatures** - Data class holding extracted features
   - Query characteristics (dimensions, measures, filters, etc.)
   - Index characteristics (size, row count, etc.)
   - Match characteristics (dimension/measure overlap)
   - Data volume and time features

2. **QueryFeatureExtractor** - Extracts features from queries and indexes
   - Analyzes RelNode tree to extract query characteristics
   - Computes match ratios between query and index
   - Estimates filter selectivity

3. **MLCostPredictor** - Predicts execution costs using XGBoost
   - Loads pre-trained models per project
   - Predicts execution time for candidate indexes
   - Returns ranked predictions with confidence scores

4. **AdaptiveIndexSelector** - Main integration point
   - Uses ML predictions when available and confident
   - Falls back to heuristic-based selection
   - Caches predictors per project

5. **QueryFeedback** - Feedback data from actual executions
   - Stores features, selected index, and actual execution time
   - Used for model training and evaluation

6. **QueryFeedbackCollector** - Collects execution feedback
   - Async queue-based collection
   - Writes feedback to JSONL files per project/date
   - Configurable queue size and batch processing

### Tools

1. **ModelTrainer** - Trains ML models from feedback data
   - Loads JSONL feedback files for date range
   - Trains XGBoost regression model
   - Evaluates and saves models

## Configuration

Add these properties to `kylin.properties`:

```properties
# Enable ML-based index selection
kylin.query.adaptive-index-selection.enabled=true

# Minimum confidence threshold for ML predictions (0.0-1.0)
kylin.query.adaptive-index-selection.min-confidence=0.7

# Enable feedback collection
kylin.query.feedback-collector.enabled=true

# Feedback queue size
kylin.query.feedback-collector.queue-size=10000

# Feedback batch size
kylin.query.feedback-collector.batch-size=100

# Base directory for ML models (default: {KYLIN_HOME}/ml_models)
kylin.query.ml-model-base-dir=/path/to/models

# Base directory for feedback data (default: {KYLIN_HOME}/feedback)
kylin.query.feedback-base-dir=/path/to/feedback
```

## Usage

### 1. Enable Feedback Collection

First, enable feedback collection to gather training data:

```properties
kylin.query.feedback-collector.enabled=true
```

Run queries normally. Feedback will be collected to:
```
{feedback-base-dir}/{project}/{date}.jsonl
```

### 2. Train Initial Model

After collecting sufficient data (recommended: 10,000+ queries), train a model:

```bash
# Using the ModelTrainer tool
java -cp kylin-tool.jar org.apache.kylin.tool.ml.ModelTrainer \
    my_project 2024-01-01 2024-01-31
```

This creates:
```
{model-base-dir}/{project}/cost_model.xgb
{model-base-dir}/{project}/feature_names.txt
```

### 3. Enable ML-based Selection

Once the model is trained, enable ML-based index selection:

```properties
kylin.query.adaptive-index-selection.enabled=true
kylin.query.adaptive-index-selection.min-confidence=0.7
```

### 4. Monitor and Retrain

Monitor prediction accuracy through logs and metrics. Retrain periodically (e.g., weekly) to adapt to changing patterns:

```bash
# Retrain with recent data
java -cp kylin-tool.jar org.apache.kylin.tool.ml.ModelTrainer \
    my_project 2024-02-01 2024-02-28
```

After retraining, reload models (or restart):
```java
AdaptiveIndexSelector selector = ...;
selector.reloadModels();
```

## Integration

To integrate with existing query processing:

```java
// Create selector (typically singleton)
AdaptiveIndexSelector selector = new AdaptiveIndexSelector(config);

// During query planning
RelNode query = ...;
NDataModel model = ...;
List<LayoutEntity> candidates = ...;

// Select optimal index
LayoutEntity selectedIndex = selector.selectOptimalIndex(query, model, candidates);

// Collect feedback after execution
QueryFeedbackCollector collector = new QueryFeedbackCollector(config);
QueryFeedback feedback = QueryFeedback.builder()
    .queryId(queryId)
    .project(project)
    .model(modelName)
    .features(features)
    .selectedIndexId(selectedIndex.getId())
    .actualExecutionTimeMs(executionTime)
    .scannedBytes(scannedBytes)
    .scannedRows(scannedRows)
    .timestamp(System.currentTimeMillis())
    .mlPredicted(true)
    .predictedCostMs(predictedCost)
    .build();

collector.collectFeedback(feedback);
```

## Features Extracted

The system extracts 25 features per query-index pair:

**Query Characteristics (7)**
- Number of dimensions
- Number of measures
- Has filter, join, group by, order by, limit

**Filter Selectivity (1)**
- Estimated filter selectivity

**Index Characteristics (4)**
- Dimension count
- Measure count
- Storage size (GB)
- Row count

**Match Characteristics (4)**
- Dimension match ratio
- Measure match ratio
- Column order match
- Is exact match

**Data Volume (3)**
- Segment count
- Total data size (GB)
- Average rows per segment

**Time Features (2)**
- Hour of day
- Day of week

## Performance

Expected improvements (based on RFC targets):
- **10-30% reduction** in average query execution time
- **15-40% improvement** in index selection accuracy
- **< 50ms** ML prediction overhead

## Troubleshooting

### Model not loading
- Check model file exists: `{model-base-dir}/{project}/cost_model.xgb`
- Check file permissions
- Review logs for loading errors

### Low prediction confidence
- Increase training data volume
- Ensure diverse query patterns in training data
- Review feature extraction logic

### Feedback not collecting
- Check `kylin.query.feedback-collector.enabled=true`
- Check feedback directory permissions
- Review collector queue size

## Future Enhancements

1. **Online learning** - Incremental model updates
2. **Multi-model ensemble** - Combine multiple models
3. **Feature importance analysis** - Identify key factors
4. **A/B testing framework** - Compare ML vs heuristic
5. **Automated retraining** - Scheduled model updates
6. **Better selectivity estimation** - Use actual statistics

## References

- RFC-0001: Adaptive Index Selection with Machine Learning
- XGBoost Documentation: https://xgboost.readthedocs.io/
- Apache Calcite Cost-Based Optimizer
