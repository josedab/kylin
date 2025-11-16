# RFC-0003: REST API Versioning and Backward Compatibility Strategy

**Status:** Draft
**Author:** Codebase Analysis Team
**Created:** 2024-11-16
**Based on commit:** [`6167a357`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147)

## Summary

Establish a comprehensive API versioning strategy for Kylin's REST APIs to enable backward-compatible evolution, support multiple API versions simultaneously, and provide clear deprecation paths for API consumers.

## Motivation

### Current State

Kylin currently has V2 controllers (`NQueryControllerV2`, `NModelControllerV2`) but lacks:
- Clear versioning strategy beyond "V2" suffix
- Formal deprecation process
- Version negotiation mechanism
- API lifecycle documentation

**Current pattern:**

```java
@RestController
@RequestMapping("/api")
public class NQueryControllerV2 extends NBasicController {
    @PostMapping("/query")
    public SQLResponse query(@RequestBody SQLRequest sqlRequest) {
        // Implementation
    }
}
```

### Problems

1. **No version in URL path** - `/api/query` instead of `/api/v2/query`
2. **Breaking changes risk** - Adding required fields breaks existing clients
3. **No deprecation mechanism** - No way to warn about upcoming changes
4. **Multiple versions hard** - Can't run v1, v2, v3 simultaneously
5. **No API contracts** - No OpenAPI/Swagger specification versioned alongside code

## Detailed Design

### 1. URL-based Versioning

**New structure:**

```
/api/v3/query          # Version 3 (future)
/api/v2/query          # Version 2 (current, maintain for 2 years)
/api/v1/query          # Version 1 (deprecated, sunset in 6 months)
/api/query             # Latest version (alias to v3)
```

**Code Reference:** Refactored controllers

```java
@RestController
@RequestMapping("/api/v2")
@ApiVersion(version = "2", deprecated = false)
public class QueryControllerV2 {

    @PostMapping("/query")
    @Operation(summary = "Execute SQL query", tags = {"query"})
    public SQLResponseV2 query(@RequestBody @Valid SQLRequestV2 request) {
        return queryService.query(request);
    }
}

@RestController
@RequestMapping("/api/v3")
@ApiVersion(version = "3", deprecated = false)
public class QueryControllerV3 {

    @PostMapping("/query")
    @Operation(summary = "Execute SQL query with enhanced features")
    public SQLResponseV3 query(@RequestBody @Valid SQLRequestV3 request) {
        // New implementation with additional features
        return queryServiceV3.query(request);
    }
}
```

### 2. Request/Response DTOs Versioned

**Separate DTOs per version:**

```java
// v2/request/SQLRequestV2.java
package org.apache.kylin.rest.v2.request;

@Data
public class SQLRequestV2 {
    @NotNull
    private String sql;

    @NotNull
    private String project;

    private Integer offset;
    private Integer limit;
}

// v3/request/SQLRequestV3.java
package org.apache.kylin.rest.v3.request;

@Data
public class SQLRequestV3 {
    @NotNull
    private String sql;

    @NotNull
    private String project;

    // New in v3
    private PaginationOptions pagination;  // Replaces offset/limit

    // New in v3
    private QueryOptions options;
}
```

### 3. API Deprecation Mechanism

**Custom annotation:**

```java
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface ApiDeprecated {
    String since();
    String sunsetDate();
    String replacedBy();
    String message() default "";
}
```

**Usage:**

```java
@RestController
@RequestMapping("/api/v1")
@ApiDeprecated(
    since = "5.0.0",
    sunsetDate = "2025-06-01",
    replacedBy = "/api/v2",
    message = "API v1 will be removed. Please migrate to v2."
)
public class QueryControllerV1 {

    @PostMapping("/query")
    public SQLResponseV1 query(@RequestBody SQLRequestV1 request) {
        // Add deprecation warning to response headers
        HttpServletResponse response = getCurrentResponse();
        response.addHeader("Deprecation", "true");
        response.addHeader("Sunset", "Mon, 1 Jun 2025 00:00:00 GMT");
        response.addHeader("Link", "</api/v2/query>; rel=\"successor-version\"");

        return legacyQueryService.query(request);
    }
}
```

### 4. OpenAPI Specification

**Generate versioned specs:**

