-- V1: the six tables of NFR-DB-1, every NFR-DB-2 constraint, the FR-4.1 append-only triggers and
-- the runtime role's grants.
--
-- Columns: ADR-0005 (users, wallets, ledger_transactions, ledger_entries), ADR-0007
-- (idempotency_keys) and ADR-0008 (ledger_metadata). Triggers and grants: ADR-0008 §1 and §2.
-- Constraint names: ADR-0010 maps three of them to error codes, so they are named explicitly.
--
-- Runs as ledger_owner (spring.flyway.user). The roles ledger_owner and ledger_app are created
-- outside the migrations, by docker/postgres-init/01-create-roles.sql (ADR-0008 §2).
-- Merged migrations are never edited (NFR-MNT-4): fixes go in V2, V3 and so on.

-- ---------------------------------------------------------------------------------------------
-- Tables
-- ---------------------------------------------------------------------------------------------

CREATE TABLE users (
    id         uuid        NOT NULL,
    name       text        NOT NULL,
    email      text        NOT NULL,
    created_at timestamptz NOT NULL,
    CONSTRAINT users_pkey PRIMARY KEY (id)
);

-- FR-1.1: an email is unique ignoring letter case. ADR-0010 maps this name to EMAIL_ALREADY_EXISTS.
CREATE UNIQUE INDEX users_email_lower_key ON users (lower(email));

CREATE TABLE wallets (
    id            uuid        NOT NULL,
    user_id       uuid,                          -- NULL = system funding account (FR-1.7)
    currency      char(3)     NOT NULL,
    balance_minor bigint      NOT NULL DEFAULT 0, -- cached balance (NFR-INT-4)
    created_at    timestamptz NOT NULL,
    CONSTRAINT wallets_pkey PRIMARY KEY (id),
    CONSTRAINT wallets_user_fkey FOREIGN KEY (user_id) REFERENCES users (id),
    -- One wallet per user per currency, and one system account per currency (FR-1.2, FR-1.7).
    -- ADR-0010 maps this name to WALLET_ALREADY_EXISTS.
    CONSTRAINT wallets_user_currency_key UNIQUE NULLS NOT DISTINCT (user_id, currency),
    -- Target of the entries' composite foreign key, so an entry's currency matches its wallet's.
    CONSTRAINT wallets_id_currency_key UNIQUE (id, currency),
    -- User wallets never go negative; system accounts may (NFR-INT-5, BR-2).
    CONSTRAINT wallets_balance_check CHECK (user_id IS NULL OR balance_minor >= 0)
);

CREATE TABLE ledger_transactions (
    id                      uuid        NOT NULL,
    type                    text        NOT NULL,
    description             text,                -- description, or a reversal's reason (FR-4.5)
    idempotency_key         text        NOT NULL, -- no FK and not unique (ADR-0005 §6, FR-2.7)
    reverses_transaction_id uuid,
    created_at              timestamptz NOT NULL,
    CONSTRAINT ledger_transactions_pkey PRIMARY KEY (id),
    CONSTRAINT ledger_transactions_type_check CHECK (type IN ('DEPOSIT', 'TRANSFER', 'REVERSAL')),
    CONSTRAINT ledger_transactions_reverses_fkey
        FOREIGN KEY (reverses_transaction_id) REFERENCES ledger_transactions (id),
    -- A transaction is reversed at most once (FR-4.3). ADR-0010 maps this name to ALREADY_REVERSED.
    CONSTRAINT ledger_transactions_reverses_key UNIQUE (reverses_transaction_id),
    -- Only a REVERSAL points to an original, and every REVERSAL does (FR-4.2, FR-4.5).
    CONSTRAINT ledger_transactions_reversal_check
        CHECK ((type = 'REVERSAL') = (reverses_transaction_id IS NOT NULL))
);

CREATE TABLE ledger_entries (
    id             uuid    NOT NULL,
    transaction_id uuid    NOT NULL,
    wallet_id      uuid    NOT NULL,
    currency       char(3) NOT NULL,
    amount_minor   bigint  NOT NULL, -- signed: negative = debit, positive = credit (TBD-2)
    seq            bigint  NOT NULL, -- per-wallet position in the hash chain (FR-4.6)
    hmac           bytea   NOT NULL, -- HMAC-SHA-256, format in ADR-0008 §3
    CONSTRAINT ledger_entries_pkey PRIMARY KEY (id),
    CONSTRAINT ledger_entries_transaction_fkey
        FOREIGN KEY (transaction_id) REFERENCES ledger_transactions (id),
    CONSTRAINT ledger_entries_wallet_currency_fkey
        FOREIGN KEY (wallet_id, currency) REFERENCES wallets (id, currency),
    CONSTRAINT ledger_entries_amount_check CHECK (amount_minor <> 0),
    CONSTRAINT ledger_entries_seq_check CHECK (seq >= 1),
    CONSTRAINT ledger_entries_hmac_check CHECK (octet_length(hmac) = 32),
    -- Serves the statement (FR-1.5) and the chain walk (FR-5.5) as well.
    CONSTRAINT ledger_entries_wallet_seq_key UNIQUE (wallet_id, seq)
);

