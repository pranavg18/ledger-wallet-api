-- Creates the two database roles of ADR-0008 §2. Roles belong to the whole PostgreSQL cluster, so
-- they are created here rather than in a Flyway migration.
--
-- Runs once, as the container's superuser, when a fresh data directory is initialised:
--   - local development: mounted into the Compose service (compose.yaml)
--   - tests: copied into every Testcontainers PostgreSQL (TestcontainersConfiguration)
-- Passwords are throwaway development values, not secrets (NFR-SEC-3). Other environments
-- create the roles themselves with their own passwords.

-- Owns every table, function and trigger, and runs Flyway (spring.flyway.user).
CREATE ROLE ledger_owner LOGIN PASSWORD 'ledger_owner' NOSUPERUSER NOCREATEDB NOCREATEROLE;

-- The application's role (spring.datasource.username). Owns nothing; V1 grants what it needs.
CREATE ROLE ledger_app LOGIN PASSWORD 'ledger_app' NOSUPERUSER NOCREATEDB NOCREATEROLE;

-- Since PostgreSQL 15, PUBLIC no longer has CREATE on the public schema.
GRANT CREATE ON SCHEMA public TO ledger_owner;
