# ADR-0010: Error model: RFC 9457 problem details and the error-code catalogue

- **Status:** Proposed
- **Date:** 2026-11-28
- **Deciders:** @pranavg18 (R3 owner); reviewed in the PR
- **Requirements:** NFR-USE-1, NFR-SEC-1, NFR-SEC-2, NFR-SEC-4, NFR-SEC-5, NFR-DOC-1, FR-1.1,
  FR-1.2, FR-1.5, FR-1.6, FR-1.7, FR-2.2 to FR-2.6, FR-2.9, FR-3.4, FR-4.2 to FR-4.4, FR-5.6
- **Issue / PR:** #34 (T2.9)

## Context

Every error response uses the RFC 9457 `application/problem+json` format with a stable,
machine-readable `code` (SRS 3.1, NFR-USE-1). The SRS names the codes for its own cases and gives
defaults for the rest. Where section 4 names no code:

- invalid input → 400 `VALIDATION_FAILED`;
- an unknown user, wallet or transaction → 404 `USER_NOT_FOUND`, `WALLET_NOT_FOUND` or
  `TRANSACTION_NOT_FOUND`;
- a missing or invalid admin token → 401 `ADMIN_TOKEN_INVALID`;
- an unexpected error → 500 `INTERNAL_ERROR`.

Errors must not expose stack traces, SQL or class names (NFR-SEC-5).

This ADR records what the SRS leaves open. It covers the exact shape of a problem (`type`,
`title`, `detail`, `instance`, and whether validation errors list their fields), the full
catalogue including codes for HTTP-level errors the SRS doesn't name, which 400 wins when several
inputs are wrong, and how the code is structured so every path produces a catalogued problem.

Decisions already made that this ADR must fit:

- **ADR-0007:** stored responses (201, 404, 409, 422) are replayed byte for byte, problems
  included. A duplicate `Idempotency-Key` header is 400 `IDEMPOTENCY_KEY_INVALID`. The admin token
  and input validation run before the idempotency service, so neither creates a record.
- **ADR-0006:** only `40001`/`40P01` are retried, and then 503 `CONCURRENCY_RETRY_EXHAUSTED`.
  Overflow aborts with a 500 (NFR-SEC-2). A Hikari pool-wait timeout isn't retried.
- **ADR-0008:** the append-only triggers raise `P0001`, which the application never causes on
  purpose. `HASH_CHAIN_BROKEN` is the reconciliation discrepancy for a broken chain.
- **ADR-0011:** the admin-token check runs in a servlet filter, outside Spring MVC.

## Options considered

**A. The `type` member** ([[rfc-9457-problem-details]])

1. **`about:blank` everywhere, with only `code` to tell errors apart.** RFC 9457 says
   `about:blank` means "no additional semantics beyond that of the HTTP status code", which is
   wrong for us, and the `type` would no longer be the primary identifier the RFC asks for.
2. **An absolute URI per code** (`https://<host>/problems/...`). The RFC recommends absolute URIs
   "when possible". But our host differs between local runs, CI and any later deployment, so
   there is no single absolute URI to use.
3. **A relative URI with the full path per code** (`/problems/insufficient-funds`). The RFC allows
   this as long as the full path is included. It is stable across hosts and replays, and it maps
   one-to-one onto `code`. *(Chosen.)*
4. **A `tag:` URI.** Allowed, but never resolvable, and it needs an authority (a domain or email
   address) that the project doesn't own.

**B. Field-level validation details**

1. **One `detail` string only.** The client can't tell which field failed without parsing prose,
   which the RFC warns against.
2. **An `errors` extension on `VALIDATION_FAILED`, shaped like RFC 9457's own validation example**
   (`detail` plus a JSON `pointer`). *(Chosen.)* NFR-SEC-1 doesn't require it, so this goes
   beyond the SRS minimum, but it is the RFC's pattern and costs one mapper.

**C. HTTP-level errors the SRS doesn't name** (unknown route, wrong method, wrong media type)

1. **Fold them into 400 `VALIDATION_FAILED`.** One code fewer, but the HTTP status would be wrong,
   and generic HTTP software relies on the status code (RFC 9457 §3.1.2).
2. **Keep Spring's statuses (404, 405, 406, 415) and give each a catalogued code.** *(Chosen.)*
   They are added to the catalogue here, as the plan asks ADR-0010 to give the full list.

## Decision

### 1. Problem shape

Every error response has `Content-Type: application/problem+json` and this body:

