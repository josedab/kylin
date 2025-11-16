# API Versioning Documentation

This directory contains documentation for Apache Kylin's REST API versioning strategy.

## Documents

### [API Versioning Policy](./API-VERSIONING-POLICY.md)

The official versioning policy document that defines:
- URL-based versioning strategy
- API lifecycle stages (Current, Deprecated, Sunset)
- Breaking vs non-breaking changes
- Deprecation process
- Timeline examples
- Client best practices

**Read this first** to understand the overall versioning strategy.

### [Migration Guide](./MIGRATION-GUIDE.md)

A practical guide for developers migrating between API versions:
- Step-by-step migration instructions
- Code examples in Python and Java
- Testing strategies
- Rollback plans
- Common issues and solutions
- Migration checklist

**Use this guide** when you need to update your client code to use a new API version.

## Quick Start

### For API Consumers

1. **Always specify the API version** in your URLs:
   ```
   https://kylin.example.com/kylin/api/v2/query
   ```

2. **Monitor deprecation headers** in API responses:
   ```
   Deprecation: true
   Sunset: Mon, 1 Jun 2025 00:00:00 GMT
   Link: </api/v3/query>; rel="successor-version"
   ```

3. **Subscribe** to the Apache Kylin mailing list for version announcements:
   - dev@kylin.apache.org

### For API Developers

1. **Use annotations** to mark API versions:
   ```java
   @RestController
   @RequestMapping("/api/v2/query")
   @ApiVersion(version = "2", deprecated = false)
   public class QueryControllerV2 { }
   ```

2. **Mark deprecated APIs** with `@ApiDeprecated`:
   ```java
   @ApiDeprecated(
       since = "5.0.0",
       sunsetDate = "2025-06-01",
       replacedBy = "/api/v2/query"
   )
   ```

3. **Follow the lifecycle policy** defined in the API Versioning Policy document.

## OpenAPI Documentation

Access the interactive API documentation:

- **Swagger UI**: `http://localhost:7070/kylin/swagger-ui.html`
- **OpenAPI Spec**: `http://localhost:7070/kylin/v3/api-docs`

API documentation is grouped by version:
- API v2 (Current)
- API v3 (Future)
- All APIs

## Implementation

The API versioning strategy is implemented using:

1. **Annotations**:
   - `@ApiVersion` - Marks controller with version
   - `@ApiDeprecated` - Marks deprecated endpoints

2. **Interceptor**:
   - `ApiDeprecationInterceptor` - Adds deprecation headers to responses

3. **Configuration**:
   - `OpenApiConfig` - Configures versioned OpenAPI documentation
   - `WebMvcConfig` - Registers the deprecation interceptor

## Related Resources

- **RFC-0003**: REST API Versioning Strategy (in `/analysis-output/rfcs/`)
- **Issue Tracker**: https://issues.apache.org/jira/browse/KYLIN
- **Mailing List**: dev@kylin.apache.org

## Version History

| Version | Status      | Release Date | Sunset Date |
|---------|-------------|--------------|-------------|
| v2      | Current     | 2023-01-01   | TBD         |
| v3      | Planned     | TBD          | -           |

---

**Last Updated**: 2024-11-16
**Implemented**: RFC-0003: REST API Versioning Strategy
