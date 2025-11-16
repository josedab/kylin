# Apache Kylin REST API Versioning Policy

## Overview

This document defines the versioning policy for Apache Kylin REST APIs. The goal is to enable backward-compatible evolution of the API while providing clear deprecation paths for API consumers.

## Versioning Strategy

### URL-Based Versioning

Apache Kylin uses URL-based versioning for its REST APIs. The version is included in the URL path:

```
/api/v2/query          # Version 2 (current)
/api/v3/query          # Version 3 (future)
/api/query             # Latest version (alias to current stable version)
```

### Version Format

- Version numbers are integers (v1, v2, v3, etc.)
- Major versions are incremented for breaking changes
- The `/api/` prefix without a version number always points to the latest stable version

## API Lifecycle

Each API version goes through the following lifecycle stages:

### 1. Current

- **Status**: Fully supported
- **Support Level**:
  - New features added
  - Bug fixes
  - Performance improvements
  - Security updates
- **Duration**: Minimum 2 years after next version is released

### 2. Deprecated

- **Status**: Supported but discouraged
- **Support Level**:
  - Critical bug fixes only
  - Security updates
  - No new features
- **Duration**: Minimum 6 months notice before sunset
- **Indicators**:
  - `Deprecation: true` header in responses
  - `Sunset` header with sunset date
  - `Link` header pointing to replacement version
  - Warnings in logs

### 3. Sunset

- **Status**: No longer available
- **Response**: Returns `410 Gone`
- **Headers**:
  - `Link` header pointing to successor version
  - Migration guide in error response

## Version Timeline Example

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

## Breaking vs Non-Breaking Changes

### Non-Breaking Changes (Allowed in Current Version)

- Adding new endpoints
- Adding optional request parameters
- Adding new response fields
- Adding new enum values (if handled gracefully)
- Improving performance
- Bug fixes
- Security updates

### Breaking Changes (Require New Version)

- Removing endpoints
- Removing request/response fields
- Making optional parameters required
- Changing response structure
- Changing status codes
- Changing authentication/authorization
- Renaming fields

## Deprecation Process

### Step 1: Announcement (T-0)

1. Update API documentation
2. Add `@ApiDeprecated` annotation to endpoint
3. Announce on mailing lists
4. Update migration guide

### Step 2: Deprecation Headers (T-0)

API responses include:

```http
Deprecation: true
Sunset: Mon, 1 Jun 2025 00:00:00 GMT
Link: </api/v3/query>; rel="successor-version"
X-API-Deprecation-Message: This endpoint is deprecated. Please migrate to v3.
X-API-Deprecated-Since: 5.0.0
```

### Step 3: Migration Period (T+0 to T+6 months)

- Minimum 6 months for clients to migrate
- Support available for migration assistance
- Regular reminders via mailing lists

### Step 4: Sunset (T+6 months)

- API returns `410 Gone`
- Response includes link to successor and migration guide
- Code can be removed in next major release

## API Versioning Annotations

### @ApiVersion

Marks a controller with its API version:

```java
@RestController
@RequestMapping("/api/v2/query")
@ApiVersion(version = "2", deprecated = false, description = "Query API v2")
public class QueryControllerV2 {
    // ...
}
```

### @ApiDeprecated

Marks an endpoint or controller as deprecated:

```java
@RestController
@RequestMapping("/api/v1/query")
@ApiDeprecated(
    since = "5.0.0",
    sunsetDate = "2025-06-01",
    replacedBy = "/api/v2/query",
    message = "API v1 will be removed. Please migrate to v2."
)
public class QueryControllerV1 {
    // ...
}
```

## Client Best Practices

### 1. Always Specify Version

```python
# Good
response = requests.post("https://kylin.example.com/kylin/api/v2/query", ...)

# Avoid - version may change unexpectedly
response = requests.post("https://kylin.example.com/kylin/api/query", ...)
```

### 2. Monitor Deprecation Headers

```python
response = requests.post(url, ...)

if "Deprecation" in response.headers:
    sunset = response.headers.get("Sunset")
    replacement = response.headers.get("Link")
    logger.warning(f"API deprecated. Sunset: {sunset}. Use: {replacement}")
```

### 3. Plan for Migration

- Subscribe to Kylin mailing lists for announcements
- Test new API versions in staging before migration
- Update clients well before sunset date
- Monitor logs for deprecation warnings

## OpenAPI Documentation

Versioned OpenAPI specifications are available at:

- **All versions**: `/kylin/v3/api-docs`
- **API v2**: `/kylin/v3/api-docs` (group: API v2)
- **API v3**: `/kylin/v3/api-docs` (group: API v3)
- **Swagger UI**: `/kylin/swagger-ui.html`

## Support and Questions

- **Mailing List**: dev@kylin.apache.org
- **Documentation**: https://kylin.apache.org/docs/
- **Issue Tracker**: https://issues.apache.org/jira/browse/KYLIN

## Version History

| Version | Release Date | Status      | Sunset Date |
|---------|-------------|-------------|-------------|
| v2      | 2023-01-01  | Current     | TBD         |
| v3      | TBD         | Planned     | -           |

---

**Last Updated**: 2024-11-16
**RFC**: RFC-0003: REST API Versioning Strategy
