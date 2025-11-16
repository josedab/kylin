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
package org.apache.kylin.rest.interceptor;

import org.apache.kylin.rest.annotation.ApiDeprecated;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Interceptor to add deprecation headers to API responses when endpoints are marked as deprecated.
 * This implements the HTTP Deprecation Header draft standard.
 */
@Component
public class ApiDeprecationInterceptor implements HandlerInterceptor {

    private static final Logger logger = LoggerFactory.getLogger(ApiDeprecationInterceptor.class);
    private static final SimpleDateFormat ISO_DATE_FORMAT = new SimpleDateFormat("yyyy-MM-dd");
    private static final SimpleDateFormat HTTP_DATE_FORMAT = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US);

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }

        HandlerMethod handlerMethod = (HandlerMethod) handler;

        // Check for @ApiDeprecated on the method
        ApiDeprecated methodDeprecation = handlerMethod.getMethodAnnotation(ApiDeprecated.class);
        if (methodDeprecation != null) {
            addDeprecationHeaders(response, methodDeprecation);
            return true;
        }

        // Check for @ApiDeprecated on the controller class
        ApiDeprecated classDeprecation = handlerMethod.getBeanType().getAnnotation(ApiDeprecated.class);
        if (classDeprecation != null) {
            addDeprecationHeaders(response, classDeprecation);
        }

        return true;
    }

    /**
     * Add deprecation headers to the HTTP response
     */
    private void addDeprecationHeaders(HttpServletResponse response, ApiDeprecated deprecation) {
        // Add Deprecation header (set to "true" as per draft standard)
        response.addHeader("Deprecation", "true");

        // Add Sunset header with the sunset date
        try {
            Date sunsetDate = ISO_DATE_FORMAT.parse(deprecation.sunsetDate());
            String httpDateString = HTTP_DATE_FORMAT.format(sunsetDate);
            response.addHeader("Sunset", httpDateString);
        } catch (ParseException e) {
            logger.warn("Invalid sunset date format: {}. Expected format: yyyy-MM-dd", deprecation.sunsetDate(), e);
        }

        // Add Link header pointing to the replacement API
        if (deprecation.replacedBy() != null && !deprecation.replacedBy().isEmpty()) {
            response.addHeader("Link", "<" + deprecation.replacedBy() + ">; rel=\"successor-version\"");
        }

        // Add custom header with deprecation message if provided
        if (deprecation.message() != null && !deprecation.message().isEmpty()) {
            response.addHeader("X-API-Deprecation-Message", deprecation.message());
        }

        // Add custom header with version information
        response.addHeader("X-API-Deprecated-Since", deprecation.since());

        logger.info("API deprecated since {} will be sunset on {}. Replacement: {}",
                deprecation.since(), deprecation.sunsetDate(), deprecation.replacedBy());
    }
}
