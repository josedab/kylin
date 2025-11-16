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

import java.io.Serializable;

import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Feedback data collected from actual query execution.
 * Used for training and retraining the ML cost prediction model.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QueryFeedback implements Serializable {

    /**
     * Unique identifier for the query.
     */
    @JsonProperty("query_id")
    private String queryId;

    /**
     * Project name.
     */
    @JsonProperty("project")
    private String project;

    /**
     * Model name.
     */
    @JsonProperty("model")
    private String model;

    /**
     * Features extracted for this query.
     */
    @JsonProperty("features")
    private QueryFeatures features;

    /**
     * The index layout ID that was selected.
     */
    @JsonProperty("selected_index_id")
    private long selectedIndexId;

    /**
     * Actual execution time in milliseconds.
     */
    @JsonProperty("actual_execution_time_ms")
    private long actualExecutionTimeMs;

    /**
     * Number of bytes scanned.
     */
    @JsonProperty("scanned_bytes")
    private long scannedBytes;

    /**
     * Number of rows scanned.
     */
    @JsonProperty("scanned_rows")
    private long scannedRows;

    /**
     * Timestamp when the query was executed.
     */
    @JsonProperty("timestamp")
    private long timestamp;

    /**
     * Whether ML prediction was used for index selection.
     */
    @JsonProperty("ml_predicted")
    private boolean mlPredicted;

    /**
     * If ML was used, the predicted cost.
     */
    @JsonProperty("predicted_cost_ms")
    private Double predictedCostMs;

    /**
     * Prediction error (actual - predicted) if ML was used.
     */
    public Double getPredictionError() {
        if (mlPredicted && predictedCostMs != null) {
            return actualExecutionTimeMs - predictedCostMs;
        }
        return null;
    }

    /**
     * Prediction error percentage if ML was used.
     */
    public Double getPredictionErrorPercent() {
        if (mlPredicted && predictedCostMs != null && predictedCostMs > 0) {
            return 100.0 * (actualExecutionTimeMs - predictedCostMs) / predictedCostMs;
        }
        return null;
    }
}
