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

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.apache.calcite.rel.RelNode;
import org.apache.kylin.common.KylinConfig;
import org.apache.kylin.metadata.cube.model.LayoutEntity;
import org.apache.kylin.metadata.model.NDataModel;

import lombok.extern.slf4j.Slf4j;
import ml.dmlc.xgboost4j.java.Booster;
import ml.dmlc.xgboost4j.java.DMatrix;
import ml.dmlc.xgboost4j.java.XGBoost;

/**
 * ML-based cost predictor using XGBoost to predict query execution time.
 */
@Slf4j
public class MLCostPredictor {

    private Booster model;
    private final QueryFeatureExtractor featureExtractor;
    private final KylinConfig config;
    private final String project;
    private boolean modelLoaded = false;

    public MLCostPredictor(KylinConfig config, String project) {
        this.config = config;
        this.project = project;
        this.featureExtractor = new QueryFeatureExtractor();
        loadModel();
    }

    /**
     * Load the pre-trained XGBoost model.
     */
    private void loadModel() {
        try {
            String modelPath = getModelPath();
            File modelFile = new File(modelPath);

            if (!modelFile.exists()) {
                log.info("ML model not found at {}, ML predictor disabled for project {}", modelPath, project);
                modelLoaded = false;
                return;
            }

            model = XGBoost.loadModel(modelPath);
            modelLoaded = true;
            log.info("Successfully loaded ML cost prediction model from {} for project {}", modelPath, project);

        } catch (Exception e) {
            log.warn("Failed to load ML model for project {}, ML predictor disabled", project, e);
            modelLoaded = false;
        }
    }

    /**
     * Get the path to the ML model file for this project.
     */
    private String getModelPath() {
        // Get model path from config, default to: {KYLIN_HOME}/ml_models/{project}/cost_model.xgb
        String baseDir = config.getProperty("kylin.query.ml-model-base-dir",
                config.getKylinHome() + "/ml_models");
        return baseDir + "/" + project + "/cost_model.xgb";
    }

    /**
     * Check if ML predictor is available.
     */
    public boolean isAvailable() {
        return modelLoaded && model != null;
    }

    /**
     * Predict execution costs for all candidate indexes.
     *
     * @param query The query RelNode
     * @param candidateIndexes List of candidate index layouts
     * @param dataModel The data model
     * @return List of predictions sorted by predicted cost (ascending)
     */
    public List<IndexCostPrediction> predictCosts(RelNode query,
                                                   List<LayoutEntity> candidateIndexes,
                                                   NDataModel dataModel) {
        if (!isAvailable()) {
            throw new IllegalStateException("ML predictor is not available");
        }

        List<IndexCostPrediction> predictions = new ArrayList<>();

        try {
            for (LayoutEntity layout : candidateIndexes) {
                // Extract features for this query-index pair
                QueryFeatures features = featureExtractor.extractFeatures(query, layout, dataModel);

                // Predict cost
                double predictedCostMs = predictSingle(features);

                // Calculate confidence (simplified - could use model-specific methods)
                double confidence = calculateConfidence(features, predictedCostMs);

                // Create prediction
                IndexCostPrediction prediction = IndexCostPrediction.builder()
                        .layout(layout)
                        .predictedCostMs(predictedCostMs)
                        .confidence(confidence)
                        .features(features)
                        .build();

                predictions.add(prediction);

                log.debug("Predicted cost for layout {}: {:.2f}ms (confidence: {:.2f})",
                        layout.getId(), predictedCostMs, confidence);
            }

            // Sort by predicted cost (ascending)
            predictions.sort(Comparator.comparingDouble(IndexCostPrediction::getPredictedCostMs));

            return predictions;

        } catch (Exception e) {
            log.error("Error predicting costs", e);
            throw new RuntimeException("ML cost prediction failed", e);
        }
    }

    /**
     * Predict cost for a single feature set.
     */
    private double predictSingle(QueryFeatures features) throws Exception {
        // Convert features to XGBoost DMatrix format
        float[] featureArray = features.toFloatArray();
        float[][] featureMatrix = new float[][] { featureArray };

        DMatrix dmatrix = new DMatrix(featureMatrix, 1, QueryFeatures.getFeatureCount());

        // Predict
        float[][] predictions = model.predict(dmatrix);

        // Return predicted execution time (in milliseconds)
        // Ensure non-negative prediction
        return Math.max(0.0, predictions[0][0]);
    }

    /**
     * Calculate confidence score for a prediction.
     * This is a simplified version - could be enhanced with:
     * - Model uncertainty estimates
     * - Distance to training data
     * - Feature coverage analysis
     */
    private double calculateConfidence(QueryFeatures features, double predictedCost) {
        // Start with base confidence
        double confidence = 0.7;

        // Increase confidence if features look reasonable
        if (features.getNumDimensions() > 0 && features.getNumMeasures() > 0) {
            confidence += 0.1;
        }

        // Increase confidence for exact matches
        if (features.isExactMatch()) {
            confidence += 0.15;
        }

        // Decrease confidence for very small predicted costs (might be unrealistic)
        if (predictedCost < 10.0) {
            confidence -= 0.2;
        }

        // Ensure confidence is in [0, 1] range
        return Math.max(0.0, Math.min(1.0, confidence));
    }

    /**
     * Reload the model (useful for retraining scenarios).
     */
    public void reloadModel() {
        log.info("Reloading ML model for project {}", project);
        loadModel();
    }

    /**
     * Get model metadata (if available).
     */
    public String getModelInfo() {
        if (!isAvailable()) {
            return "Model not loaded";
        }

        try {
            return String.format("XGBoost model for project '%s' (features: %d)",
                    project, QueryFeatures.getFeatureCount());
        } catch (Exception e) {
            return "Model info unavailable: " + e.getMessage();
        }
    }
}
