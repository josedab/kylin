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

package org.apache.kylin.tool.ml;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.apache.kylin.common.KylinConfig;
import org.apache.kylin.query.cost.QueryFeedback;
import org.apache.kylin.query.cost.QueryFeatures;

import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;
import ml.dmlc.xgboost4j.java.Booster;
import ml.dmlc.xgboost4j.java.DMatrix;
import ml.dmlc.xgboost4j.java.XGBoost;

/**
 * Tool for training ML cost prediction models from query feedback data.
 *
 * Usage:
 *   ModelTrainer trainer = new ModelTrainer(config);
 *   trainer.trainModel("project_name", startDate, endDate);
 */
@Slf4j
public class ModelTrainer {

    private final KylinConfig config;
    private final ObjectMapper objectMapper;
    private final String feedbackBaseDir;
    private final String modelBaseDir;

    public ModelTrainer(KylinConfig config) {
        this.config = config;
        this.objectMapper = new ObjectMapper();
        this.feedbackBaseDir = config.getProperty("kylin.query.feedback-base-dir",
                config.getKylinHome() + "/feedback");
        this.modelBaseDir = config.getProperty("kylin.query.ml-model-base-dir",
                config.getKylinHome() + "/ml_models");
    }

    /**
     * Train a cost prediction model for a project using feedback data from a date range.
     *
     * @param project The project name
     * @param startDate Start date (inclusive)
     * @param endDate End date (inclusive)
     * @throws Exception if training fails
     */
    public void trainModel(String project, LocalDate startDate, LocalDate endDate) throws Exception {
        log.info("Starting model training for project '{}' from {} to {}", project, startDate, endDate);

        // 1. Load feedback data
        List<QueryFeedback> feedbackData = loadFeedbackData(project, startDate, endDate);

        if (feedbackData.isEmpty()) {
            log.error("No feedback data found for project '{}' in date range {} to {}",
                    project, startDate, endDate);
            throw new IllegalStateException("No training data available");
        }

        log.info("Loaded {} feedback samples", feedbackData.size());

        // 2. Prepare training data
        DMatrix trainMatrix = prepareTrainingMatrix(feedbackData);

        // 3. Train XGBoost model
        Booster model = trainXGBoost(trainMatrix);

        // 4. Evaluate model
        double rmse = evaluateModel(model, trainMatrix);
        log.info("Model RMSE: {:.2f}ms", rmse);

        // 5. Save model
        saveModel(model, project);

        log.info("Model training completed for project '{}'", project);
    }

    /**
     * Load feedback data from JSONL files for a date range.
     */
    private List<QueryFeedback> loadFeedbackData(String project, LocalDate startDate, LocalDate endDate)
            throws IOException {
        List<QueryFeedback> feedbackList = new ArrayList<>();
        Path projectFeedbackDir = Paths.get(feedbackBaseDir, project);

        if (!Files.exists(projectFeedbackDir)) {
            log.warn("Feedback directory does not exist: {}", projectFeedbackDir);
            return feedbackList;
        }

        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd");

        // Iterate through date range
        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            String dateStr = date.format(formatter);
            Path feedbackFile = projectFeedbackDir.resolve(dateStr + ".jsonl");

            if (!Files.exists(feedbackFile)) {
                log.debug("No feedback file for date {}", dateStr);
                continue;
            }

            // Read JSONL file
            try (BufferedReader reader = new BufferedReader(new FileReader(feedbackFile.toFile()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.trim().isEmpty()) {
                        continue;
                    }

                    try {
                        QueryFeedback feedback = objectMapper.readValue(line, QueryFeedback.class);
                        feedbackList.add(feedback);
                    } catch (Exception e) {
                        log.warn("Failed to parse feedback line: {}", line, e);
                    }
                }
            }

            log.debug("Loaded {} samples from {}", feedbackList.size(), feedbackFile);
        }

