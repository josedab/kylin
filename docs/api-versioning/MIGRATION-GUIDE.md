# API Versioning Migration Guide

## Overview

This guide helps developers migrate between different versions of the Apache Kylin REST API.

## URL Changes

### Before (Pre-Versioning)

APIs were accessed without explicit version numbers:

```
POST /kylin/api/query
GET  /kylin/api/models
```

### After (With Versioning)

APIs now include version numbers in the URL:

```
POST /kylin/api/v2/query
GET  /kylin/api/v2/models
```

## Migrating to Versioned APIs

### Step 1: Update Base URLs

Update all API client code to include the version number.

#### Python Example

**Before:**

```python
import requests

class KylinClient:
    def __init__(self, host):
        self.base_url = f"http://{host}:7070/kylin/api"

    def query(self, sql, project):
        response = requests.post(
            f"{self.base_url}/query",
            json={"sql": sql, "project": project}
        )
        return response.json()
```

**After:**

```python
import requests
import warnings

class KylinClient:
    def __init__(self, host, api_version="v2"):
        self.api_version = api_version
        self.base_url = f"http://{host}:7070/kylin/api/{api_version}"

    def query(self, sql, project):
        response = requests.post(
            f"{self.base_url}/query",
            json={"sql": sql, "project": project}
        )

        # Check for deprecation warnings
        self._check_deprecation(response)

        return response.json()

    def _check_deprecation(self, response):
        if "Deprecation" in response.headers:
            sunset = response.headers.get("Sunset", "unknown")
            replacement = response.headers.get("Link", "")
            warnings.warn(
                f"API version {self.api_version} is deprecated. "
                f"Sunset date: {sunset}. "
                f"Please migrate to: {replacement}"
            )
```

#### Java Example

**Before:**

```java
public class KylinClient {
    private final String baseUrl;

    public KylinClient(String host) {
        this.baseUrl = "http://" + host + ":7070/kylin/api";
    }

    public SQLResponse query(String sql, String project) {
        String url = baseUrl + "/query";
        // ... make request
    }
}
```

**After:**

```java
public class KylinClient {
    private final String baseUrl;
    private final String apiVersion;

    public KylinClient(String host, String apiVersion) {
        this.apiVersion = apiVersion;
        this.baseUrl = "http://" + host + ":7070/kylin/api/" + apiVersion;
    }

    public KylinClient(String host) {
        this(host, "v2");  // Default to v2
    }

    public SQLResponse query(String sql, String project) {
        String url = baseUrl + "/query";
        HttpResponse response = // ... make request
        checkDeprecation(response);
        return parseResponse(response);
    }

    private void checkDeprecation(HttpResponse response) {
        if (response.containsHeader("Deprecation")) {
            String sunset = response.getFirstHeader("Sunset").getValue();
            String replacement = response.getFirstHeader("Link").getValue();
            logger.warn("API version {} is deprecated. Sunset: {}. Use: {}",
                apiVersion, sunset, replacement);
        }
    }
}
```

### Step 2: Handle Response Format Changes

While we maintain backward compatibility within a version, be prepared to handle new fields in responses.

**Good Practice:**

```python
# Don't assume fixed field set
response = client.query("SELECT * FROM table", "project")
data = response.get("data", [])  # Use .get() with defaults

# Be flexible with new fields
for row in data:
    value = row.get("field_name", None)
    if value is not None:
        # Process value
```

**Avoid:**

```python
# Don't rely on exact field count
response = client.query("SELECT * FROM table", "project")
field1, field2 = response  # Breaks if new fields added
```

### Step 3: Update Tests

Update integration tests to use versioned endpoints:

```python
import unittest

class TestKylinAPI(unittest.TestCase):
    def setUp(self):
        self.client = KylinClient("localhost", api_version="v2")

    def test_query(self):
        result = self.client.query("SELECT 1", "default")
        self.assertIsNotNone(result)
```

### Step 4: Monitor Logs

Configure logging to capture deprecation warnings:

```python
import logging

# Configure logging
logging.basicConfig(level=logging.WARNING)
logger = logging.getLogger(__name__)

# Warnings will now appear in logs
client = KylinClient("localhost", "v2")
result = client.query("SELECT 1", "default")
```

## Breaking Changes Between Versions

### v1 to v2 (Example)

If v1 existed and you're migrating to v2:

#### Query Endpoint

**v1:**
```
POST /api/query
{
    "sql": "SELECT * FROM sales",
    "project": "default"
}
```

**v2:**
```
POST /api/v2/query
{
    "sql": "SELECT * FROM sales",
    "project": "default"
}
```

Note: The request/response format remains the same, only the URL changes.

## Testing Migration

### Parallel Testing

Run both old and new versions in parallel during migration:

```python
class KylinClient:
    def __init__(self, host, api_version="v2", test_mode=False):
        self.api_version = api_version
        self.test_mode = test_mode
        self.base_url = f"http://{host}:7070/kylin/api/{api_version}"

    def query(self, sql, project):
        result = self._make_request("query", {"sql": sql, "project": project})

        if self.test_mode:
            # Compare with previous version
            self._compare_with_previous_version(sql, project, result)

        return result
```

### Gradual Rollout

1. **Week 1**: Update client libraries, keep using old version
2. **Week 2**: Test new version in staging environment
3. **Week 3**: Rollout to 10% of production traffic
4. **Week 4**: Rollout to 50% of production traffic
5. **Week 5**: Rollout to 100% of production traffic

## Rollback Plan

Always have a rollback plan:

```python
class KylinClient:
    def __init__(self, host, api_version="v2", fallback_version="v1"):
        self.api_version = api_version
        self.fallback_version = fallback_version
        self.host = host

    def query(self, sql, project):
        try:
            return self._query_with_version(sql, project, self.api_version)
        except Exception as e:
            logger.error(f"Failed with {self.api_version}, falling back to {self.fallback_version}")
            return self._query_with_version(sql, project, self.fallback_version)
```

## Common Issues and Solutions

### Issue 1: 404 Not Found

**Symptom**: Getting 404 errors after updating client

**Cause**: URL doesn't include version number

**Solution**:
```python
# Wrong
url = "http://kylin:7070/kylin/api/query"

# Correct
url = "http://kylin:7070/kylin/api/v2/query"
```

### Issue 2: Unexpected Fields in Response

**Symptom**: JSON parsing errors or unexpected data

**Cause**: New fields added to response

**Solution**: Use flexible JSON parsing
```python
# Good
data = response.get("data", [])

# Bad
data = response["data"]  # Throws KeyError if field missing
```

### Issue 3: Deprecation Warnings

**Symptom**: Seeing deprecation headers in responses

**Action Required**:
1. Check sunset date
2. Plan migration to new version
3. Test new version in staging
4. Update production before sunset

## Getting Help

- **Documentation**: Check the [API Versioning Policy](./API-VERSIONING-POLICY.md)
- **Mailing List**: dev@kylin.apache.org
- **Issue Tracker**: https://issues.apache.org/jira/browse/KYLIN

## Checklist

Use this checklist when migrating between API versions:

- [ ] Updated base URLs to include version number
- [ ] Updated all API client code
- [ ] Updated tests to use versioned endpoints
- [ ] Added deprecation warning handling
- [ ] Tested in staging environment
- [ ] Prepared rollback plan
- [ ] Updated documentation
- [ ] Notified all API consumers
- [ ] Monitored logs for errors
- [ ] Verified all integrations work

---

**Last Updated**: 2024-11-16
**Related**: [API Versioning Policy](./API-VERSIONING-POLICY.md)