| Member | Rule |
|---|---|
| `type` | `/problems/` + the code in lower case with `-` for `_` (e.g. `/problems/insufficient-funds`). Fixed per code |
| `title` | Fixed per code, from the catalogue below. Never changes between occurrences (RFC 9457 §3.1.3) |
| `status` | The HTTP status, always equal to the real response status (RFC 9457 §3.1.2) |
| `detail` | A short English sentence for a person, about this occurrence. It may repeat IDs or values the client sent, but never stack traces, SQL, class names, library messages or internal state (NFR-SEC-5). Clients must not parse it |
| `instance` | **Omitted.** We don't rely on Spring's default, which changes in Spring Framework 7.1 ([[rfc-9457-problem-details]]) |
| `code` | Required extension. The stable identifier clients and tests branch on (NFR-USE-1) |
| `errors` | Only on `VALIDATION_FAILED`, as in §3 |

No other members. In particular, `INSUFFICIENT_FUNDS` doesn't carry the balance, because the
client can read the wallet anyway (SRS 2.3).

Example:

```json
{
  "type": "/problems/insufficient-funds",
  "title": "Insufficient funds",
  "status": 422,
  "detail": "The source wallet's balance is less than amountMinor.",
  "code": "INSUFFICIENT_FUNDS"
}
```

Success responses keep `application/json`. A problem is sent as `application/problem+json` even
if the client's `Accept` lists only `application/json`, which RFC 9457 allows. Stored problems are
replayed exactly as first sent (ADR-0007), so changing a `title` or `type` later only affects new
responses.

### 2. The catalogue

`Stored` says whether ADR-0007 keeps the response for replay (FR-2.6). It applies only to the
three money-moving endpoints.

| Code | Status | Title | When | Stored |
|---|---|---|---|---|
| `VALIDATION_FAILED` | 400 | Request validation failed | Any invalid input that has no code of its own: malformed JSON, unknown or missing field, wrong type, out-of-range value, malformed UUID in the path, bad cursor or page size, unsupported or non-ISO currency (NFR-SEC-1, NFR-SEC-2, FR-1.1, FR-1.2, FR-1.5) | No |
| `IDEMPOTENCY_KEY_MISSING` | 400 | Idempotency-Key header is missing | No `Idempotency-Key` header on a money-moving `POST` (FR-2.2) | No |
| `IDEMPOTENCY_KEY_INVALID` | 400 | Idempotency-Key header is invalid | Empty, longer than 255, outside printable ASCII, or sent more than once (FR-2.2, ADR-0007) | No |
| `ADMIN_TOKEN_INVALID` | 401 | Admin token is missing or invalid | Admin route without a matching `X-Admin-Token`, or `ADMIN_TOKEN` unset (NFR-SEC-4, ADR-0011) | No |
| `USER_NOT_FOUND` | 404 | User not found | Unknown user ID (FR-1.2) | n/a |
| `WALLET_NOT_FOUND` | 404 | Wallet not found | Unknown wallet, or a system account named by the client (FR-1.4, FR-1.5, FR-1.6, FR-1.7, FR-2.9) | Yes |
| `TRANSACTION_NOT_FOUND` | 404 | Transaction not found | Unknown transaction ID (FR-4.2, FR-4.7) | Yes |
| `NOT_FOUND` | 404 | Resource not found | No route matches the path | No |
| `METHOD_NOT_ALLOWED` | 405 | Method not allowed | The path exists but not for this method. The response includes `Allow` | No |
| `NOT_ACCEPTABLE` | 406 | Not acceptable | `Accept` rules out every type the endpoint can produce. The problem is still sent as `application/problem+json` | No |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | Unsupported media type | A body with a `Content-Type` other than `application/json` | No |
| `EMAIL_ALREADY_EXISTS` | 409 | Email already exists | Duplicate email, ignoring case (FR-1.1) | n/a |
| `WALLET_ALREADY_EXISTS` | 409 | Wallet already exists | Second wallet for the same user and currency (FR-1.2) | n/a |
| `ALREADY_REVERSED` | 409 | Transaction already reversed | The transaction already has a reversal (FR-4.3) | Yes |
| `IDEMPOTENCY_REQUEST_IN_PROGRESS` | 409 | Request with this key is in progress | Another request with the same key is still running (FR-2.5) | No |
| `SAME_WALLET` | 422 | Source and destination are the same | Transfer to the source wallet (FR-2.9) | Yes |
| `CURRENCY_MISMATCH` | 422 | Currency does not match the wallet | Request currency differs from a wallet's (FR-1.6, FR-2.9) | Yes |
| `INSUFFICIENT_FUNDS` | 422 | Insufficient funds | A user wallet would go negative (FR-2.9, FR-4.4) | Yes |
| `CANNOT_REVERSE_REVERSAL` | 422 | A reversal cannot be reversed | The transaction is itself a `REVERSAL` (FR-4.3) | Yes |
| `IDEMPOTENCY_KEY_REUSED` | 422 | Idempotency-Key reused with a different request | Same key, different fingerprint (FR-2.4) | No |
| `INTERNAL_ERROR` | 500 | Internal server error | Anything unexpected: overflow (NFR-SEC-2), a trigger's `P0001` (ADR-0008), a Hikari pool-wait timeout (ADR-0006), any unmapped exception | No |
| `CONCURRENCY_RETRY_EXHAUSTED` | 503 | Concurrency retries exhausted | `40001`/`40P01` on all 4 attempts (FR-3.4, ADR-0006) | No |