```xml
<plugin>
    <groupId>org.springdoc</groupId>
    <artifactId>springdoc-openapi-maven-plugin</artifactId>
    <version>1.4</version>
    <executions>
        <execution>
            <id>generate-openapi-v2</id>
            <goals>
                <goal>generate</goal>
            </goals>
            <configuration>
                <apiDocsUrl>http://localhost:7070/api/v2/api-docs</apiDocsUrl>
                <outputFileName>openapi-v2.json</outputFileName>
            </configuration>
        </execution>
        <execution>
            <id>generate-openapi-v3</id>
            <goals>
                <goal>generate</goal>
            </goals>
            <configuration>
                <apiDocsUrl>http://localhost:7070/api/v3/api-docs</apiDocsUrl>
                <outputFileName>openapi-v3.json</outputFileName>
            </configuration>
        </execution>
    </executions>
</plugin>
```

### 5. API Lifecycle Policy

**Versioning policy:**

```
┌─────────────────────────────────────────────────────────────┐
│                    API Version Lifecycle                     │
├─────────────────────────────────────────────────────────────┤
│                                                               │
│  [Current]                                                   │
│    • Fully supported                                         │
│    • New features added                                      │
│    • Bug fixes                                               │
│    • Performance improvements                                │
│    • Minimum 2 years support after next version released     │
│                                                               │
│  [Deprecated]                                                │
│    • Bug fixes only (critical/security)                      │
│    • No new features                                         │
│    • Deprecation warnings in responses                       │
│    • Minimum 6 months notice before sunset                   │
│                                                               │
│  [Sunset]                                                    │
│    • Returns 410 Gone                                        │
│    • Redirect to successor version                           │
│    • Migration guide in error response                       │
│                                                               │
└─────────────────────────────────────────────────────────────┘
```

**Example timeline:**

```
2024-01-01: v3 released (current)
            v2 current → deprecated
            v1 deprecated → sunset announced

2024-07-01: v1 sunset (returns 410)

2026-01-01: v4 released (current)
            v3 current → deprecated
            v2 deprecated → sunset announced

2026-07-01: v2 sunset
```

## Implementation Plan

### Phase 1: Infrastructure (Weeks 1-2)
- [ ] Add SpringDoc OpenAPI dependencies
- [ ] Create versioned package structure
- [ ] Implement deprecation annotations and interceptors
- [ ] Create version selection middleware

### Phase 2: V3 API Design (Weeks 3-4)
- [ ] Design V3 DTOs with improvements
- [ ] Implement V3 controllers
- [ ] Generate OpenAPI v3 spec
- [ ] Create migration guide from v2 to v3

### Phase 3: Deprecation Process (Week 5-6)
- [ ] Mark v1 APIs as deprecated (if exists)
- [ ] Add deprecation headers to responses
- [ ] Update documentation with sunset dates
- [ ] Notify API consumers via mailing list

### Phase 4: Documentation (Week 7-8)
- [ ] Create versioning policy document
- [ ] Generate versioned API reference docs
- [ ] Create migration guides
- [ ] Update developer documentation

## Example Usage

**Client code (automatically handles versioning):**

```python
class KylinClient:
    def __init__(self, host, api_version="v2"):
        self.base_url = f"http://{host}:7070/kylin/api/{api_version}"

    def query(self, sql, project):
        response = requests.post(
            f"{self.base_url}/query",
            json={"sql": sql, "project": project}
        )

        # Check for deprecation warnings
        if "Deprecation" in response.headers:
            warnings.warn(
                f"API version is deprecated. "
                f"Sunset date: {response.headers.get('Sunset')}. "
                f"Please migrate to: {response.headers.get('Link')}"
            )

        return response.json()

# Usage
client = KylinClient("kylin-server", api_version="v2")
result = client.query("SELECT * FROM sales", "default")
```

## Backwards Compatibility

**Full backward compatibility:**
- Existing `/api/*` endpoints continue to work
- V2 supported for minimum 2 years after v3 release
- Deprecation warnings provide clear migration path
- No breaking changes within a version

## Success Metrics

- **Zero breaking changes** in supported API versions
- **100% OpenAPI spec coverage** for all endpoints
- **Migration completed** by 90% of clients within 6 months of new version
- **Clear deprecation notices** 6+ months before sunset

## References

- REST API Versioning: https://restfulapi.net/versioning/
- HTTP Deprecation header: https://datatracker.ietf.org/doc/html/draft-dalal-deprecation-header
- Current controllers: [`/src/query-server/`](https://github.com/apache/kylin/tree/6167a3577d6b95495fff3853ebe40e0f69020147/src/query-server/src/main/java/org/apache/kylin/rest/controller)
