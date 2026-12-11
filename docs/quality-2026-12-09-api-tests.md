# API Controller Test Expansion (2026-12-09)

## Scope

Added HTTP-level controller tests around the highest-value user and admin APIs. These tests use standalone MockMvc with mocked services, so they verify routing, validation, authentication context, status codes, response envelopes, CSV headers, and service delegation without requiring MySQL or Redis.

### user-api

- `AuthControllerTest` (4): login success, invalid payload, rate-limited login, logout with `UserContext`.
- `ArticleControllerTest` (5): list filters/pagination, stats, URL collect, blank URL rejection, delete.
- `ChatControllerTest` (4): SSE page/stream startup, team-scoped reservation, rate limit, validation.
- `BookmarkImportControllerTest` (6): create with idempotency key, empty-item validation, list, pause, retry, delete.
- `UsageControllerTest` (4): quota, CSV export, records pagination, summary window.
- `TeamControllerTest` (9): list/create/dissolve plus member role update, invalid role, remove member, transfer owner, leave.

### admin-api

- `AdminAuthControllerTest` (3): login, invalid payload, rate limit.
- `AdminUserControllerTest` (3): list filters, status update + audit, invalid status.
- `AdminImportControllerTest` (4): list, retry + audit, pause + audit, cancel + audit.
- `AdminTaskControllerTest` (3): task list, retry + audit, ingest-task list.
- `AdminUsageControllerTest` (2): list filters, CSV export.
- `AdminAuditControllerTest` (3): time-range filter, invalid date, CSV export.

**Total: 50 controller tests** (32 user-api, 18 admin-api).

## Results

- Backend test count: **180** (previously 130), all passing.
- JaCoCo instruction coverage:

| Module | Before | After |
|---|---:|---:|
| `shiye-common` | 73.1% | 73.1% |
| `shiye-user-api` | 19.8% | **22.2%** |
| `shiye-admin-api` | 22.9% | **29.4%** |
| Overall | — | **25.9%** |

Branch coverage: overall **21.7%**.

Coverage is still below the target for a mature API. The next high-value areas are:

1. Service-level chat/SSE failure and cancellation paths.
2. Bookmark import idempotency/duplicate handling beyond the controller contract.
3. Team role-transition business rules in `TeamServiceImpl`.
4. `AdminImportServiceImpl` and ingest task state transitions.
5. `AdminModelController` / `AdminSettingsController` validation and secret masking.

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
