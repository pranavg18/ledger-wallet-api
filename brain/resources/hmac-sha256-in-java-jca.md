---
type: research
created: 2026-11-29
author: pranavg18
tags: [security, integrity, java, cryptography]
requirements: [FR-4.6, FR-5.5, FR-3.5, NFR-PERF-2, NFR-SEC-3, TQ-1]
sources: [https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/crypto/Mac.html, https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/crypto/spec/SecretKeySpec.html, https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/ByteBuffer.html, https://docs.oracle.com/en/java/javase/21/security/java-cryptography-architecture-jca-reference-guide.html, https://docs.oracle.com/en/java/javase/21/docs/specs/security/standard-names.html, https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/HexFormat.html]
---

# HMAC-SHA-256 in Java with the JCA

**TL;DR.** On JDK 21, `Mac.getInstance("HmacSHA256")` with a `SecretKeySpec` computes the FR-4.6
hash, and every Java platform must provide it. A `Mac` object is stateful and must never be shared
between threads. Creating one per call costs about 2 µs, which is nothing next to a database
round trip.

## My takeaway

ADR-0008 fixed the message format but not how `EntryHasher` holds its `Mac`, and the obvious
"one `Mac` field in a singleton bean" is wrong. The Javadoc and the JCA guide never mention
threads, but the API is stateful. `update` accumulates input until `doFinal` resets the object.
To check, I ran 8 threads through one shared `Mac`: 193,059 of 200,000 results were wrong, and
nothing threw. Because FR-3.5 lets transfers on different wallets post at the same time, that bug
would reach production as hash-chain discrepancies that look like tampering. I'll keep
`EntryHasher` holding only the key, and create a `Mac` per call.

## Key ideas

- **Availability (Mac Javadoc, Standard Names).** Every Java platform implementation must
  support `HmacSHA256`. On JDK 21 it comes from the `SunJCE` provider, and `getMacLength()` is
  32 bytes.
- **Lifecycle (Mac Javadoc, JCA guide).** `getInstance`, then `init(key)`, then `update(...)` any
  number of times, then `doFinal()`. `doFinal` resets the object to its initialised state, so the
  same instance can compute the next MAC with the same key without calling `init` again.
- **Shared state.** Because input accumulates between `update` and `doFinal`, interleaved calls
  from two threads mix their inputs. The docs don't promise thread safety. A local run showed 96.5%
  wrong MACs with one shared instance across 8 threads, and no exception.
- **Keys (SecretKeySpec Javadoc).** `new SecretKeySpec(bytes, "HmacSHA256")` copies the array, "to
  protect against subsequent modification", and throws `IllegalArgumentException` for a `null` or
  empty key.
- **Byte order (ByteBuffer Javadoc).** A new `ByteBuffer` is always `BIG_ENDIAN`, so `putLong`
  writes the big-endian int64 ADR-0008 asks for. Locally, `putLong(1)` gave
  `0000000000000001`.
- **Hex (HexFormat Javadoc).** `HexFormat.of().formatHex(bytes)` uses lowercase `0-9a-f` by
  default.
- **Cost (local run, JDK 21, Apple Silicon).** Per message of about 200 bytes:
  `getInstance` + `init` about 2.2 µs, `clone()` of an initialised prototype about 1.1 µs, and
  reusing a thread-confined instance about 0.5 µs.

## Related

- [[tamper-evident-logs-hash-chains]]: what the HMAC chain protects and its limits
- [[admin-endpoint-protection]]: `MessageDigest.isEqual` for constant-time comparison
- [[ledger-reconciliation-strategies]]: the chain walk that recomputes every MAC (FR-5.5)
- [[postgresql-concurrency-control]]: why postings on disjoint wallets run in parallel
- [[ledger-domain]]
- [Issue #49 (T3.4)](https://github.com/pranavg18/ledger-wallet-api/issues/49)

## Implications for our project

- **`EntryHasher` holds the key, not a `Mac` (T3.4, ADR-0008 §6).** Each `hash(...)` call creates
  and initialises its own `Mac`. A `HashChainService.verify(walletId)` walk may create one `Mac`
  and reuse it for that wallet's entries, because the walk runs on one thread. `doFinal` resets
  the `Mac` for the next entry. No `Mac` in a field, no `ThreadLocal`.
- **A concurrency test for the hasher (TQ-1, T3.4).** Hash the same fixed messages from several
  threads at once and compare each result with a single-threaded reference. It would have caught
  the shared-`Mac` bug above, which shows up only as wrong bytes.
- **Startup (FR-4.6).** Build the `SecretKeySpec` once at startup from the `LEDGER_HMAC_KEY` UTF-8
  bytes (ADR-0008 §5). Check for an empty value *before* constructing it, so the error names the
  setting instead of surfacing as a bare `IllegalArgumentException`. The key comes from a Java
  `String`, so it can't be wiped from memory. That is accepted for 1.0, with the key never logged
  (NFR-SEC-3).
- **Encoding helpers.** Use `ByteBuffer` (big-endian by default) for the int64 and UUID fields,
  `StandardCharsets.UTF_8` for strings, and `HexFormat.of()` for the lowercase `expected` and
  `actual` hashes in `HASH_CHAIN_BROKEN` (ADR-0010 §5). Compare stored and recomputed hashes with
  `MessageDigest.isEqual`.
- **Performance (NFR-PERF-2).** At about 2 µs per MAC, recomputing 100,000 entries adds about
  0.2 s to a reconciliation run, so the per-call `Mac` doesn't need optimising. The database
  reads dominate.
