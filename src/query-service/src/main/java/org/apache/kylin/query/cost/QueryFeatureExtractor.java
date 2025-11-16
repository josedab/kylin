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

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.apache.calcite.rel.RelNode;
import org.apache.calcite.rel.core.Aggregate;
import org.apache.calcite.rel.core.Filter;
import org.apache.calcite.rel.core.Join;
import org.apache.calcite.rel.core.Project;
import org.apache.calcite.rel.core.Sort;
import org.apache.kylin.metadata.cube.model.IndexEntity;
import org.apache.kylin.metadata.cube.model.LayoutEntity;
import org.apache.kylin.metadata.model.NDataModel;
import org.apache.kylin.metadata.realization.IRealization;

import lombok.extern.slf4j.Slf4j;

/**
 * Extracts features from a query and candidate index for ML cost prediction.
 */
@Slf4j
public class QueryFeatureExtractor {

    /**
     * Extract features from a query and candidate index layout.
     *
     * @param relNode The query plan (RelNode tree)
     * @param layout The candidate index layout
     * @param model The data model
     * @return Extracted features
     */
    public QueryFeatures extractFeatures(RelNode relNode, LayoutEntity layout, NDataModel model) {
        try {
            QueryFeatures.QueryFeaturesBuilder builder = QueryFeatures.builder();

            // Extract query characteristics
            extractQueryCharacteristics(relNode, builder);

            // Extract index characteristics
            extractIndexCharacteristics(layout, builder);

            // Extract match characteristics
            extractMatchCharacteristics(relNode, layout, model, builder);

            // Extract data volume characteristics
            extractDataVolumeCharacteristics(model, builder);

            // Extract time features
            extractTimeFeatures(builder);

            return builder.build();

        } catch (Exception e) {
            log.error("Error extracting features for layout {}", layout.getId(), e);
            // Return default features on error
            return createDefaultFeatures();
        }
    }

    /**
     * Extract query characteristics from RelNode tree.
     */
    private void extractQueryCharacteristics(RelNode relNode, QueryFeatures.QueryFeaturesBuilder builder) {
        QueryCharacteristics chars = analyzeRelNode(relNode);

        builder.numDimensions(chars.numDimensions)
                .numMeasures(chars.numMeasures)
                .hasFilter(chars.hasFilter)
                .hasJoin(chars.hasJoin)
                .hasGroupBy(chars.hasGroupBy)
                .hasOrderBy(chars.hasOrderBy)
                .hasLimit(chars.hasLimit)
                .filterSelectivity(chars.filterSelectivity);
    }

    /**
     * Recursively analyze RelNode tree to extract query characteristics.
     */
    private QueryCharacteristics analyzeRelNode(RelNode node) {
        QueryCharacteristics chars = new QueryCharacteristics();

        if (node == null) {
            return chars;
        }

        // Check node type and update characteristics
        if (node instanceof Aggregate) {
            chars.hasGroupBy = true;
            Aggregate agg = (Aggregate) node;
            chars.numDimensions = agg.getGroupCount();
            chars.numMeasures = agg.getAggCallList().size();
        } else if (node instanceof Filter) {
            chars.hasFilter = true;
            // Estimate filter selectivity (simplified - could be improved with statistics)
            chars.filterSelectivity = estimateFilterSelectivity((Filter) node);
        } else if (node instanceof Join) {
            chars.hasJoin = true;
        } else if (node instanceof Sort) {
            Sort sort = (Sort) node;
            chars.hasOrderBy = !sort.getCollation().getFieldCollations().isEmpty();
            chars.hasLimit = sort.fetch != null;
        } else if (node instanceof Project) {
            Project project = (Project) node;
            chars.numDimensions = Math.max(chars.numDimensions, project.getProjects().size());
        }

        // Recursively process child nodes
        for (RelNode input : node.getInputs()) {
            QueryCharacteristics childChars = analyzeRelNode(input);
            chars.merge(childChars);
        }

        return chars;
    }

    /**
     * Estimate filter selectivity (simplified heuristic).
     */
    private double estimateFilterSelectivity(Filter filter) {
        // Simple heuristic: assume 10% selectivity for each filter condition
        // In production, this should use actual statistics
        return 0.1;
    }

    /**
     * Extract index characteristics.
     */
    private void extractIndexCharacteristics(LayoutEntity layout, QueryFeatures.QueryFeaturesBuilder builder) {
        // Get index dimensions and measures
        int dimensionCount = layout.getColOrder() != null ? layout.getColOrder().size() : 0;

        // Get measures count from parent index
        int measureCount = 0;
        if (layout.getIndex() != null) {
            IndexEntity index = layout.getIndex();
            if (index.getMeasures() != null) {
                measureCount = index.getMeasures().size();
            }
        }

        // Get storage size and row count
        long rowCount = layout.getRows();
        double storageSizeGB = layout.getByteSize() / (1024.0 * 1024.0 * 1024.0);

        builder.indexDimensionCount(dimensionCount)
                .indexMeasureCount(measureCount)
                .indexStorageSizeGB(storageSizeGB)
                .indexRowCount(rowCount);
    }

