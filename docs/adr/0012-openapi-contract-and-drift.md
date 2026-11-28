# ADR-0012: OpenAPI contract source and drift detection

- **Status:** Proposed
- **Date:** 2026-11-28
- **Deciders:** @TanujShah18 and the PR reviewer
- **Requirements:** TBD-4, NFR-DOC-1, NFR-USE-1, SE-7
- **Issue / PR:** [#37](https://github.com/pranavg18/ledger-wallet-api/issues/37) (T2.12)

## Context

The team needs the OpenAPI 3.1 contract before the Stage 3 controllers exist. SRS v1.3 requires
CI to fail if the contract and implementation drift. ADR-0007 defines idempotency,
[ADR-0010](0010-error-model-and-catalogue.md) defines the error catalogue, and
[ADR-0011](0011-admin-token-protection.md) defines admin authentication. Those rules include
behavior that Spring cannot infer from Java request signatures alone.

## Options considered

1. **Hand-written contract without generation.** The YAML is available during design. Checking
   every controller and schema change by hand makes drift easy to miss.
2. **Generate the published contract from the application.** The document follows the runtime
   mappings. It depends on implementing the endpoints first and can publish a breaking behavior
   change without a separate contract review.
3. **Hand-write the contract and generate a second description for verification.** The YAML
   defines the reviewed client contract. A fresh runtime description lets CI compare that
   contract to controller mappings and annotations. The team maintains both sources.

## Decision

Keep [`docs/openapi.yaml`](../openapi.yaml) as the reviewed contract and point Swagger UI at it.
Generate an independent OpenAPI 3.1 description with springdoc from the running application
in Stage 3. CI uses the generated description to check the implementation. This resolves TBD-4
once the ADR is accepted.

In [T3.5 (#50)](https://github.com/pranavg18/ledger-wallet-api/issues/50), add the following
checks to Maven `verify` and run them in the existing `build-and-test` job:

1. Boot the app with isolated PostgreSQL using the shared integration test setup. Fetch the
   generated description from `/v3/api-docs`. Fail if the app or document is unavailable or
   if either document fails OpenAPI 3.1 validation. Include the documented Actuator health route
   in generation. Keep Swagger UI and the document-serving routes outside the API comparison.
2. Resolve local component references and compare client-visible fields by HTTP method and
   normalized path. Compare path, query and header parameters, including required flags, formats
   and value limits. Compare request bodies, response status codes, response headers, media
   types, schemas, and per-operation security. Ignore ref names, map ordering, description
   text and example formatting. Report the operation and differing field, then fail the build.
3. Derive the runtime document from controller mappings, DTOs, annotations and the implemented
   security and error definitions. Compare the published codes in `ProblemType` to the checked-in
   `Problem.code` values and verify the documented examples match the operation and status.
   Test runtime-only behavior through HTTP, including error precedence, admin filtering and
   byte-for-byte idempotent replay. The contract comparison fails if the generated transfer
   description makes `Idempotency-Key` optional. The matching HTTP test expects
   `400 IDEMPOTENCY_KEY_MISSING` when a client omits it.

## Consequences

- Stage 3 implementers can work against the reviewed YAML before all endpoints exist.
- Endpoint changes may need both YAML changes and runtime annotation updates in the same PR.
- The drift gate and Swagger UI land in T3.5 with the runtime integration tests. Update SRS A-5
  when the project adds the springdoc dependency.

## Brain notes cited

- [[openapi-3-springdoc-contract]]: client-visible drift checks and the required idempotency-header case.
- [[rfc-9457-problem-details]]: stable problem codes and the error media type.

The [springdoc documentation](https://springdoc.org/#getting-started) describes the generated
description endpoint and Swagger UI integration.
