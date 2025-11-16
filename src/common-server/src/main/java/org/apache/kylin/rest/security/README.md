# Security Hardening Implementation

This package implements RFC-0004: Security Hardening and Authentication Improvements.

## Overview

The security hardening implementation enhances Kylin's security posture with the following features:

1. **Rate Limiting** - Prevents brute force and DoS attacks
2. **API Key Authentication** - Enables programmatic access with API keys
3. **Enhanced Audit Logging** - Comprehensive security event logging
4. **SQL Injection Prevention** - Validates and sanitizes SQL queries
5. **Secrets Management** - Integration with external secrets management systems

## Components

### 1. Rate Limiting

**Class:** `RateLimitingInterceptor`

Implements rate limiting using Bucket4j with a token bucket algorithm.

**Default Configuration:**
- 100 requests per minute per user/IP
- Returns HTTP 429 (Too Many Requests) when limit exceeded
- Applies to all `/api/**` endpoints except health checks

**Usage:**
```java
// Rate limiting is automatically applied via SecurityHardeningConfig
// No code changes required
```

### 2. API Key Authentication

**Classes:**
- `APIKeyAuthenticationFilter` - Filter for API key validation
- `APIKeyService` - Service for managing API keys
- `APIKeyDetails` - API key details and metadata
- `APIKeyEntity` - Storage entity for API keys
- `APIKeyAuthenticationToken` - Spring Security authentication token

**Creating an API Key:**
```java
@Autowired
private APIKeyService apiKeyService;

// Create API key for a user
Set<String> permissions = Set.of("ROLE_USER", "ROLE_ANALYST");
LocalDate expiryDate = LocalDate.now().plusYears(1);

APIKeyDetails keyDetails = apiKeyService.createAPIKey(
    "username",
    permissions,
    expiryDate
);

// API key is only visible once
String apiKey = keyDetails.getApiKey(); // kylin_xxxxxxxxxxxxx
```

**Using an API Key:**
```bash
curl -H "X-API-Key: kylin_xxxxxxxxxxxxx" https://kylin-server/api/query
```

**Revoking an API Key:**
```java
apiKeyService.revokeKey(apiKey);
```

### 3. Enhanced Audit Logging

**Classes:**
- `SecurityAuditAspect` - AOP aspect for capturing security events
- `AuditLogService` - Service for logging audit events
- `AuditEvent` - Audit event data model
- `@Audited` - Annotation for marking methods to audit

**Automatic Auditing:**
The following events are automatically logged:
- Authentication success/failure
- Authorization failures (access denied)
- API key usage
- Rate limit violations

**Manual Auditing:**
```java
@Audited
public void sensitiveOperation(String param) {
    // This method will be automatically audited
    // Start, success, and failure events will be logged
}
```

**Audit Event Types:**
- `AUTH_SUCCESS` - Successful authentication
- `AUTH_FAILURE` - Failed authentication attempt
- `ACCESS_DENIED` - Authorization failure
- `SENSITIVE_OPERATION` - Sensitive operation started
- `OPERATION_SUCCESS` - Operation completed successfully
- `OPERATION_FAILURE` - Operation failed

**Viewing Audit Logs:**
```java
@Autowired
private AuditLogService auditLogService;

// Get recent audit events
List<AuditEvent> recentEvents = auditLogService.getRecentEvents(100);
```

### 4. SQL Injection Prevention

**Classes:**
- `SQLInjectionValidator` - Validates SQL queries for injection attacks
- `SQLInjectionException` - Exception thrown when injection detected

**Usage:**
```java
@Autowired
private SQLInjectionValidator sqlValidator;

public void executeQuery(String userProvidedSQL) {
    // Validate SQL before execution
    sqlValidator.validateSQL(userProvidedSQL);

    // Or validate that only SELECT queries are allowed
    sqlValidator.validateSelectOnly(userProvidedSQL);

    // Sanitize identifiers
    String tableName = sqlValidator.sanitizeIdentifier(userInput);

    // Execute query...
}
```

**Detected Patterns:**
- Multiple statements (stacked queries)
- DROP, DELETE, TRUNCATE operations
- UNION-based injection
- File operations (INTO OUTFILE, LOAD_FILE)
- System command execution (xp_cmdshell, exec)
- Comment-based injection
- Forbidden keywords (GRANT, REVOKE, SHUTDOWN)

