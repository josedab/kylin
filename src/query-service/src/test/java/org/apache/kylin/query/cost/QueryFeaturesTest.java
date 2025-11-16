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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for QueryFeatures.
 */
public class QueryFeaturesTest {

    @Test
    public void testToFloatArray() {
        QueryFeatures features = QueryFeatures.builder()
                .numDimensions(3)
                .numMeasures(2)
                .hasFilter(true)
                .hasJoin(false)
                .hasGroupBy(true)
                .hasOrderBy(false)
                .hasLimit(true)
                .filterSelectivity(0.1)
                .indexDimensionCount(5)
                .indexMeasureCount(3)
                .indexStorageSizeGB(10.5)
                .indexRowCount(1000000)
                .dimensionMatchRatio(0.6)
                .measureMatchRatio(0.67)
                .columnOrderMatch(0.8)
                .isExactMatch(false)
                .segmentCount(10)
                .totalDataSizeGB(100.0)
                .avgRowsPerSegment(100000.0)
                .hourOfDay(14)
                .dayOfWeek(3)
                .build();

        float[] array = features.toFloatArray();

        assertEquals(QueryFeatures.getFeatureCount(), array.length);
        assertEquals(3.0f, array[0]);  // numDimensions
        assertEquals(2.0f, array[1]);  // numMeasures
        assertEquals(1.0f, array[2]);  // hasFilter
        assertEquals(0.0f, array[3]);  // hasJoin
        assertEquals(1.0f, array[4]);  // hasGroupBy
        assertEquals(0.0f, array[5]);  // hasOrderBy
        assertEquals(1.0f, array[6]);  // hasLimit
        assertEquals(0.1f, array[7], 0.001f);  // filterSelectivity
        assertEquals(5.0f, array[8]);  // indexDimensionCount
        assertEquals(3.0f, array[9]);  // indexMeasureCount
        assertEquals(10.5f, array[10], 0.001f);  // indexStorageSizeGB
        assertEquals(1000000.0f, array[11]);  // indexRowCount
        assertEquals(0.6f, array[12], 0.001f);  // dimensionMatchRatio
        assertEquals(0.67f, array[13], 0.001f);  // measureMatchRatio
        assertEquals(0.8f, array[14], 0.001f);  // columnOrderMatch
        assertEquals(0.0f, array[15]);  // isExactMatch
        assertEquals(10.0f, array[16]);  // segmentCount
        assertEquals(100.0f, array[17], 0.001f);  // totalDataSizeGB
        assertEquals(100000.0f, array[18], 0.001f);  // avgRowsPerSegment
        assertEquals(14.0f, array[19]);  // hourOfDay
        assertEquals(3.0f, array[20]);  // dayOfWeek
    }

    @Test
    public void testGetFeatureCount() {
        assertEquals(25, QueryFeatures.getFeatureCount());
    }

    @Test
    public void testGetFeatureNames() {
        String[] names = QueryFeatures.getFeatureNames();
        assertEquals(QueryFeatures.getFeatureCount(), names.length);
        assertEquals("num_dimensions", names[0]);
        assertEquals("num_measures", names[1]);
        assertEquals("has_filter", names[2]);
        assertEquals("day_of_week", names[24]);
    }

    @Test
    public void testBuilder() {
        QueryFeatures features = QueryFeatures.builder()
                .numDimensions(5)
                .numMeasures(3)
                .hasFilter(true)
                .build();

        assertEquals(5, features.getNumDimensions());
        assertEquals(3, features.getNumMeasures());
        assertTrue(features.isHasFilter());
    }

    @Test
    public void testExactMatch() {
        QueryFeatures exactMatch = QueryFeatures.builder()
                .isExactMatch(true)
                .dimensionMatchRatio(1.0)
                .measureMatchRatio(1.0)
                .build();

        float[] array = exactMatch.toFloatArray();
        assertEquals(1.0f, array[12], 0.001f);  // dimensionMatchRatio
        assertEquals(1.0f, array[13], 0.001f);  // measureMatchRatio
        assertEquals(1.0f, array[15]);  // isExactMatch
    }
}
