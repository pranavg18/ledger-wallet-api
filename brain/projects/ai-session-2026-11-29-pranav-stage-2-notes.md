---
type: ai-session
created: 2026-11-29
author: claude-code
tags: [ai-session, stage-2]
requirements: [SK-1, NFR-SEC-1, NFR-SEC-2, FR-4.6]
---

# AI session: Pranav's Stage 2 research notes

**Tool / model:** Claude Code (Claude Opus 5.5)
**Driver:** Pranav Goyal
**Goal:** Two Stage 2 notes with `brain-ingest` that feed T3.3 and T3.4.
[Issue #42](https://github.com/pranavg18/ledger-wallet-api/issues/42)

## What was done

- [[jackson-3-strict-request-parsing]]: read JSTEP-2, the Jackson 3.0 release notes, the Spring
  Boot how-to and Boot 4.1.2's `JacksonAutoConfiguration`. Then ran Jackson 3.1.7 from the local
  Maven cache on our kind of request body, with Boot's defaults and with strict settings.
- [[hmac-sha256-in-java-jca]]: read the JDK 21 `Mac`, `SecretKeySpec`, `ByteBuffer` and
  `HexFormat` Javadoc and the JCA guide. Then ran a shared-`Mac` thread test and timed three ways
  of getting a `Mac`.

## What worked

- Running the libraries instead of trusting summaries. The docs give the defaults, but only the
  run showed `10.5` being truncated to `10`, and a number binding to a `String` field even with
  scalar coercion off.
- Changing topic when the first idea (constant-time comparison) turned out to be covered by
  [[admin-endpoint-protection]] already.

## What failed / needed correction

- The Java 21 `Mac` Javadoc and the JCA guide say nothing about threads, so "not thread-safe" is
  stated as tested behaviour, not as documented fact.
- The first probe didn't compile (`getOriginalMessage()` isn't on `Exception`), and was fixed to
  print the first line of the message.

## Human review

- Pranav reviews both notes before the PR, and a teammate reviews the PR.
