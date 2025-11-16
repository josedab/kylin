# RFC-0004: Security Hardening and Authentication Improvements

**Status:** Draft
**Author:** Codebase Analysis Team
**Created:** 2024-11-16
**Based on commit:** [`6167a357`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147)

## Summary

Enhance Kylin's security posture by implementing rate limiting, API key authentication, audit logging improvements, SQL injection prevention, and secrets management best practices.

## Motivation

### Current State

**Code Reference:** [`SecurityConfig.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/common-server/src/main/java/org/apache/kylin/rest/config/SecurityConfig.java)

Current security features:
- Basic and form-based authentication
- Spring Security RBAC
- Column-level authorization hooks
- CSRF protection disabled for API endpoints

### Security Gaps

1. **No rate limiting** - Vulnerable to brute force and DoS
2. **No API key authentication** - Only username/password or session cookies
3. **Limited audit logging** - Not all security events logged
4. **SQL injection risk** - User-provided SQL executed directly
5. **Secrets in config files** - Passwords stored in plaintext/properties
6. **No request signing** - Can't verify request authenticity
7. **Missing security headers** - CSP, HSTS, X-Frame-Options not enforced

## Detailed Design

### 1. Rate Limiting

**Add Bucket4j dependency:**

```xml
<dependency>
    <groupId>com.github.vladimir-bukhtoyarov</groupId>
    <artifactId>bucket4j-core</artifactId>
    <version>8.7.0</version>
</dependency>
```

**Implementation:**

```java
@Component
public class RateLimitingInterceptor implements HandlerInterceptor {

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    @Override
    public boolean preHandle(HttpServletRequest request,
                            HttpServletResponse response,
                            Object handler) throws Exception {

        String identifier = getClientIdentifier(request);
        Bucket bucket = getBucket(identifier);

        if (bucket.tryConsume(1)) {
            return true;  // Allow request
        } else {
            // Rate limit exceeded
            response.setStatus(429);  // Too Many Requests
            response.setHeader("X-Rate-Limit-Retry-After-Seconds", "60");
            response.setHeader("X-Rate-Limit-Limit", "100");

            JSONObject error = new JSONObject();
            error.put("error", "Rate limit exceeded");
            error.put("retryAfter", 60);

            response.getWriter().write(error.toString());
            return false;
        }
    }

    private Bucket getBucket(String identifier) {
        return buckets.computeIfAbsent(identifier, k -> createBucket());
    }

    private Bucket createBucket() {
        // 100 requests per minute per user/IP
        Bandwidth limit = Bandwidth.builder()
            .capacity(100)
            .refillGreedy(100, Duration.ofMinutes(1))
            .build();

        return Bucket.builder()
            .addLimit(limit)
            .build();
    }

    private String getClientIdentifier(HttpServletRequest request) {
        // Use authenticated user if available, else IP address
        String user = request.getUserPrincipal() != null
            ? request.getUserPrincipal().getName()
            : getClientIP(request);

        return user;
    }
}
```

### 2. API Key Authentication

**New authentication filter:**

```java
@Component
public class APIKeyAuthenticationFilter extends OncePerRequestFilter {

    private static final String API_KEY_HEADER = "X-API-Key";

    @Autowired
    private APIKeyService apiKeyService;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                   HttpServletResponse response,
                                   FilterChain chain) throws ServletException, IOException {

        String apiKey = request.getHeader(API_KEY_HEADER);

        if (apiKey != null) {
            // Validate API key
            Optional<APIKeyDetails> details = apiKeyService.validateKey(apiKey);

            if (details.isPresent()) {
                // Set authentication context
                APIKeyDetails keyDetails = details.get();
                Authentication auth = new APIKeyAuthenticationToken(
                    keyDetails.getUsername(),
                    apiKey,
                    keyDetails.getAuthorities()
                );

                SecurityContextHolder.getContext().setAuthentication(auth);

                // Track API key usage
                apiKeyService.recordUsage(apiKey, request.getRequestURI());
            } else {
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED,
                    "Invalid API key");
                return;
            }
        }

        chain.doFilter(request, response);
    }
}
```

**API Key Management:**

```java
@Service
public class APIKeyService {