        return feedbackList;
    }

    /**
     * Prepare training data matrix from feedback samples.
     */
    private DMatrix prepareTrainingMatrix(List<QueryFeedback> feedbackData) throws Exception {
        int numSamples = feedbackData.size();
        int numFeatures = QueryFeatures.getFeatureCount();

        float[][] features = new float[numSamples][numFeatures];
        float[] labels = new float[numSamples];

        for (int i = 0; i < numSamples; i++) {
            QueryFeedback feedback = feedbackData.get(i);
            features[i] = feedback.getFeatures().toFloatArray();
            labels[i] = (float) feedback.getActualExecutionTimeMs();
        }

        DMatrix dmatrix = new DMatrix(features, numSamples, numFeatures);
        dmatrix.setLabel(labels);

        return dmatrix;
    }

    /**
     * Train XGBoost model with default parameters.
     */
    private Booster trainXGBoost(DMatrix trainMatrix) throws Exception {
        // Set XGBoost parameters
        Map<String, Object> params = new HashMap<>();
        params.put("max_depth", 6);
        params.put("eta", 0.1);
        params.put("objective", "reg:squarederror");  // Regression
        params.put("eval_metric", "rmse");
        params.put("silent", 0);
        params.put("nthread", Runtime.getRuntime().availableProcessors());

        // Training parameters
        int numRounds = 100;

        // Create watchlist for monitoring
        Map<String, DMatrix> watches = new HashMap<>();
        watches.put("train", trainMatrix);

        log.info("Training XGBoost model with {} rounds", numRounds);

        // Train model
        Booster booster = XGBoost.train(trainMatrix, params, numRounds, watches, null, null);

        return booster;
    }

    /**
     * Evaluate model performance on training data.
     * In production, should use separate validation set.
     */
    private double evaluateModel(Booster model, DMatrix testMatrix) throws Exception {
        // Predict on test data
        float[][] predictions = model.predict(testMatrix);
        float[] labels = testMatrix.getLabel();

        // Calculate RMSE
        double sumSquaredError = 0.0;
        int numSamples = predictions.length;

        for (int i = 0; i < numSamples; i++) {
            double error = predictions[i][0] - labels[i];
            sumSquaredError += error * error;
        }

        double rmse = Math.sqrt(sumSquaredError / numSamples);

        // Calculate additional metrics
        double mae = 0.0;
        for (int i = 0; i < numSamples; i++) {
            mae += Math.abs(predictions[i][0] - labels[i]);
        }
        mae /= numSamples;

        log.info("Model evaluation metrics:");
        log.info("  RMSE: {:.2f}ms", rmse);
        log.info("  MAE: {:.2f}ms", mae);

        return rmse;
    }

    /**
     * Save trained model to file.
     */
    private void saveModel(Booster model, String project) throws Exception {
        // Create model directory
        Path projectModelDir = Paths.get(modelBaseDir, project);
        Files.createDirectories(projectModelDir);

        // Save model
        String modelPath = projectModelDir.resolve("cost_model.xgb").toString();
        model.saveModel(modelPath);

        log.info("Model saved to {}", modelPath);

        // Save feature names for reference
        String featureNamesPath = projectModelDir.resolve("feature_names.txt").toString();
        String[] featureNames = QueryFeatures.getFeatureNames();
        Files.write(Paths.get(featureNamesPath), List.of(featureNames));

        log.info("Feature names saved to {}", featureNamesPath);
    }

    /**
     * Main method for command-line usage.
     */
    public static void main(String[] args) {
        if (args.length < 3) {
            System.err.println("Usage: ModelTrainer <project> <start_date> <end_date>");
            System.err.println("  Example: ModelTrainer my_project 2024-01-01 2024-01-31");
            System.exit(1);
        }

        try {
            String project = args[0];
            LocalDate startDate = LocalDate.parse(args[1]);
            LocalDate endDate = LocalDate.parse(args[2]);

            KylinConfig config = KylinConfig.getInstanceFromEnv();
            ModelTrainer trainer = new ModelTrainer(config);

            trainer.trainModel(project, startDate, endDate);

            System.out.println("Model training completed successfully!");

        } catch (Exception e) {
            log.error("Model training failed", e);
            System.err.println("Error: " + e.getMessage());
            System.exit(1);
        }
    }
}
