---
type: research
created: 2026-11-28
author: codex
tags: [stage-2, openapi, problem-details]
requirements: [NFR-DOC-1, NFR-USE-1, FR-2.2]
sources: [https://spec.openapis.org/oas/v3.1.0.html, https://json-schema.org/understanding-json-schema/reference/conditionals]
---

# Validating OpenAPI problem examples

**TL;DR.** An OpenAPI response example shows a client what a particular failure looks like.
The schema says which payloads are valid. Verifying the examples against both the schema and the
operation's response status catches errors that a document-structure check may miss.

## Key ideas

- OpenAPI 3.1 allows a media type to list named examples. Each one can reference a reusable
  example in `components.examples`, so several operations can use the same problem payload.
- Different problems can share an HTTP status. Examples attached to the operation can show which
  codes are expected there, even when every operation shares the same problem schema.
- OpenAPI 3.1 uses JSON Schema Draft 2020-12 as its schema foundation. An `if` condition can
  select the `then` or `else` constraints based on the value of a field.
- Example validation is optional for OpenAPI tooling. A contract can pass a structural check
  even when an example has the wrong status or an invalid body.

## Related

- [[openapi-3-springdoc-contract]]
- [[rfc-9457-problem-details]]

## Implications for our project

- In the [OpenAPI PR](https://github.com/pranavg18/ledger-wallet-api/pull/74), validation
  failures require an `errors` array. Each item has one locator, a body pointer or a parameter
  name. A missing idempotency key shares HTTP 400 with validation failures and has no
  `errors` array. Keep both examples on operations that can return either outcome (FR-2.2).
- Validate every problem example against its schema and compare its `status` and `code` to
  the operation and [ADR-0010 catalogue](../../docs/adr/0010-error-model-and-catalogue.md).
  Also exercise actual responses with HTTP tests. This covers the documented contract and
  the server behavior tracked by [#50](https://github.com/pranavg18/ledger-wallet-api/issues/50).
- **Takeaway selected by TanujShah18.** I’d test two requests that both return HTTP 400: a
  transfer with no `Idempotency-Key` and a transfer with a valid key but an invalid
  `amountMinor`. I’d check that the first returns `IDEMPOTENCY_KEY_MISSING` without an
  `errors` array and the second returns `VALIDATION_FAILED` with an error pointing to
  `#/amountMinor`.
