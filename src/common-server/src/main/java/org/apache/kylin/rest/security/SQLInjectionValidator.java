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

package org.apache.kylin.rest.security;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * Validator to detect and prevent SQL injection attacks.
 * Implements RFC-0004: Security Hardening - Phase 4
 */
@Slf4j
@Component
public class SQLInjectionValidator {

    // Dangerous SQL patterns that could indicate injection attacks
    private static final List<Pattern> DANGEROUS_PATTERNS = Arrays.asList(
        // Multiple statements with dangerous operations
        Pattern.compile(".*;\\s*DROP\\s+", Pattern.CASE_INSENSITIVE),
        Pattern.compile(".*;\\s*DELETE\\s+FROM\\s+", Pattern.CASE_INSENSITIVE),
        Pattern.compile(".*;\\s*TRUNCATE\\s+", Pattern.CASE_INSENSITIVE),
        Pattern.compile(".*;\\s*UPDATE\\s+.*--", Pattern.CASE_INSENSITIVE),

        // UNION-based injection
        Pattern.compile("UNION\\s+ALL\\s+SELECT", Pattern.CASE_INSENSITIVE),
        Pattern.compile("UNION\\s+SELECT", Pattern.CASE_INSENSITIVE),

        // File operations
        Pattern.compile("INTO\\s+OUTFILE", Pattern.CASE_INSENSITIVE),
        Pattern.compile("INTO\\s+DUMPFILE", Pattern.CASE_INSENSITIVE),
        Pattern.compile("LOAD_FILE\\s*\\(", Pattern.CASE_INSENSITIVE),
        Pattern.compile("LOAD\\s+DATA\\s+INFILE", Pattern.CASE_INSENSITIVE),

        // System command execution
        Pattern.compile("xp_cmdshell", Pattern.CASE_INSENSITIVE),
        Pattern.compile("exec\\s*\\(", Pattern.CASE_INSENSITIVE),
        Pattern.compile("execute\\s+immediate", Pattern.CASE_INSENSITIVE),

        // Comment-based injection
        Pattern.compile("--\\s*$", Pattern.MULTILINE),
        Pattern.compile("/\\*.*\\*/", Pattern.DOTALL),

        // Stacked queries
        Pattern.compile(";\\s*CREATE\\s+", Pattern.CASE_INSENSITIVE),
        Pattern.compile(";\\s*ALTER\\s+", Pattern.CASE_INSENSITIVE),
        Pattern.compile(";\\s*INSERT\\s+", Pattern.CASE_INSENSITIVE)
    );

    // Keywords that should not appear in user queries (system/admin operations)
    private static final List<String> FORBIDDEN_KEYWORDS = Arrays.asList(
        "GRANT", "REVOKE", "SHUTDOWN", "KILL", "SLEEP",
        "BENCHMARK", "WAITFOR", "DELAY"
    );

    /**
     * Validate SQL query for potential injection attacks.
     *
     * @param sql The SQL query to validate
     * @throws SQLInjectionException if dangerous patterns are detected
     */
    public void validateSQL(String sql) throws SQLInjectionException {
        if (sql == null || sql.trim().isEmpty()) {
            return;
        }

        // Check for dangerous patterns
        for (Pattern pattern : DANGEROUS_PATTERNS) {
            if (pattern.matcher(sql).find()) {
                log.error("SQL injection attempt detected - pattern: {}, SQL: {}", pattern.pattern(), maskSQL(sql));
                throw new SQLInjectionException(
                    "SQL contains potentially dangerous pattern: " + pattern.pattern()
                );
            }
        }

        // Check for forbidden keywords
        String upperSQL = sql.toUpperCase();
        for (String keyword : FORBIDDEN_KEYWORDS) {
            if (upperSQL.contains(keyword)) {
                log.error("SQL injection attempt detected - forbidden keyword: {}, SQL: {}", keyword, maskSQL(sql));
                throw new SQLInjectionException(
                    "SQL contains forbidden keyword: " + keyword
                );
            }
        }

        // Additional validation: check for excessive semicolons (potential stacked queries)
        long semicolonCount = sql.chars().filter(ch -> ch == ';').count();
        if (semicolonCount > 1) {
            log.warn("SQL contains multiple statements ({}), potential injection: {}", semicolonCount, maskSQL(sql));
            throw new SQLInjectionException(
                "Multiple SQL statements not allowed"
            );
        }

        log.debug("SQL validation passed");
    }

    /**
     * Validate that SQL is a SELECT query only (no data modification).
     *
     * @param sql The SQL query to validate
     * @throws SQLInjectionException if non-SELECT query is detected
     */
    public void validateSelectOnly(String sql) throws SQLInjectionException {
        if (sql == null || sql.trim().isEmpty()) {
            return;
        }

        String trimmedSQL = sql.trim();
        String upperSQL = trimmedSQL.toUpperCase();

        // Check if query starts with SELECT
        if (!upperSQL.startsWith("SELECT") && !upperSQL.startsWith("WITH")) {
            log.error("Non-SELECT query attempted: {}", maskSQL(sql));
            throw new SQLInjectionException(
                "Only SELECT queries are allowed"
            );
        }

        // Additional check for data modification keywords
        List<String> modificationKeywords = Arrays.asList(
            "INSERT", "UPDATE", "DELETE", "DROP", "CREATE", "ALTER", "TRUNCATE"
        );

        for (String keyword : modificationKeywords) {
            if (upperSQL.contains(keyword)) {
                log.error("Data modification keyword found in query: {}, SQL: {}", keyword, maskSQL(sql));
                throw new SQLInjectionException(
                    "Data modification operations not allowed: " + keyword
                );
            }
        }

        // Run general validation
        validateSQL(sql);
    }

    /**
     * Mask sensitive parts of SQL for logging.
     */
    private String maskSQL(String sql) {
        if (sql == null) {
            return "null";
        }

        // Mask string literals and numbers to prevent sensitive data in logs
        String masked = sql.replaceAll("'[^']*'", "'***'");
        masked = masked.replaceAll("\\d{4,}", "####");

        // Truncate if too long
        if (masked.length() > 200) {
            masked = masked.substring(0, 200) + "...";
        }

        return masked;
    }

    /**
     * Sanitize table/column names to prevent injection.
     *
     * @param identifier The identifier to sanitize
     * @return Sanitized identifier
     * @throws SQLInjectionException if identifier contains invalid characters
     */
    public String sanitizeIdentifier(String identifier) throws SQLInjectionException {
        if (identifier == null || identifier.isEmpty()) {
            return identifier;
        }

        // Only allow alphanumeric, underscore, and dot (for schema.table)
        if (!identifier.matches("[a-zA-Z0-9_.]+")) {
            log.error("Invalid identifier: {}", identifier);
            throw new SQLInjectionException(
                "Identifier contains invalid characters: " + identifier
            );
        }

        return identifier;
    }
}