    public APIKeyDetails createAPIKey(String username,
                                     Set<String> permissions,
                                     LocalDate expiryDate) {
        // Generate cryptographically secure API key
        String apiKey = generateSecureAPIKey();

        // Hash API key for storage (never store plaintext)
        String hashedKey = hashAPIKey(apiKey);

        // Store in database
        APIKeyEntity entity = APIKeyEntity.builder()
            .keyHash(hashedKey)
            .username(username)
            .permissions(permissions)
            .expiryDate(expiryDate)
            .createdAt(LocalDateTime.now())
            .build();

        repository.save(entity);

        // Return key ONCE (never shown again)
        return APIKeyDetails.builder()
            .apiKey(apiKey)  // Only time plaintext is visible
            .username(username)
            .expiryDate(expiryDate)
            .build();
    }

    public Optional<APIKeyDetails> validateKey(String apiKey) {
        String hashedKey = hashAPIKey(apiKey);

        return repository.findByKeyHash(hashedKey)
            .filter(entity -> !entity.isExpired())
            .filter(entity -> !entity.isRevoked())
            .map(entity -> APIKeyDetails.builder()
                .username(entity.getUsername())
                .authorities(entity.getAuthorities())
                .build());
    }

    private String generateSecureAPIKey() {
        SecureRandom random = new SecureRandom();
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return "kylin_" + Base64.getUrlEncoder().encodeToString(bytes);
    }

    private String hashAPIKey(String apiKey) {
        return BCrypt.hashpw(apiKey, BCrypt.gensalt(12));
    }
}
```

### 3. Enhanced Audit Logging

**Comprehensive security audit log:**

```java
@Aspect
@Component
public class SecurityAuditAspect {

    @Autowired
    private AuditLogService auditLogService;

    // Log all authentication attempts
    @AfterReturning(
        pointcut = "execution(* org.springframework.security.authentication.AuthenticationManager.authenticate(..))",
        returning = "auth"
    )
    public void logSuccessfulAuth(Authentication auth) {
        auditLogService.log(AuditEvent.builder()
            .eventType("AUTH_SUCCESS")
            .username(auth.getName())
            .timestamp(Instant.now())
            .details(Map.of("authorities", auth.getAuthorities()))
            .build());
    }

    @AfterThrowing(
        pointcut = "execution(* org.springframework.security.authentication.AuthenticationManager.authenticate(..))",
        throwing = "ex"
    )
    public void logFailedAuth(AuthenticationException ex) {
        auditLogService.log(AuditEvent.builder()
            .eventType("AUTH_FAILURE")
            .timestamp(Instant.now())
            .details(Map.of("reason", ex.getMessage()))
            .severity("WARNING")
            .build());
    }

    // Log authorization failures
    @AfterThrowing(
        pointcut = "execution(* org.apache.kylin.rest..*Controller.*(..))",
        throwing = "ex"
    )
    public void logAccessDenied(AccessDeniedException ex) {
        String username = SecurityContextHolder.getContext()
            .getAuthentication().getName();

        auditLogService.log(AuditEvent.builder()
            .eventType("ACCESS_DENIED")
            .username(username)
            .resource(getResourceName())
            .timestamp(Instant.now())
            .severity("WARNING")
            .build());
    }

    // Log sensitive operations
    @Around("@annotation(Audited)")
    public Object logSensitiveOperation(ProceedingJoinPoint joinPoint) throws Throwable {
        String username = getCurrentUsername();
        String operation = joinPoint.getSignature().getName();

        auditLogService.log(AuditEvent.builder()
            .eventType("SENSITIVE_OPERATION")
            .username(username)
            .operation(operation)
            .parameters(maskSensitiveData(joinPoint.getArgs()))
            .timestamp(Instant.now())
            .build());

        try {
            Object result = joinPoint.proceed();

            auditLogService.log(AuditEvent.builder()
                .eventType("OPERATION_SUCCESS")
                .username(username)
                .operation(operation)
                .timestamp(Instant.now())
                .build());

            return result;

        } catch (Exception e) {
            auditLogService.log(AuditEvent.builder()
                .eventType("OPERATION_FAILURE")
                .username(username)
                .operation(operation)
                .error(e.getMessage())
                .timestamp(Instant.now())
                .severity("ERROR")
                .build());

            throw e;
        }
    }
}
```

### 4. SQL Injection Prevention

**SQL validation and sanitization:**

```java
@Component
public class SQLInjectionValidator {

