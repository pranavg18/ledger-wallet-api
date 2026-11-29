# Database migrations (Flyway)

Schema changes live here as versioned SQL files and run automatically on startup.

- Naming: `V<n>__<description>.sql`, e.g. `V1__create_wallets.sql`, `V2__create_ledger_entries.sql`.
- **Never edit a migration that has been merged to `main`.** Add a new one instead; Flyway
  checksums applied scripts and will refuse to start if one changes.
- Ledger tables are append-only (FR-4). Their migrations must also add the triggers that reject
  `UPDATE` and `DELETE` (see the Stage 2 ADR on ledger immutability).

`V1__create_ledger_schema.sql` creates the six tables of NFR-DB-1 with every NFR-DB-2 constraint,
the append-only triggers and the grants for the runtime role (ADR-0005, ADR-0007, ADR-0008,
ADR-0010). Flyway runs as `ledger_owner`; the application connects as `ledger_app`. A new table in
a later migration must also `GRANT` what `ledger_app` needs, or the application can't see it.
