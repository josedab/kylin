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

/**
 * Interface for secrets management integration.
 * Implements RFC-0004: Security Hardening - Phase 5
 *
 * This interface allows integration with various secrets management systems:
 * - HashiCorp Vault
 * - AWS Secrets Manager
 * - Azure Key Vault
 * - Google Secret Manager
 */
public interface SecretService {

    /**
     * Retrieve a secret value by key.
     *
     * @param key The secret key/path
     * @return The secret value
     * @throws SecretNotFoundException if the secret is not found
     */
    String getSecret(String key) throws SecretNotFoundException;

    /**
     * Store a secret value.
     *
     * @param key The secret key/path
     * @param value The secret value to store
     */
    void putSecret(String key, String value);

    /**
     * Delete a secret.
     *
     * @param key The secret key/path
     */
    void deleteSecret(String key);

    /**
     * Check if a secret exists.
     *
     * @param key The secret key/path
     * @return true if the secret exists
     */
    boolean secretExists(String key);
}