-- PostgreSQL doesn't index foreign-key columns on its own. Used by FR-4.7, reversals and FR-5.3.
CREATE INDEX ledger_entries_transaction_idx ON ledger_entries (transaction_id);

CREATE TABLE idempotency_keys (
    idempotency_key       varchar(255) NOT NULL,
    request_fingerprint   bytea        NOT NULL,
    response_status       smallint     NOT NULL,
    response_content_type varchar(100) NOT NULL,
    response_body         text         NOT NULL, -- the exact bytes sent, not jsonb
    created_at            timestamptz  NOT NULL,
    CONSTRAINT idempotency_keys_pkey PRIMARY KEY (idempotency_key),
    CONSTRAINT idempotency_keys_fingerprint_check CHECK (octet_length(request_fingerprint) = 32),
    -- The only statuses FR-2.6 stores.
    CONSTRAINT idempotency_keys_status_check CHECK (response_status IN (201, 404, 409, 422))
);

-- The 24-hour purge deletes by age (FR-2.7, ADR-0007 §5).
CREATE INDEX idempotency_keys_created_at_idx ON idempotency_keys (created_at);

CREATE TABLE ledger_metadata (
    name       text        NOT NULL,
    value      bytea       NOT NULL,
    created_at timestamptz NOT NULL,
    CONSTRAINT ledger_metadata_pkey PRIMARY KEY (name),
    CONSTRAINT ledger_metadata_key_check_length_check
        CHECK (name <> 'hmac_key_check' OR octet_length(value) = 32)
);

-- ---------------------------------------------------------------------------------------------
-- Append-only triggers (FR-4.1, NFR-INT-3, ADR-0008 §1)
-- ---------------------------------------------------------------------------------------------

CREATE FUNCTION reject_ledger_mutation() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'ledger table % is append-only: % rejected', TG_TABLE_NAME, TG_OP;
END;
$$;

-- Statement level, so a statement that matches no rows is rejected too. TRUNCATE triggers can
-- only be statement level. ENABLE ALWAYS keeps them firing when session_replication_role is
-- 'replica'.
CREATE TRIGGER ledger_transactions_reject_update_delete
    BEFORE UPDATE OR DELETE ON ledger_transactions
    FOR EACH STATEMENT EXECUTE FUNCTION reject_ledger_mutation();
CREATE TRIGGER ledger_transactions_reject_truncate
    BEFORE TRUNCATE ON ledger_transactions
    FOR EACH STATEMENT EXECUTE FUNCTION reject_ledger_mutation();
ALTER TABLE ledger_transactions ENABLE ALWAYS TRIGGER ledger_transactions_reject_update_delete;
ALTER TABLE ledger_transactions ENABLE ALWAYS TRIGGER ledger_transactions_reject_truncate;

CREATE TRIGGER ledger_entries_reject_update_delete
    BEFORE UPDATE OR DELETE ON ledger_entries
    FOR EACH STATEMENT EXECUTE FUNCTION reject_ledger_mutation();
CREATE TRIGGER ledger_entries_reject_truncate
    BEFORE TRUNCATE ON ledger_entries
    FOR EACH STATEMENT EXECUTE FUNCTION reject_ledger_mutation();
ALTER TABLE ledger_entries ENABLE ALWAYS TRIGGER ledger_entries_reject_update_delete;
ALTER TABLE ledger_entries ENABLE ALWAYS TRIGGER ledger_entries_reject_truncate;

CREATE TRIGGER ledger_metadata_reject_update_delete
    BEFORE UPDATE OR DELETE ON ledger_metadata
    FOR EACH STATEMENT EXECUTE FUNCTION reject_ledger_mutation();
CREATE TRIGGER ledger_metadata_reject_truncate
    BEFORE TRUNCATE ON ledger_metadata
    FOR EACH STATEMENT EXECUTE FUNCTION reject_ledger_mutation();
ALTER TABLE ledger_metadata ENABLE ALWAYS TRIGGER ledger_metadata_reject_update_delete;
ALTER TABLE ledger_metadata ENABLE ALWAYS TRIGGER ledger_metadata_reject_truncate;

-- ---------------------------------------------------------------------------------------------
-- Runtime role grants (FR-4.1, ADR-0008 §2, ADR-0007 §4)
-- ---------------------------------------------------------------------------------------------
-- ledger_app owns nothing and gets only what the application needs. No TRUNCATE, REFERENCES or
-- TRIGGER anywhere, no CREATE on the schema, and nothing on flyway_schema_history.

GRANT SELECT, INSERT ON users TO ledger_app;
GRANT SELECT, INSERT ON wallets TO ledger_app;
-- The cached balance (NFR-INT-4). Also the privilege SELECT ... FOR UPDATE needs (ADR-0006).
GRANT UPDATE (balance_minor) ON wallets TO ledger_app;
GRANT SELECT, INSERT ON ledger_transactions TO ledger_app;
GRANT SELECT, INSERT ON ledger_entries TO ledger_app;
-- DELETE for the 24-hour purge (FR-2.7). No UPDATE: a record is written once (ADR-0007 §4).
GRANT SELECT, INSERT, DELETE ON idempotency_keys TO ledger_app;
GRANT SELECT, INSERT ON ledger_metadata TO ledger_app;