The four HTTP-level codes (`NOT_FOUND`, `METHOD_NOT_ALLOWED`, `NOT_ACCEPTABLE`,
`UNSUPPORTED_MEDIA_TYPE`) are the only ones the SRS doesn't name. Every other code is copied from
the SRS. A new code needs this ADR superseded or amended, plus `ProblemType` (and `ErrorCode`, if
services raise it) and `docs/openapi.yaml` changed in the same PR (§6).

Currency checks, made precise: every request body checks the shape (`^[A-Z]{3}$`) and that the
code is a real ISO 4217 currency, otherwise 400 `VALIDATION_FAILED`. Only `POST
/users/{id}/wallets` also checks the configured supported list (FR-1.2). On deposits and
transfers, a real currency that differs from the wallet's is 422 `CURRENCY_MISMATCH`, in the
FR-2.9 order.

### 3. The `errors` list on `VALIDATION_FAILED`

```json
{
  "type": "/problems/validation-failed",
  "title": "Request validation failed",
  "status": 400,
  "detail": "The request has 2 invalid fields.",
  "code": "VALIDATION_FAILED",
  "errors": [
    { "pointer": "#/amountMinor", "detail": "must be between 1 and 1000000000000" },
    { "pointer": "#/currency", "detail": "must be a 3-letter ISO 4217 code" }
  ]
}
```

- Each item has `detail` and exactly one locator. `pointer` is a JSON Pointer into the body, as in
  RFC 9457 §3. `parameter` names a path or query parameter (`transactionId`, `cursor`, `limit`).
- Items are sorted by locator, so tests and replays are deterministic.
- Item `detail` texts are our own fixed English messages, set on each constraint. They never come
  from Jackson exception messages, which name Java classes (NFR-SEC-5). For an unknown field, the
  item is `{ "pointer": "#/<name>", "detail": "unknown field" }`.
- The list covers the stage that failed (§4). If the path ID is malformed, the body isn't read,
  so its errors aren't listed.

### 4. Which error wins (one problem per response)