    private static final List<String> DANGEROUS_PATTERNS = Arrays.asList(
        "(?i).*;\\s*DROP\\s+",
        "(?i).*;\\s*DELETE\\s+",
        "(?i).*;\\s*TRUNCATE\\s+",
        "(?i).*;\\s*UPDATE\\s+.*--",
        "(?i)UNION\\s+ALL\\s+SELECT",
        "(?i)INTO\\s+OUTFILE",
        "(?i)LOAD_FILE\\s*\\(",
        "(?i)xp_cmdshell"
    );

    public void validateSQL(String sql) throws SQLInjectionException {
        // Check for dangerous patterns
        for (String pattern : DANGEROUS_PATTERNS) {
            if (sql.matches(".*" + pattern + ".*")) {
                throw new SQLInjectionException(
                    "SQL contains potentially dangerous pattern: " + pattern
                );
            }
        }

        // Additional validation: parse SQL and check structure
        try {
            SqlNode sqlNode = SqlParser.create(sql).parseQuery();

            // Validate no nested data modification
            validateNoDataModification(sqlNode);

        } catch (Exception e) {
            throw new SQLInjectionException("Invalid SQL syntax", e);
        }
    }

    private void validateNoDataModification(SqlNode node) {
        // Ensure only SELECT queries allowed (no INSERT, UPDATE, DELETE)
        if (!(node instanceof SqlSelect)) {
            throw new SQLInjectionException(
                "Only SELECT queries are allowed"
            );
        }
    }
}
```

### 5. Secrets Management

**Integrate with Spring Cloud Vault or AWS Secrets Manager:**

```java
@Configuration
@EnableVaultRepositories
public class VaultConfig {

    @Bean
    public VaultTemplate vaultTemplate() {
        VaultEndpoint endpoint = new VaultEndpoint();
        endpoint.setHost(getVaultHost());
        endpoint.setPort(getVaultPort());

        VaultTemplate template = new VaultTemplate(
            endpoint,
            new TokenAuthentication(getVaultToken())
        );

        return template;
    }
}

@Service
public class SecretService {

    @Autowired
    private VaultTemplate vaultTemplate;

    public String getSecret(String key) {
        VaultResponse response = vaultTemplate.read("secret/kylin/" + key);
        return response.getData().get("value").toString();
    }

    public DataSourceConfig getDatabaseConfig() {
        return DataSourceConfig.builder()
            .url(getSecret("database-url"))
            .username(getSecret("database-username"))
            .password(getSecret("database-password"))
            .build();
    }
}
```

## Implementation Plan

### Phase 1: Rate Limiting (Weeks 1-2)
- [ ] Add rate limiting dependencies
- [ ] Implement rate limiting interceptor
- [ ] Configure per-endpoint limits
- [ ] Add rate limit monitoring

### Phase 2: API Key Authentication (Weeks 3-4)
- [ ] Design API key schema
- [ ] Implement key generation and validation
- [ ] Create API key management endpoints
- [ ] Document API key usage

### Phase 3: Enhanced Auditing (Week 5-6)
- [ ] Implement comprehensive audit logging
- [ ] Create audit log storage
- [ ] Add audit log query APIs
- [ ] Create security dashboard

### Phase 4: SQL Injection Prevention (Week 7)
- [ ] Implement SQL validation
- [ ] Add to query pipeline
- [ ] Test with malicious inputs
- [ ] Document security measures

### Phase 5: Secrets Management (Week 8)
- [ ] Integrate Vault or Secrets Manager
- [ ] Migrate sensitive configs
- [ ] Update deployment docs
- [ ] Security audit

## Success Metrics

- **Zero SQL injection vulnerabilities** in security audit
- **99.9% legitimate requests** pass rate limiting
- **100% sensitive operations** logged in audit trail
- **All secrets** externalized from config files

## References

- OWASP Top 10: https://owasp.org/www-project-top-ten/
- Current security config: [`SecurityConfig.java`](https://github.com/apache/kylin/blob/6167a3577d6b95495fff3853ebe40e0f69020147/src/common-server/src/main/java/org/apache/kylin/rest/config/SecurityConfig.java)