### 5. Secrets Management

**Classes:**
- `SecretService` - Interface for secrets management
- `EnvironmentSecretService` - Environment variable implementation
- `SecretNotFoundException` - Exception for missing secrets

**Usage with Environment Variables:**
```java
@Autowired
private SecretService secretService;

// Retrieve secret
String dbPassword = secretService.getSecret("database.password");
// Looks for environment variable: KYLIN_SECRET_DATABASE_PASSWORD

// Check if secret exists
if (secretService.secretExists("api.key")) {
    String apiKey = secretService.getSecret("api.key");
}
```

**Setting Secrets (Environment):**
```bash
export KYLIN_SECRET_DATABASE_PASSWORD=mypassword
export KYLIN_SECRET_DATABASE_USERNAME=myuser
```

**Production Recommendation:**
For production, replace `EnvironmentSecretService` with:
- HashiCorp Vault
- AWS Secrets Manager
- Azure Key Vault
- Google Secret Manager

## Configuration

### Maven Dependencies

The following dependencies are required (already added to `pom.xml`):

```xml
<!-- Rate Limiting -->
<dependency>
    <groupId>com.bucket4j</groupId>
    <artifactId>bucket4j-core</artifactId>
    <version>8.7.0</version>
</dependency>

<!-- BCrypt for API key hashing -->
<dependency>
    <groupId>org.mindrot</groupId>
    <artifactId>jbcrypt</artifactId>
    <version>0.4</version>
</dependency>

<!-- Spring Boot Security & AOP -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-security</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-aop</artifactId>
</dependency>
```

### Spring Configuration

Security hardening is automatically configured via `SecurityHardeningConfig`.

To customize rate limits, extend the configuration:

```java
@Configuration
public class CustomSecurityConfig extends SecurityHardeningConfig {

    @Bean
    public RateLimitingInterceptor rateLimitingInterceptor() {
        // Custom rate limiting configuration
        return new CustomRateLimitingInterceptor();
    }
}
```

## Security Best Practices

1. **API Keys:**
   - Store API key hashes only, never plaintext
   - Use strong random generation (32+ bytes)
   - Set expiry dates on all keys
   - Rotate keys regularly
   - Revoke compromised keys immediately

2. **Rate Limiting:**
   - Adjust limits based on expected traffic
   - Monitor rate limit violations
   - Consider different limits for different endpoints

3. **Audit Logging:**
   - Review audit logs regularly
   - Alert on suspicious patterns
   - Retain logs for compliance requirements
   - Protect log files from tampering

4. **SQL Injection:**
   - Always validate user-provided SQL
   - Use parameterized queries when possible
   - Implement least privilege database access
   - Sanitize all identifiers

5. **Secrets Management:**
   - Never commit secrets to version control
   - Use external secrets management in production
   - Rotate secrets regularly
   - Limit access to secrets

## Monitoring and Alerts

### Recommended Metrics to Monitor:

1. **Rate Limiting:**
   - Rate limit violations per user/IP
   - 429 response rate

2. **Authentication:**
   - Failed authentication attempts
   - API key usage patterns
   - Expired/revoked key usage attempts

3. **Security Events:**
   - SQL injection attempts
   - Access denied events
   - Unusual audit patterns

### Example Alert Rules:

- Alert if failed auth attempts > 10 in 5 minutes
- Alert if SQL injection attempts detected
- Alert if rate limit violations spike
- Alert if revoked API key is used

## Migration Guide

### For Existing Deployments:

1. **Enable Features Gradually:**
   - Start with audit logging (passive)
   - Add SQL injection validation with warnings
   - Enable rate limiting with high limits
   - Roll out API keys to select users

2. **Test Thoroughly:**
   - Test rate limits with load testing
   - Validate SQL queries don't false-positive
   - Ensure API keys work with existing clients

3. **Monitor Impact:**
   - Watch for false positives
   - Adjust limits based on real usage
   - Review audit logs for issues

## Support

For issues or questions about security hardening:

1. Check the audit logs for security events
2. Review this documentation
3. Consult RFC-0004 for design decisions
4. File a security issue if vulnerability found

## References

- RFC-0004: Security Hardening and Authentication Improvements
- OWASP Top 10: https://owasp.org/www-project-top-ten/
- Bucket4j Documentation: https://bucket4j.com/
- Spring Security: https://spring.io/projects/spring-security