Each request returns the first failing check only (FR-2.9's rule, applied everywhere), in this
order:

| # | Check | Code(s) | Where |
|---|---|---|---|
| 1 | Admin route and token | `ADMIN_TOKEN_INVALID` | `AdminTokenFilter`, before the `DispatcherServlet` (ADR-0011) |
| 2 | Route, method, media types | `NOT_FOUND`, `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE`, `NOT_ACCEPTABLE` | Spring MVC handler mapping. Controllers declare `consumes`/`produces = application/json`, so 415 and 406 are found here, not later while reading the body |
| 3 | `Idempotency-Key` header (money-moving `POST`s) | `IDEMPOTENCY_KEY_MISSING`, `IDEMPOTENCY_KEY_INVALID` | A `HandlerInterceptor` on the three routes, which runs before argument resolution, so before the body is read |
| 4 | Path and query parameters | `VALIDATION_FAILED` | Argument conversion |
| 5 | Body: parse, unknown fields, types, then constraints | `VALIDATION_FAILED` | Jackson, then Bean Validation (all violations reported together) |
| 6 | Service-level input rules (supported currency, email syntax after trimming) | `VALIDATION_FAILED` | Service, before any transaction |
| 7 | Idempotency: in progress, reused, replay | `IDEMPOTENCY_REQUEST_IN_PROGRESS`, `IDEMPOTENCY_KEY_REUSED`, or the stored response | `IdempotencyService` (ADR-0007) |
| 8 | Business rules, in the SRS order | e.g. FR-2.9: `SAME_WALLET`, `WALLET_NOT_FOUND`, `CURRENCY_MISMATCH`, `INSUFFICIENT_FUNDS`. FR-4.2 to FR-4.4: `TRANSACTION_NOT_FOUND`, then FR-4.3, then `INSUFFICIENT_FUNDS` | Service, under the locks of ADR-0006 |
| 9 | Unexpected failure | `INTERNAL_ERROR`, `CONCURRENCY_RETRY_EXHAUSTED` | Global handler and the retry wrapper |

This settles the question left open in [[reversals-refunds-adjustments]] about which 400 wins on a
reversal with several bad inputs. It's the header first, then the path ID, then the body.
Business errors are reported only once every 400 check has passed.

### 5. Reconciliation discrepancy types (FR-5.6)

The reconciliation report isn't an error, but its `discrepancies[].type` values are part of the
same contract:

| Type | `id` | Expected / actual |
|---|---|---|
| `CURRENCY_NOT_ZERO` | the currency code | `expectedMinor` = 0, `actualMinor` = the sum of all its entries (FR-5.2) |
| `UNBALANCED_TRANSACTION` | the transaction ID | `expectedMinor` = 0, `actualMinor` = the sum of its entries (FR-5.3) |
| `BALANCE_MISMATCH` | the wallet ID | `expectedMinor` = the sum of its entries, `actualMinor` = the cached `balance_minor` (FR-5.4) |
| `HASH_CHAIN_BROKEN` | the entry ID | `expected` = recomputed `hmac`, `actual` = stored `hmac`, lowercase hex (FR-5.5, ADR-0008 §4) |

### 6. Where the code lives (T2.16, T3.3)

The dependencies point inwards (NFR-MNT-1). Services and repositories name *what* went wrong,
and only `api` decides how that looks over HTTP:

- **`ErrorCode` enum in `domain`.** These are the service-facing identifiers, plain names with no
  HTTP status, title or URI. There are 14: `VALIDATION_FAILED`, `USER_NOT_FOUND`,
  `WALLET_NOT_FOUND`, `TRANSACTION_NOT_FOUND`, `EMAIL_ALREADY_EXISTS`, `WALLET_ALREADY_EXISTS`,
  `ALREADY_REVERSED`, `IDEMPOTENCY_REQUEST_IN_PROGRESS`, `SAME_WALLET`, `CURRENCY_MISMATCH`,
  `INSUFFICIENT_FUNDS`, `CANNOT_REVERSE_REVERSAL`, `IDEMPOTENCY_KEY_REUSED` and
  `CONCURRENCY_RETRY_EXHAUSTED`. `domain` is the one layer both `service` and `repository` may
  depend on, and repositories need it for the constraint mapping below.
- **`DomainException` in `domain`.** It carries an `ErrorCode`, a safe `detail` and, for
  `VALIDATION_FAILED`, a list of `FieldViolation(field, detail)`, where `field` is the request
  field's name. Services and repositories throw it for every business and service-level rule,
  and never anything HTTP-specific.
- **`ProblemType` enum in `api`.** This *is* the §2 catalogue: one constant per row, all 22,
  holding the published code string, the status, the title and the type slug. It is made of two
  parts:
  - the 14 domain codes, mapped by `ProblemType.of(ErrorCode)`. This is an exhaustive Java 21
    `switch` with no `default`, so a new `ErrorCode` without a mapping doesn't compile;
  - the 8 codes only `api` raises: `IDEMPOTENCY_KEY_MISSING`, `IDEMPOTENCY_KEY_INVALID`,
    `ADMIN_TOKEN_INVALID`, `NOT_FOUND`, `METHOD_NOT_ALLOWED`, `NOT_ACCEPTABLE`,
    `UNSUPPORTED_MEDIA_TYPE` and `INTERNAL_ERROR`. They are raised by the interceptor, the filter
    and the handler.

  `api` also turns each `FieldViolation` into an `errors` item with the pointer `#/<field>`. A
  unit test checks that the published code strings in `ProblemType` match the `code` values in
  `docs/openapi.yaml` exactly.
- **`GlobalExceptionHandler`**, a `@RestControllerAdvice` extending
  `ResponseEntityExceptionHandler`, so every Spring MVC exception (unreadable body, missing
  parameter, type mismatch, 404/405/406/415) passes through one `handleExceptionInternal` override
  that sets `code`. It also handles `DomainException`, through `ProblemType.of`, and, last,
  `Exception` as `INTERNAL_ERROR`,
  logging the stack trace on the server only. `spring.mvc.problemdetails.enabled` stays off, so
  Spring Boot doesn't register a second handler.
- **`ProblemResponseWriter`**: one class that serialises a problem, used by the handler,
  `AdminTokenFilter` (which runs outside Spring MVC) and an `ErrorController` for `/error`. That
  last one covers failures the servlet container reports before or after Spring MVC, such as an
  exception in a filter, so they also get a catalogued problem instead of Spring Boot's default
  error JSON.
- **Database errors:** repositories throw a `DomainException` for the named constraints:
  `lower(email)` → `EMAIL_ALREADY_EXISTS`, `(user_id, currency)` → `WALLET_ALREADY_EXISTS`,
  `reverses_transaction_id` → `ALREADY_REVERSED`. Any other `DataAccessException` becomes
  `INTERNAL_ERROR`, except `40001`/`40P01`, which go to ADR-0006's retry wrapper.
- **Jackson (input side, T3.3):** `FAIL_ON_UNKNOWN_PROPERTIES` on, and float-to-int and scalar
  coercion off, so `10.5`, `"100"` and unknown fields fail as `VALIDATION_FAILED`
  ([[jakarta-bean-validation-request-input]]). T3.3 confirms the Jackson 3 setting names.

## Consequences

- **Positive:**
  - One table defines every error. `ProblemType`, OpenAPI and tests follow it, and the unit test
    fails if they drift.
  - `service` and `repository` never depend on `api` or carry HTTP details (NFR-MNT-1). The
    ArchUnit test (T3.5) can check that.
  - Clients branch on `code`, and each code has one `type`, so the two can't disagree.
  - A fixed check order means every negative test expects exactly one code (FR-2.9).
  - Errors from filters, the servlet container and Spring MVC itself all come out in the same
    format.
- **Negative / trade-offs:**
  - Relative `type` URIs aren't dereferenceable today. Serving a small page at
    `/problems/{slug}` would make them so, and that can be added later without changing any
    response.
  - Four codes go beyond the SRS's list. They are HTTP-level only, and nothing in section 4
    depends on them.
  - The `errors` list is more to build and test than a single `detail`.
- **Follow-up work:**
  - **T2.12 (Tanuj):** list every code of §2 in `docs/openapi.yaml` (a `code` enum on `Problem`,
    and per-endpoint examples), add the `errors` item schema (`detail`, `pointer` or
    `parameter`), and add `expected`/`actual` strings to discrepancy items (ADR-0008).
  - **T2.16 and T3.3 (Pranav):** `ErrorCode`, `DomainException` and `FieldViolation` (domain),
    `ProblemType`, `GlobalExceptionHandler`,
    `ProblemResponseWriter`, the `/error` controller and the Jackson settings, with one test per
    code. Add a test that forces a 500 and checks the body has no stack trace, SQL or class name
    (NFR-SEC-5).
  - **T2.3 (Aprajita):** give the three unique constraints above explicit names in `V1`, so the
    repository mapping can match on the name instead of on message text.
  - **T3.2 (Rudra):** the `Idempotency-Key` interceptor in step 3 of §4, so the header is checked
    before the body.
  - **T3.8, T3.9 (Rudra), T3.6, T3.7 (Aprajita):** throw `DomainException` with the codes above, in
    the §4 order, and assert the exact `code` in each E2E test.

## Brain notes cited

- [[rfc-9457-problem-details]]: the five members, extension members, `status` matching the
  response, `detail` for people only, and the Spring 7.1 `instance` change.
- [[jakarta-bean-validation-request-input]]: which inputs fail where (Jackson vs. Bean
  Validation), the Jackson coercion settings, and the codes FR-2.2 gives the header.
- [[idempotency-keys]]: which responses are stored and replayed.
- [[admin-endpoint-protection]]: why the filter needs a shared problem writer.
- [[reversals-refunds-adjustments]]: the reversal check order this ADR completes.

Not in the brain, checked in RFC 9457: the guidance on relative and `tag:` type URIs (§3.1.1),
`about:blank` (§4.2.1), and sending `application/problem+json` even when `Accept` lists only
`application/json` (§3).
