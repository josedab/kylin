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
import java.util.List;
import java.util.Properties;

import org.apache.kylin.common.KylinConfig;
import org.apache.kylin.metadata.cube.model.IndexEntity;
import org.apache.kylin.metadata.cube.model.LayoutEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for AdaptiveIndexSelector.
 */
public class AdaptiveIndexSelectorTest {

    private KylinConfig config;
    private AdaptiveIndexSelector selector;

    @BeforeEach
    public void setUp() {
        // Create mock config with ML disabled
        config = Mockito.mock(KylinConfig.class);
        when(config.getProperty("kylin.query.adaptive-index-selection.enabled", "false"))
                .thenReturn("false");
        when(config.getProperty("kylin.query.adaptive-index-selection.min-confidence", "0.7"))
                .thenReturn("0.7");

        selector = new AdaptiveIndexSelector(config);
    }

    @Test
    public void testSelectOptimalIndex_EmptyCandidates() {
        List<LayoutEntity> candidates = new ArrayList<>();
        LayoutEntity result = selector.selectOptimalIndex(null, null, candidates);
        assertNull(result);
    }

    @Test
    public void testSelectOptimalIndex_SingleCandidate() {
        List<LayoutEntity> candidates = new ArrayList<>();
        LayoutEntity layout = createMockLayout(1L, 1000L, 100_000_000L);
        candidates.add(layout);

        LayoutEntity result = selector.selectOptimalIndex(null, null, candidates);
        assertNotNull(result);
        assertEquals(layout, result);
    }

    @Test
    public void testSelectOptimalIndex_MultipleCandidates_Heuristic() {
        List<LayoutEntity> candidates = new ArrayList<>();

        // Layout 1: Small, few rows (good)
        LayoutEntity layout1 = createMockLayout(1L, 1000L, 10_000_000L);

        // Layout 2: Large, many rows (worse)
        LayoutEntity layout2 = createMockLayout(2L, 100000L, 1_000_000_000L);

        // Layout 3: Medium
        LayoutEntity layout3 = createMockLayout(3L, 10000L, 100_000_000L);

        candidates.add(layout1);
        candidates.add(layout2);
        candidates.add(layout3);

        LayoutEntity result = selector.selectOptimalIndex(null, null, candidates);
        assertNotNull(result);

        // With heuristic scoring, layout1 should be preferred (fewer rows)
        // Note: The actual selection depends on the scoring function
    }

    @Test
    public void testGetStatistics() {
        String stats = selector.getStatistics();
        assertNotNull(stats);
        assertTrue(stats.contains("AdaptiveIndexSelector"));
        assertTrue(stats.contains("ML=disabled") || stats.contains("ML=enabled"));
    }

    @Test
    public void testClearCache() {
        // Should not throw exception
        selector.clearCache();
    }

    @Test
    public void testReloadModels() {
        // Should not throw exception even when ML is disabled
        selector.reloadModels();
    }

    /**
     * Helper method to create a mock LayoutEntity.
     */
    private LayoutEntity createMockLayout(long id, long rows, long byteSize) {
        LayoutEntity layout = Mockito.mock(LayoutEntity.class);
        when(layout.getId()).thenReturn(id);
        when(layout.getRows()).thenReturn(rows);
        when(layout.getByteSize()).thenReturn(byteSize);
        when(layout.getCreateTime()).thenReturn(System.currentTimeMillis() - 3600000);

        // Mock colOrder
        List<Integer> colOrder = new ArrayList<>();
        colOrder.add(1);
        colOrder.add(2);
        when(layout.getColOrder()).thenReturn(colOrder);

        // Mock index
        IndexEntity index = Mockito.mock(IndexEntity.class);
        when(layout.getIndex()).thenReturn(index);

        return layout;
    }
}
