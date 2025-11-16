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
package org.apache.kylin.rest.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;

/**
 * OpenAPI configuration for versioned REST APIs.
 * This configuration generates separate API documentation for each API version.
 */
@Configuration
public class OpenApiConfig {

    /**
     * Global OpenAPI configuration
     */
    @Bean
    public OpenAPI kylinOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("Apache Kylin REST API")
                        .description("REST API for Apache Kylin - OLAP Engine for Big Data")
                        .version("5.0.4")
                        .contact(new Contact()
                                .name("Apache Kylin")
                                .url("https://kylin.apache.org")
                                .email("dev@kylin.apache.org"))
                        .license(new License()
                                .name("Apache License 2.0")
                                .url("https://www.apache.org/licenses/LICENSE-2.0")))
                .servers(Arrays.asList(
                        new Server().url("/kylin").description("Kylin Server")
                ));
    }

    /**
     * API v2 documentation group
     */
    @Bean
    public GroupedOpenApi apiV2() {
        return GroupedOpenApi.builder()
                .group("API v2")
                .pathsToMatch("/api/v2/**")
                .displayName("API v2 (Current)")
                .build();
    }

    /**
     * API v3 documentation group (for future use)
     */
    @Bean
    public GroupedOpenApi apiV3() {
        return GroupedOpenApi.builder()
                .group("API v3")
                .pathsToMatch("/api/v3/**")
                .displayName("API v3 (Future)")
                .build();
    }

    /**
     * All APIs documentation group
     */
    @Bean
    public GroupedOpenApi allApis() {
        return GroupedOpenApi.builder()
                .group("All APIs")
                .pathsToMatch("/api/**")
                .displayName("All API Versions")
                .build();
    }
}
