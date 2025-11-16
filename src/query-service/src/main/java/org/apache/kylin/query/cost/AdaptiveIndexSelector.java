/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.apache.kylin.query.cost;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.calcite.rel.RelNode;
import org.apache.kylin.common.KylinConfig;
import org.apache.kylin.metadata.cube.model.LayoutEntity;
import org.apache.kylin.metadata.model.NDataModel;

import lombok.extern.slf4j.Slf4j;

/**
 * Adaptive index selector that uses ML cost prediction to choose optimal indexes.
 * Falls back to heuristic-based selection when ML is unavailable or low confidence.
 */
@Slf4j
public class AdaptiveIndexSelector {

    private final ConcurrentHashMap<String, MLCostPredictor> predictorCache = new ConcurrentHashMap<>();
    private final KylinConfig config;

    // Configuration
    private final boolean mlEnabled;
    private final double minConfidenceThreshold;

    public AdaptiveIndexSelector(KylinConfig config) {
        this.config = config;
        this.mlEnabled = config.getProperty("kylin.query.adaptive-index-selection.enabled", "false")
                .equalsIgnoreCase("true");
        this.minConfidenceThreshold = Double.parseDouble(
                config.getProperty("kylin.query.adaptive-index-selection.min-confidence", "0.7"));

        if (mlEnabled) {
            log.info("Adaptive Index Selection with ML enabled (min confidence: {})", minConfidenceThreshold);
        } else {
            log.info("Adaptive Index Selection with ML disabled");
        }
    }

    /**
     * Select the optimal index from candidates using ML prediction.
     *
     * @param query The query RelNode
     * @param model The data model
     * @param candidates List of candidate indexes
     * @return The selected index, or null if no suitable index found
     */
    public LayoutEntity selectOptimalIndex(RelNode query, NDataModel model, List<LayoutEntity> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            log.debug("No candidate indexes available");
            return null;
        }

        if (candidates.size() == 1) {
            log.debug("Only one candidate index, selecting it directly");
            return candidates.get(0);
        }

        // Try ML-based selection if enabled
        if (mlEnabled) {
            LayoutEntity mlSelection = tryMLSelection(query, model, candidates);
            if (mlSelection != null) {
                return mlSelection;
            }
            log.debug("ML selection failed or low confidence, falling back to heuristic");
        }

        // Fallback to heuristic-based selection
        return selectByHeuristic(candidates);
    }

    /**
     * Try to select index using ML prediction.
     */
    private LayoutEntity tryMLSelection(RelNode query, NDataModel model, List<LayoutEntity> candidates) {
        try {
            // Get or create predictor for this project
            String project = model.getProject();
            MLCostPredictor predictor = getOrCreatePredictor(project);

            if (!predictor.isAvailable()) {
                log.debug("ML predictor not available for project {}", project);
                return null;
            }

            // Get predictions
            List<IndexCostPrediction> predictions = predictor.predictCosts(query, candidates, model);

            if (predictions.isEmpty()) {
                log.warn("No predictions returned from ML model");
                return null;
            }

            // Get top prediction
            IndexCostPrediction topPrediction = predictions.get(0);

            // Check confidence threshold
            if (topPrediction.getConfidence() < minConfidenceThreshold) {
                log.debug("Top prediction confidence ({}) below threshold ({}), falling back to heuristic",
                        topPrediction.getConfidence(), minConfidenceThreshold);
                return null;
            }

            // Log selection
            log.info("ML selected index: {} (predicted cost: {:.2f}ms, confidence: {:.2f})",
                    topPrediction.getLayout().getId(),
                    topPrediction.getPredictedCostMs(),
                    topPrediction.getConfidence());

            // Log alternatives if debug enabled
            if (log.isDebugEnabled() && predictions.size() > 1) {
                StringBuilder sb = new StringBuilder("ML prediction alternatives:\n");
                for (int i = 1; i < Math.min(5, predictions.size()); i++) {
                    IndexCostPrediction pred = predictions.get(i);
                    sb.append(String.format("  %d. Layout %d: %.2fms (confidence: %.2f)\n",
                            i + 1, pred.getLayout().getId(), pred.getPredictedCostMs(), pred.getConfidence()));
                }
                log.debug(sb.toString());
            }

            return topPrediction.getLayout();

        } catch (Exception e) {
            log.error("Error during ML index selection", e);
            return null;
        }
    }

    /**
     * Fallback heuristic-based index selection.
     * Uses simple scoring similar to the original implementation.
     */
    private LayoutEntity selectByHeuristic(List<LayoutEntity> candidates) {
        log.debug("Using heuristic-based index selection for {} candidates", candidates.size());

        LayoutEntity best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (LayoutEntity layout : candidates) {
            double score = scoreLayout(layout);
            if (score > bestScore) {
                bestScore = score;
                best = layout;
            }
        }

        if (best != null) {
            log.info("Heuristic selected index: {} (score: {:.2f})", best.getId(), bestScore);
        }

        return best;
    }

    /**
     * Score a layout using simple heuristics.
     * This is a simplified version - the actual implementation should be more sophisticated.
     */
    private double scoreLayout(LayoutEntity layout) {
        double score = 0.0;

        // Prefer indexes with more pre-aggregation (fewer rows)
        long rowCount = layout.getRows();
        if (rowCount > 0) {
            score += 1000.0 / Math.log(rowCount + 1);
        }

        // Small penalty for storage size (don't want huge indexes)
        double storageSizeGB = layout.getByteSize() / (1024.0 * 1024.0 * 1024.0);
        score -= storageSizeGB * 10.0;

        // Bonus for recently updated indexes (fresher data)
        long ageSeconds = (System.currentTimeMillis() - layout.getCreateTime()) / 1000;
        if (ageSeconds > 0) {
            score += 100.0 / (1 + ageSeconds / 3600.0);
        }

        return score;
    }

    /**
     * Get or create ML predictor for a project.
     */
    private MLCostPredictor getOrCreatePredictor(String project) {
        return predictorCache.computeIfAbsent(project, p -> new MLCostPredictor(config, p));
    }

    /**
     * Reload ML models for all cached predictors.
     * Useful after retraining.
     */
    public void reloadModels() {
        log.info("Reloading ML models for {} projects", predictorCache.size());
        predictorCache.values().forEach(MLCostPredictor::reloadModel);
    }

    /**
     * Clear predictor cache (useful for testing).
     */
    public void clearCache() {
        predictorCache.clear();
    }

    /**
     * Get statistics about the selector.
     */
    public String getStatistics() {
        return String.format("AdaptiveIndexSelector: ML=%s, cached predictors=%d, min confidence=%.2f",
                mlEnabled ? "enabled" : "disabled",
                predictorCache.size(),
                minConfidenceThreshold);
    }
}
