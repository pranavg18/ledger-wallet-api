---
type: research
created: 2026-12-01
author: TanujShah18
tags: [sqlite, schema, testing]
requirements: [TQ-5, NFR-DB-3]
sources: [https://www.sqlite.org/datatype3.html, https://www.sqlite.org/stricttables.html]
---

# SQLite type affinity

**TL;DR.** In an ordinary SQLite table, a column's type affinity guides how inserted values
are converted. STRICT tables add type enforcement. The project's integration suite uses
PostgreSQL to exercise the same schema and role permissions as the application.

## Key ideas

- SQLite values have storage classes, including INTEGER, REAL and TEXT.
- In an ordinary table, a column with INTEGER affinity can retain a value as text when
  SQLite cannot convert it to a number.
- A STRICT table checks whether values can be losslessly converted to the declared type.
  The ANY type permits any storage class.

## Implications for our project

- Keep amount and schema acceptance tests on PostgreSQL 17 through Testcontainers (TQ-5,
  NFR-DB-3). A SQLite test can demonstrate affinity but cannot verify the Flyway schema,
  PostgreSQL constraints, or runtime grants used by the ledger.
- Use [ADR-0003](../../docs/adr/0003-postgresql-flyway-testcontainers.md) for the database
  decision and [[postgresql-concurrency-control]] for the separate concurrency trade-offs.

## Related

- [[ledger-domain]]
- [[money-as-integer-minor-units]]
- [[testcontainers-isolated-postgresql-tests]]
