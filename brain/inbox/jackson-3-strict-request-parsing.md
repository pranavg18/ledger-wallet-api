---
type: research
created: 2026-11-29
author: pranavg18
tags: [api, validation, jackson, spring, security]
requirements: [NFR-SEC-1, NFR-SEC-2, NFR-SEC-5, NFR-USE-1, TQ-6, TQ-9, FR-2.10]
sources: [https://github.com/FasterXML/jackson-future-ideas/wiki/JSTEP-2, https://github.com/FasterXML/jackson/wiki/Jackson-Release-3.0, https://docs.spring.io/spring-boot/how-to/spring-mvc.html, https://github.com/spring-projects/spring-boot/blob/v4.1.2/module/spring-boot-jackson/src/main/java/org/springframework/boot/jackson/autoconfigure/JacksonAutoConfiguration.java]
---

# Jackson 3 strict request parsing in Spring Boot 4

**TL;DR.** Spring Boot 4.1.2 ships Jackson 3.1.7 and keeps Jackson 3's defaults, which are lenient
for a money API. Unknown fields are ignored, `10.5` silently becomes `10`, `"100"` becomes `100`, a
number is accepted where a string is expected, and a repeated key keeps its last value. Three
features and one coercion rule make all of these fail, so they surface as 400 instead.

## My takeaway

[[jakarta-bean-validation-request-input]] left the Jackson 3 names and defaults for T3.3 to
confirm. I checked them against the docs and then by running Jackson 3.1.7 itself on our kind of
request body. The surprise was how much passes by default: a fractional amount is *truncated*,
not rejected. That breaks NFR-SEC-2 and TQ-6 without any error at all. Turning off scalar coercion
also isn't enough on its own, because a number still binds to a `String` field until a
`CoercionConfig` rule forbids it. I'll put all of this in one `JsonMapperBuilderCustomizer` in
`config`, with one test per row of the table below.

## Key ideas

- **Defaults changed in Jackson 3 (JSTEP-2, 3.0 release notes).** `FAIL_ON_UNKNOWN_PROPERTIES`
  is now off by default, which users asked for, to keep schemas forward-compatible.
  `FAIL_ON_NULL_FOR_PRIMITIVES` and `FAIL_ON_TRAILING_TOKENS` are now on.
  `SORT_PROPERTIES_ALPHABETICALLY` is also on, so output members come out in alphabetical order
  unless a class says otherwise.
- **Spring Boot 4 doesn't override them.** Boot's `JsonMapper` customizer only applies the old
  Jackson 2 behaviour (including turning unknown-field failures off) when
  `spring.jackson.use-jackson2-defaults=true`. Otherwise it applies modules and whatever
  `spring.jackson.*` properties are set.
- **Two configuration routes (Boot how-to).** Properties map onto feature enums
  (`spring.jackson.deserialization.*`, `spring.jackson.mapper.*`, `spring.jackson.json.read.*`).
  A `JsonMapperBuilderCustomizer` bean can do anything the builder can. Boot's own customizer has
  order 0.
- **Coercion is two mechanisms.** `ACCEPT_FLOAT_AS_INT` and `MapperFeature.ALLOW_COERCION_OF_SCALARS`
  cover numbers. Coercing a number or boolean *into a string* is governed by `CoercionConfig` per
  logical type, and stays allowed until a rule says `Fail`.
- **Duplicate keys** are accepted, last value wins, unless the stream-level
  `STRICT_DUPLICATE_DETECTION` is on.

What Jackson 3.1.7 did, in a local run of the actual jars, with `JsonMapper.builder().build()`
(Boot's default) and then with the strict settings below:

| Input | Default | Strict |
|---|---|---|
| unknown field `"extra": 1` | accepted, ignored | `UnrecognizedPropertyException` |
| `"amountMinor": 10.5` into `long` | accepted as **10** | rejected (float coercion) |
| `"amountMinor": 10.0` or `1e3` | accepted as 10 / 1000 | rejected |
| `"amountMinor": "100"` | accepted as 100 | rejected (string coercion) |
| `"description": 123` into `String` | accepted as `"123"` | rejected only with the `CoercionConfig` rule |
| `"amountMinor": null` into `long` | rejected (`FAIL_ON_NULL_FOR_PRIMITIVES`) | rejected |
| `null` or absent into `Long` | accepted as `null` | accepted as `null` (Bean Validation's job) |
| `99999999999999999999` into `Long` | `InputCoercionException`, out of range | same |
| two JSON values, `{…} {}` | rejected (`FAIL_ON_TRAILING_TOKENS`) | rejected |
| `"amountMinor"` twice | accepted, last wins | `StreamReadException`, duplicate property |

Every exception message names the Java class being bound (for example `class Probe$Req`).

## Related

- [[jakarta-bean-validation-request-input]]: the constraints that run after parsing, and the open
  question this note answers
- [[rfc-9457-problem-details]]: the 400 problem every row of the table must produce
- [[money-as-integer-minor-units]]: why a truncated `10.5` is a money bug, not a rounding detail
- [[idempotency-keys]]: the fingerprint is computed from the parsed body (FR-2.10)
- [[ledger-domain]]
- [Issue #48 (T3.3)](https://github.com/pranavg18/ledger-wallet-api/issues/48)

## Implications for our project

- **One customizer in `config` (T3.3).** Add a `JsonMapperBuilderCustomizer` that:
  - enables `DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES` (NFR-SEC-1, SRS 3.4);
  - disables `DeserializationFeature.ACCEPT_FLOAT_AS_INT` and
    `MapperFeature.ALLOW_COERCION_OF_SCALARS` (NFR-SEC-2, TQ-6);
  - sets `withCoercionConfig(LogicalType.Textual, …)` to `CoercionAction.Fail` for `Integer`,
    `Float` and `Boolean` input;
  - enables `StreamReadFeature.STRICT_DUPLICATE_DETECTION`.

  The `spring.jackson.*` properties can't express the last two, so keeping all of it in code puts
  it in one place. **Never** set `spring.jackson.use-jackson2-defaults`, because it turns
  unknown-field failures back off.
- **Boxed `Long` plus `@NotNull` in request records**, not `long`. A missing or `null` amount then
  reaches Bean Validation and gets our own `errors` item (`#/amountMinor`), instead of a Jackson
  message ([[jakarta-bean-validation-request-input]]).
- **Map every parse failure to 400 `VALIDATION_FAILED` (ADR-0010 §3).** This includes the
  out-of-range `InputCoercionException`, which must not become a 500. Build the `pointer` from the
  exception's property path, and **never** copy Jackson's message, because it names Java classes
  (NFR-SEC-5).
- **Duplicate keys and the fingerprint (FR-2.10).** With strict detection, a body that repeats a
  key is a 400, so two raw bodies that parse to the same object can't confuse the idempotency
  fingerprint.
- **Tests (T3.3, T3.13).** One E2E test per table row that should fail, each expecting 400
  `VALIDATION_FAILED` and the right `pointer`: `10.5`, `10.0`, `1e3`, `"100"`, `123` into
  `description`, an unknown field, a duplicate key, trailing content, and an amount beyond
  `long`. Also one test that `1000000000000` (10¹²) still passes.
- **Output order.** Because `SORT_PROPERTIES_ALPHABETICALLY` is on, response tests must compare
  JSON by value, not as text. Stored idempotent responses aren't affected, because they are
  replayed as the exact text first sent (ADR-0007).
