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

package org.apache.kylin.test.builders;

import org.apache.kylin.metadata.model.NDataModel;
import org.apache.kylin.metadata.model.NDataModel.NamedColumn;
import org.apache.kylin.metadata.model.NDataModelMeasure;
import org.apache.kylin.metadata.model.PartitionDesc;

import java.util.ArrayList;
import java.util.List;

/**
 * Test data builder for NDataModel to simplify test setup.
 *
 * Example usage:
 * <pre>
 * NDataModel model = aModel()
 *     .withAlias("sales_model")
 *     .withStreamingType()
 *     .withDimension("region", "string")
 *     .withMeasure("total_sales", "SUM", "amount")
 *     .build();
 * </pre>
 */
public class NDataModelTestBuilder {

    private String alias = "test_model";
    private String project = "default";
    private String rootFactTable = "sales_fact";
    private NDataModel.ModelType modelType = NDataModel.ModelType.BATCH;
    private List<NamedColumn> dimensions = new ArrayList<>();
    private List<NDataModelMeasure> measures = new ArrayList<>();
    private PartitionDesc partitionDesc;

    /**
     * Creates a new builder instance.
     */
    public static NDataModelTestBuilder aModel() {
        return new NDataModelTestBuilder();
    }

    /**
     * Sets the model alias.
     */
    public NDataModelTestBuilder withAlias(String alias) {
        this.alias = alias;
        return this;
    }

    /**
     * Sets the project name.
     */
    public NDataModelTestBuilder withProject(String project) {
        this.project = project;
        return this;
    }

    /**
     * Sets the root fact table name.
     */
    public NDataModelTestBuilder withRootFactTable(String rootFactTable) {
        this.rootFactTable = rootFactTable;
        return this;
    }

    /**
     * Sets the model type to STREAMING.
     */
    public NDataModelTestBuilder withStreamingType() {
        this.modelType = NDataModel.ModelType.STREAMING;
        return this;
    }

    /**
     * Sets the model type to BATCH.
     */
    public NDataModelTestBuilder withBatchType() {
        this.modelType = NDataModel.ModelType.BATCH;
        return this;
    }

    /**
     * Sets the model type to HYBRID.
     */
    public NDataModelTestBuilder withHybridType() {
        this.modelType = NDataModel.ModelType.HYBRID;
        return this;
    }

    /**
     * Adds a dimension to the model.
     */
    public NDataModelTestBuilder withDimension(String name, String type) {
        NamedColumn dimension = createDimension(name, type);
        this.dimensions.add(dimension);
        return this;
    }

    /**
     * Adds a measure to the model.
     */
    public NDataModelTestBuilder withMeasure(String name, String function, String column) {
        NDataModelMeasure measure = createMeasure(name, function, column);
        this.measures.add(measure);
        return this;
    }

    /**
     * Adds partition configuration to the model.
     */
    public NDataModelTestBuilder withPartition(String partitionColumn, String partitionType) {
        this.partitionDesc = new PartitionDesc();
        this.partitionDesc.setPartitionDateColumn(partitionColumn);
        this.partitionDesc.setPartitionType(partitionType);
        return this;
    }

    /**
     * Builds the NDataModel instance.
     */
    public NDataModel build() {
        NDataModel model = new NDataModel();
        model.setAlias(alias);
        model.setProject(project);
        model.setRootFactTableName(rootFactTable);
        model.setModelType(modelType);

        if (!dimensions.isEmpty()) {
            model.setAllNamedColumns(dimensions);
        }

        if (!measures.isEmpty()) {
            model.setAllMeasures(measures);
        }

        if (partitionDesc != null) {
            model.setPartitionDesc(partitionDesc);
        }

        return model;
    }

    private NamedColumn createDimension(String name, String type) {
        NamedColumn column = new NamedColumn();
        column.setName(name);
        column.setAliasDotColumn(name);
        // Note: In actual implementation, you would set the proper data type
        // based on the metadata type system
        return column;
    }

    private NDataModelMeasure createMeasure(String name, String function, String column) {
        NDataModelMeasure measure = new NDataModelMeasure();
        measure.setName(name);
        // Note: In actual implementation, you would create the proper
        // function descriptor and parameter column
        return measure;
    }
}