    /**
     * Extract match characteristics between query and index.
     */
    private void extractMatchCharacteristics(RelNode relNode, LayoutEntity layout,
                                             NDataModel model, QueryFeatures.QueryFeaturesBuilder builder) {
        // Simplified match calculation
        // In production, this should analyze which dimensions/measures from the query
        // are present in the index

        QueryCharacteristics chars = analyzeRelNode(relNode);
        int indexDimCount = layout.getColOrder() != null ? layout.getColOrder().size() : 0;

        // Calculate dimension match ratio (simplified)
        double dimMatchRatio = chars.numDimensions > 0 ?
                Math.min(1.0, (double) indexDimCount / chars.numDimensions) : 1.0;

        // Calculate measure match ratio (simplified)
        int indexMeasureCount = layout.getIndex() != null && layout.getIndex().getMeasures() != null ?
                layout.getIndex().getMeasures().size() : 0;
        double measureMatchRatio = chars.numMeasures > 0 ?
                Math.min(1.0, (double) indexMeasureCount / chars.numMeasures) : 1.0;

        // Column order match (simplified - assume 0.5 for partial match)
        double columnOrderMatch = 0.5;

        // Check for exact match (simplified heuristic)
        boolean isExactMatch = dimMatchRatio >= 0.99 && measureMatchRatio >= 0.99;

        builder.dimensionMatchRatio(dimMatchRatio)
                .measureMatchRatio(measureMatchRatio)
                .columnOrderMatch(columnOrderMatch)
                .isExactMatch(isExactMatch);
    }

    /**
     * Extract data volume characteristics from the model.
     */
    private void extractDataVolumeCharacteristics(NDataModel model, QueryFeatures.QueryFeaturesBuilder builder) {
        // Get segment information
        int segmentCount = 0;
        double totalDataSizeGB = 0.0;
        double avgRowsPerSegment = 0.0;

        // Try to get realization if available
        if (model instanceof IRealization) {
            IRealization realization = (IRealization) model;
            // In actual implementation, would get segment statistics
            // For now, use placeholder values
            segmentCount = 1;
            totalDataSizeGB = 10.0;
            avgRowsPerSegment = 1000000.0;
        } else {
            // Default values if realization not available
            segmentCount = 1;
            totalDataSizeGB = 1.0;
            avgRowsPerSegment = 100000.0;
        }

        builder.segmentCount(segmentCount)
                .totalDataSizeGB(totalDataSizeGB)
                .avgRowsPerSegment(avgRowsPerSegment);
    }

    /**
     * Extract time-based features.
     */
    private void extractTimeFeatures(QueryFeatures.QueryFeaturesBuilder builder) {
        LocalTime now = LocalTime.now();
        LocalDate today = LocalDate.now();

        builder.hourOfDay(now.getHour())
                .dayOfWeek(today.getDayOfWeek().getValue());
    }

    /**
     * Create default features when extraction fails.
     */
    private QueryFeatures createDefaultFeatures() {
        return QueryFeatures.builder()
                .numDimensions(0)
                .numMeasures(0)
                .hasFilter(false)
                .hasJoin(false)
                .hasGroupBy(false)
                .hasOrderBy(false)
                .hasLimit(false)
                .filterSelectivity(1.0)
                .indexDimensionCount(0)
                .indexMeasureCount(0)
                .indexStorageSizeGB(0.0)
                .indexRowCount(0)
                .dimensionMatchRatio(0.0)
                .measureMatchRatio(0.0)
                .columnOrderMatch(0.0)
                .isExactMatch(false)
                .segmentCount(0)
                .totalDataSizeGB(0.0)
                .avgRowsPerSegment(0.0)
                .hourOfDay(LocalTime.now().getHour())
                .dayOfWeek(LocalDate.now().getDayOfWeek().getValue())
                .build();
    }

    /**
     * Helper class to hold query characteristics during analysis.
     */
    private static class QueryCharacteristics {
        int numDimensions = 0;
        int numMeasures = 0;
        boolean hasFilter = false;
        boolean hasJoin = false;
        boolean hasGroupBy = false;
        boolean hasOrderBy = false;
        boolean hasLimit = false;
        double filterSelectivity = 1.0;

        void merge(QueryCharacteristics other) {
            this.numDimensions = Math.max(this.numDimensions, other.numDimensions);
            this.numMeasures = Math.max(this.numMeasures, other.numMeasures);
            this.hasFilter = this.hasFilter || other.hasFilter;
            this.hasJoin = this.hasJoin || other.hasJoin;
            this.hasGroupBy = this.hasGroupBy || other.hasGroupBy;
            this.hasOrderBy = this.hasOrderBy || other.hasOrderBy;
            this.hasLimit = this.hasLimit || other.hasLimit;
            this.filterSelectivity = Math.min(this.filterSelectivity, other.filterSelectivity);
        }
    }
}
