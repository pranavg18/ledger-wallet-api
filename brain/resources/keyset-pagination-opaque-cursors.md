---
type: research
created: 2026-11-30
author: apps05
tags: [api, postgresql, pagination, statements]
requirements: [FR-1.5, NFR-PERF-3, NFR-SEC-1]
sources: [https://www.postgresql.org/docs/17/queries-limit.html, https://www.rfc-editor.org/rfc/rfc4648]
---

# Keyset pagination with an opaque cursor

**TL;DR:** Paging with `OFFSET` makes PostgreSQL compute and throw away every skipped row, and a
page can shift when rows arrive between requests. Paging by the last key the client saw (`WHERE
seq < :last ORDER BY seq DESC LIMIT n`) costs the same on page 1 and page 1,000. Handing that key
back as an opaque base64url string stops clients from building or depending on it.

## My takeaway

FR-1.5 asks for a wallet's entries newest first, in pages. My first thought was `LIMIT` and
`OFFSET`, because the API looks like page numbers. The PostgreSQL docs settle it against that:
skipped rows are still computed, so a busy wallet's later pages get slower, and an entry posted
between two requests would push an entry from page 1 onto page 2 again. Each wallet already has a
gap-free `seq`, the order of its hash chain, so the "last seen" key comes for free.

## Key ideas

- **`ORDER BY` is required.** Without it, `LIMIT` and `OFFSET` give an unpredictable subset, and
  because the planner takes `LIMIT` into account, different `LIMIT`/`OFFSET` values can even give
  rows in different orders. The docs call this expected behaviour, not a bug (queries-limit).
- **`OFFSET` isn't free.** The rows it skips are still computed inside the server, so a large
  `OFFSET` can be inefficient (queries-limit).
- **Keyset ("seek") paging** replaces the offset with a condition on the sort key: the next page
  is everything strictly after the last row returned. With an index on the key, each page is an
  index range read of `n` rows, whatever page it is. This is my summary, not a claim from these
  sources.
- **base64url** (RFC 4648 §5) is base64 with `-` and `_` in place of `+` and `/`, made for URLs
  and file names. Padding (`=`) can be left out when the decoder knows the length from context
  (§3.2), which keeps the cursor free of characters that need escaping in a query string.

## Implications for our project

- **FR-1.5, ADR-0005 §4:** `JdbcLedgerRepository.findStatementPage` runs `WHERE wallet_id =
  :walletId AND seq < :beforeSeq ORDER BY seq DESC LIMIT :limit`. The V1 constraint
  `ledger_entries_wallet_seq_key UNIQUE (wallet_id, seq)` gives it an index on exactly that key
  ([#101](https://github.com/pranavg18/ledger-wallet-api/pull/101)).
- **A full last page has no `nextCursor`.** `WalletService` asks for `limit + 1` rows: only if the
  extra row exists is there another page. Without it, a wallet with exactly 50 entries would send
  the client to an empty page 2.
- **The cursor is opaque but checked (NFR-SEC-1).** `StatementCursor` encodes the last `seq` as
  unpadded base64url. Decoding accepts only a positive number of up to 19 digits; anything else is
  400 `VALIDATION_FAILED` on the `cursor` parameter, so a forged cursor can't reach SQL as anything
  but a bound number.
- **Stable under new postings.** A deposit posted while a client pages gets a higher `seq`, so it
  appears on page 1 next time and never shifts the pages being read.
- **Tests:** `pagesAStatementBySeq` (repository), `pagesTheStatementNewestFirst` and
  `noCursorWhenTheLastPageIsExactlyFull` (service), and `DepositsE2eIT`
  `pagesAStatementOfPostedDeposits`, which pages over deposits made through the API.

## Related

- [[double-entry-bookkeeping]]: the entries a statement lists
- [[tamper-evident-logs-hash-chains]]: where the per-wallet `seq` comes from
- [[jdbc-fetch-size-streaming]]: the other ordered `(wallet_id, seq)` read in the code base
- [[ledger-domain]]
