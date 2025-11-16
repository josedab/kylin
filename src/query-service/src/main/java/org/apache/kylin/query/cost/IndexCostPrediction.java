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

import org.apache.kylin.metadata.cube.model.LayoutEntity;

import lombok.Builder;
import lombok.Data;

/**
 * Represents the predicted cost of executing a query using a specific index.
 */
@Data
@Builder
public class IndexCostPrediction implements Serializable, Comparable<IndexCostPrediction> {

    /**
     * The index layout being evaluated.
     */
    private LayoutEntity layout;

    /**
     * Predicted execution time in milliseconds.
     */
    private double predictedCostMs;

    /**
     * Confidence score of the prediction (0.0 to 1.0).
     * Higher values indicate more confidence in the prediction.
     */
    private double confidence;

    /**
     * The features used for this prediction.
     */
    private QueryFeatures features;

    /**
     * Optional: variance or standard deviation of the prediction (for ensemble models).
     */
    private Double predictionVariance;

    /**
     * Compare predictions by cost (ascending order).
     */
    @Override
    public int compareTo(IndexCostPrediction other) {
        return Double.compare(this.predictedCostMs, other.predictedCostMs);
    }

    /**
     * Returns a human-readable description of this prediction.
     */
    public String getDescription() {
        return String.format("Layout[%d]: predicted=%,.0fms, confidence=%.2f",
                layout.getId(), predictedCostMs, confidence);
    }
}
