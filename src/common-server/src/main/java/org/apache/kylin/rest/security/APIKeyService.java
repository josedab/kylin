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

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.mindrot.jbcrypt.BCrypt;
import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

/**
 * Service for managing API keys - generation, validation, and usage tracking.
 * Implements RFC-0004: Security Hardening - Phase 2
 *
 * Note: This is an in-memory implementation. For production, use persistent storage.
 */
@Slf4j
@Service
public class APIKeyService {

    // In-memory storage (for production, use database)
    private final Map<String, APIKeyEntity> keyStore = new ConcurrentHashMap<>();
    private final Map<String, APIKeyUsage> usageTracker = new ConcurrentHashMap<>();

    /**
     * Create a new API key for a user with specified permissions.
     *
     * @param username Username associated with the key
     * @param permissions Set of permissions/roles
     * @param expiryDate Expiry date for the key
     * @return API key details (key is only shown once)
     */
    public APIKeyDetails createAPIKey(String username, Set<String> permissions, LocalDate expiryDate) {
        // Generate cryptographically secure API key
        String apiKey = generateSecureAPIKey();

        // Hash API key for storage (never store plaintext)
        String hashedKey = hashAPIKey(apiKey);

        // Store in database (in-memory for now)
        APIKeyEntity entity = APIKeyEntity.builder()
                .keyHash(hashedKey)
                .username(username)
                .permissions(permissions)
                .expiryDate(expiryDate)
                .createdAt(LocalDateTime.now())
                .revoked(false)
                .build();

        keyStore.put(hashedKey, entity);

        log.info("Created new API key for user: {}", username);

        // Return key ONCE (never shown again)
        return APIKeyDetails.builder()
                .apiKey(apiKey) // Only time plaintext is visible
                .username(username)
                .permissions(permissions)
                .expiryDate(expiryDate)
                .build();
    }

    /**
     * Validate an API key and return details if valid.
     *
     * @param apiKey The API key to validate
     * @return Optional containing key details if valid, empty otherwise
     */
    public Optional<APIKeyDetails> validateKey(String apiKey) {
        if (apiKey == null || apiKey.isEmpty()) {
            return Optional.empty();
        }

        String hashedKey = hashAPIKey(apiKey);

        APIKeyEntity entity = keyStore.get(hashedKey);
        if (entity == null) {
            log.debug("API key not found in store");
            return Optional.empty();
        }

        if (entity.isRevoked()) {
            log.warn("Attempted use of revoked API key for user: {}", entity.getUsername());
            return Optional.empty();
        }

        if (entity.isExpired()) {
            log.warn("Attempted use of expired API key for user: {}", entity.getUsername());
            return Optional.empty();
        }

        return Optional.of(APIKeyDetails.builder()
                .username(entity.getUsername())
                .permissions(entity.getPermissions())
                .expiryDate(entity.getExpiryDate())
                .build());
    }

    /**
     * Record usage of an API key.
     *
     * @param apiKey The API key used
     * @param endpoint The endpoint accessed
     */
    public void recordUsage(String apiKey, String endpoint) {
        String hashedKey = hashAPIKey(apiKey);

        usageTracker.compute(hashedKey, (key, usage) -> {
            if (usage == null) {
                usage = new APIKeyUsage();
            }
            usage.incrementUsage();
            usage.setLastUsed(LocalDateTime.now());
            usage.setLastEndpoint(endpoint);
            return usage;
        });

        log.debug("Recorded API key usage for endpoint: {}", endpoint);
    }

    /**
     * Revoke an API key.
     *
     * @param apiKey The API key to revoke
     * @return true if revoked successfully
     */
    public boolean revokeKey(String apiKey) {
        String hashedKey = hashAPIKey(apiKey);
        APIKeyEntity entity = keyStore.get(hashedKey);

        if (entity != null) {
            entity.setRevoked(true);
            log.info("Revoked API key for user: {}", entity.getUsername());
            return true;
        }

        return false;
    }

    /**
     * Generate a cryptographically secure API key.
     */
    private String generateSecureAPIKey() {
        SecureRandom random = new SecureRandom();
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return "kylin_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * Hash an API key using BCrypt.
     */
    private String hashAPIKey(String apiKey) {
        return BCrypt.hashpw(apiKey, BCrypt.gensalt(12));
    }

    /**
     * Inner class to track API key usage.
     */
    private static class APIKeyUsage {
        private long usageCount = 0;
        private LocalDateTime lastUsed;
        private String lastEndpoint;

        public void incrementUsage() {
            usageCount++;
        }

        public void setLastUsed(LocalDateTime lastUsed) {
            this.lastUsed = lastUsed;
        }

        public void setLastEndpoint(String lastEndpoint) {
            this.lastEndpoint = lastEndpoint;
        }
    }
}
