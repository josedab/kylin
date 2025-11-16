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

import lombok.Builder;
import lombok.Data;

/**
 * Features extracted from a query and candidate index for ML cost prediction.
 * These features are used to predict the execution time of a query using a specific index.
 */
@Data
@Builder
public class QueryFeatures implements Serializable {

    // Query characteristics
    private int numDimensions;
    private int numMeasures;
    private boolean hasFilter;
    private boolean hasJoin;
    private boolean hasGroupBy;
    private boolean hasOrderBy;
    private boolean hasLimit;

    // Filter selectivity (estimated)
    private double filterSelectivity;

    // Index characteristics
    private int indexDimensionCount;
    private int indexMeasureCount;
    private double indexStorageSizeGB;
    private long indexRowCount;

    // Match characteristics
    private double dimensionMatchRatio;
    private double measureMatchRatio;
    private double columnOrderMatch;
    private boolean isExactMatch;

    // Data volume
    private int segmentCount;
    private double totalDataSizeGB;
    private double avgRowsPerSegment;

    // Time features
    private int hourOfDay;
    private int dayOfWeek;

    /**
     * Convert features to a float array for ML model input.
     * The order must match the training data feature order.
     */
    public float[] toFloatArray() {
        return new float[] {
                // Query characteristics (7 features)
                numDimensions,
                numMeasures,
                hasFilter ? 1.0f : 0.0f,
                hasJoin ? 1.0f : 0.0f,
                hasGroupBy ? 1.0f : 0.0f,
                hasOrderBy ? 1.0f : 0.0f,
                hasLimit ? 1.0f : 0.0f,

                // Filter selectivity (1 feature)
                (float) filterSelectivity,

                // Index characteristics (4 features)
                indexDimensionCount,
                indexMeasureCount,
                (float) indexStorageSizeGB,
                indexRowCount,

                // Match characteristics (4 features)
                (float) dimensionMatchRatio,
                (float) measureMatchRatio,
                (float) columnOrderMatch,
                isExactMatch ? 1.0f : 0.0f,

                // Data volume (3 features)
                segmentCount,
                (float) totalDataSizeGB,
                (float) avgRowsPerSegment,

                // Time features (2 features)
                hourOfDay,
                dayOfWeek
        };
    }

    /**
     * Returns the number of features.
     */
    public static int getFeatureCount() {
        return 25;
    }

    /**
     * Returns feature names in the same order as toFloatArray().
     * Useful for model training and debugging.
     */
    public static String[] getFeatureNames() {
        return new String[] {
                "num_dimensions",
                "num_measures",
                "has_filter",
                "has_join",
                "has_group_by",
                "has_order_by",
                "has_limit",
                "filter_selectivity",
                "index_dimension_count",
                "index_measure_count",
                "index_storage_size_gb",
                "index_row_count",
                "dimension_match_ratio",
                "measure_match_ratio",
                "column_order_match",
                "is_exact_match",
                "segment_count",
                "total_data_size_gb",
                "avg_rows_per_segment",
                "hour_of_day",
                "day_of_week"
        };
    }
}
