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

package org.apache.kylin.rest.security.secrets;

import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

/**
 * Implementation of SecretService using environment variables.
 * This is a fallback implementation for development/testing.
 * Implements RFC-0004: Security Hardening - Phase 5
 *
 * For production, replace with HashiCorp Vault, AWS Secrets Manager, etc.
 */
@Slf4j
@Service
public class EnvironmentSecretService implements SecretService {

    private static final String SECRET_PREFIX = "KYLIN_SECRET_";

    @Override
    public String getSecret(String key) throws SecretNotFoundException {
        String envKey = convertToEnvKey(key);
        String value = System.getenv(envKey);

        if (value == null) {
            log.error("Secret not found: {}", key);
            throw new SecretNotFoundException("Secret not found: " + key);
        }

        log.debug("Retrieved secret: {}", key);
        return value;
    }

    @Override
    public void putSecret(String key, String value) {
        log.warn("Cannot set environment variable at runtime: {}. Use external configuration.", key);
        throw new UnsupportedOperationException(
            "Environment-based secrets are read-only. Use external secrets manager for dynamic updates."
        );
    }

    @Override
    public void deleteSecret(String key) {
        log.warn("Cannot delete environment variable: {}. Use external configuration.", key);
        throw new UnsupportedOperationException(
            "Environment-based secrets are read-only. Use external secrets manager for deletions."
        );
    }

    @Override
    public boolean secretExists(String key) {
        String envKey = convertToEnvKey(key);
        return System.getenv(envKey) != null;
    }

    /**
     * Convert secret key to environment variable name.
     * Example: "database.password" -> "KYLIN_SECRET_DATABASE_PASSWORD"
     */
    private String convertToEnvKey(String key) {
        return SECRET_PREFIX + key.toUpperCase().replace('.', '_').replace('-', '_');
    }
}
