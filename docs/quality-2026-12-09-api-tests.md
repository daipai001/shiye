# API Controller Test Expansion (2026-12-09)

## Scope

Added HTTP-level controller tests around the highest-value user and admin APIs. These tests use standalone MockMvc with mocked services, so they verify routing, validation, authentication context, status codes, response envelopes, CSV headers, and service delegation without requiring MySQL or Redis.

### user-api

- `AuthControllerTest` (4): login success, invalid payload, rate-limited login, logout with `UserContext`.
- `ArticleControllerTest` (5): list filters/pagination, stats, URL collect, blank URL rejection, delete.
- `UsageControllerTest` (4): quota, CSV export, records pagination, summary window.
- `TeamControllerTest` (4): list, create, blank-name validation, dissolve.

### admin-api

- `AdminAuthControllerTest` (3): login, invalid payload, rate limit.
- `AdminUserControllerTest` (3): list filters, status update + audit, invalid status.
- `AdminUsageControllerTest` (2): list filters, CSV export.
- `AdminAuditControllerTest` (3): time-range filter, invalid date, CSV export.

**Total: 28 controller tests** (17 user-api, 11 admin-api).

## Results

- Backend test count: **158** (previously 130), all passing.
- JaCoCo instruction coverage:

| Module | Before | After |
|---|---:|---:|
| `shiye-common` | 73.1% | 73.1% |
| `shiye-user-api` | 19.8% | **21.1%** |
| `shiye-admin-api` | 22.9% | **26.9%** |
| Overall | — | **24.7%** |

Branch coverage: overall **21.6%**.

Coverage is still below the target for a mature API. The next high-value areas are:

1. `ChatController` SSE lifecycle and error events.
2. `BookmarkImportController` idempotency and duplicate handling.
3. `TeamController` member/role transitions.
4. `AdminImportController` and `AdminTaskController` state transitions.
5. `AdminModelController` and `AdminSettingsController` validation/secret masking.

## Verification

```bash
cd backend
mvn -B verify
```

Reports:

```text
shiye-user-api/target/site/jacoco/index.html
shiye-admin-api/target/site/jacoco/index.html
```
