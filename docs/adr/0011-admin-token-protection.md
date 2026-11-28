# ADR-0011: Admin endpoint protection with a static token filter

- **Status:** Proposed
- **Date:** 2026-11-28
- **Deciders:** @pranavg18 (R3 owner); reviewed in the PR
- **Requirements:** NFR-SEC-4, BR-5, FR-4.2, FR-5.1, NFR-USE-1, NFR-SEC-3, NFR-SEC-5, NFR-OBS-2
- **Issue / PR:** #34 (T2.9)

## Context

Only administrators may reverse transactions or run reconciliation (BR-5). NFR-SEC-4 says admin
endpoints require an `X-Admin-Token` header matching `ADMIN_TOKEN`, compared in constant time.
A missing or invalid token returns 401, and if `ADMIN_TOKEN` is unset or empty every admin request
is rejected (fail closed). FR-4.2 checks the token "before anything else". The two admin
operations live at `POST /api/v1/transactions/{id}/reversals` and
`GET /api/v1/admin/reconciliation`, so a `/admin` prefix alone doesn't cover them
([[admin-endpoint-protection]]).

## Options considered

1. **Spring Security.** Standard, but Spring Boot then secures every endpoint by default, which
   conflicts with our open client API (SRS 2.3), and it brings a large configuration surface for
   one shared token.
2. **A check in each controller, or an annotation with an interceptor.** It runs after routing,
   and a new admin endpoint is unprotected if someone forgets the annotation.
3. **One `OncePerRequestFilter` (`AdminTokenFilter`) with an explicit list of admin path
   patterns.** It runs before the `DispatcherServlet`, so before the body, the `Idempotency-Key`
   check and any transaction. *(Chosen.)*

## Decision

1. **Which requests are admin.** Every request whose path matches `/api/v1/admin/**` or
   `/api/v1/transactions/*/reversals/**`, **whatever its method**. A request with the wrong method
   and no token gets 401, not 405, so nothing about admin routes is revealed without the token
   (OWASP API5). Matching uses Spring's `PathPattern` on the parsed request path, the same one
   the router uses. So a trailing slash, `;` path parameters and extra segments are all covered.
   Any new admin endpoint must be added to this list, with its own test, in the same PR.
2. **The token.** Read once at startup from `ADMIN_TOKEN` (`ledger.admin-token:
   ${ADMIN_TOKEN:}`), as UTF-8 bytes, exactly as set. If it's unset or empty, the application
   still starts, logs one warning (never the value) and rejects every admin request.
3. **The comparison.** Exactly one `X-Admin-Token` header must be present. Its value and the
   configured token are each hashed with SHA-256 and compared with `MessageDigest.isEqual`. The
   digests always have the same length, so timing reveals neither the token's content nor its
   length.
4. **The response.** Missing header, several headers, wrong token and unset `ADMIN_TOKEN` all get
   the same 401 `ADMIN_TOKEN_INVALID` problem (ADR-0010), with the same `detail`, written by the
   shared `ProblemResponseWriter`. RFC 9110 §15.5.2 requires a 401 to carry a challenge, so the
   response includes `WWW-Authenticate: AdminToken realm="ledger-admin"`. No transaction is
   started, no idempotency record is written, and the body is never read.
5. **Secrets.** The token never appears in logs, problems or URLs. The request logging (T3.11)
   drops `X-Admin-Token` (NFR-OBS-2, NFR-SEC-3). Rate limiting and token rotation are out of
   scope for 1.0.

## Consequences

- **Positive:** one small class, checked first on every admin path, fails closed, and an
  unprotected admin route needs an explicit change to the pattern list.
- **Negative / trade-offs:** a single shared token, with no per-user identity, audit trail or
  rotation. Moving to real authentication later means Spring Security, with `permitAll()` for the
  client API and `/actuator/health`.
- **Follow-up work:**
  - **T2.16 and T3.3 (Pranav):** `AdminTokenFilter`. Its tests cover both routes: missing,
    wrong, duplicated and unset token, the correct token, wrong method without a token (401), a
    trailing slash, and a reversal with a bad token and no `Idempotency-Key` (401, not 400).
  - **T3.11 (Tanuj):** mask `X-Admin-Token` in request logs.
  - **T2.12 (Tanuj):** the `AdminToken` security scheme and the `WWW-Authenticate` header on the
    401 responses in `docs/openapi.yaml`.

## Brain notes cited

- [[admin-endpoint-protection]]: filter vs. Spring Security, matching by path rather than prefix,
  hashing before `MessageDigest.isEqual`, fail closed, and never logging the token.
- [[rfc-9457-problem-details]]: the problem format for the 401.
- [[spring-transaction-management]]: the check must run before any transaction starts.
