# ADR-0013: Local release and course demo

- **Status:** Accepted
- **Date:** 2026-11-29 (accepted 2026-12-01)
- **Deciders:** Pranav Goyal, Aprajita Agarwal, Rudra Hardik Shroff and Tanuj Hardikkumar Shah
- **Requirements:** TBD-3, C-1, C-2, A-3, NFR-PORT-1, NFR-OBS-1, TQ-5
- **Issue / PR:** [#63](https://github.com/pranavg18/ledger-wallet-api/issues/63) (T3.18)

## Context

SRS v1.3 §2.4 specifies a local Java 21 service and PostgreSQL 17. Section 2.3 assumes trusted
clients for ordinary wallet operations, and §3.4 places TLS termination outside course scope.
The implementation plan calls for a live Bruno demo in Stage 4. TBD-3 asks whether release
1.0 will also provide a service image or hosted demo.

The [deployment diagram](../architecture.md) already describes two setups. Developers use a
durable Compose database. Maven verification uses disposable PostgreSQL via Testcontainers
under [ADR-0003](0003-postgresql-flyway-testcontainers.md).

## Options considered

1. **Run the packaged Java app locally with Compose PostgreSQL.** Reuses the build, setup and
   local-check procedure the team exercises. Each person needs a compatible JDK and Docker.
2. **Package the service as a Docker image.** Makes the app runtime portable as an image and
   enables a two-service Compose stack. This adds image maintenance, platform verification,
   and image distribution for a demo that already runs from the packaged Java app.
3. **Host a shared demo.** Lets reviewers try the API remotely. It needs a network boundary,
   secret configuration, database operations, and an access model for wallet operations that
   the SRS treats as trusted local traffic.

## Decision

Use one API instance on the developer or presenter laptop for release 1.0 and the course demo.
Run the Java app with PostgreSQL 17 from [`compose.yaml`](../../compose.yaml) and use Bruno on
the same machine. Build and run from the repository root. The clean build removes older JARs
so the launch command matches one artifact.

```bash
./mvnw clean package -DskipTests
docker compose up -d
SPRING_PROFILES_ACTIVE=local java -jar target/ledger-wallet-api-*.jar
```

The packaged JAR requires the explicit `local` profile to load the development HMAC key.
The Maven `spring-boot:run` goal selects that profile automatically.
SRS v1.4 closes TBD-3 in Appendix C. The same-laptop setup is the release target.
A separate service image and a hosted demo are outside the scope of release 1.0.

Use the project-provided development HMAC key for local runs and tests (NFR-PORT-1 and
[ADR-0008](0008-ledger-immutability-and-hash-chain.md)). Set `ADMIN_TOKEN` in the launch shell
before demonstrating reversal or reconciliation and send it in `X-Admin-Token` from Bruno. The
[user guide](../user-guide.md#packaged-jar-for-the-release-and-demo) shows both shell commands.
Keep the Compose database in its named volume
for ordinary development. Run Maven verification against a separate disposable PostgreSQL
instance in development and CI, and use [`/actuator/health`](../openapi.yaml) to check that the
demo app can reach its database before the walkthrough (NFR-OBS-1, TQ-5).

## Consequences

- The same local setup supports development, acceptance testing and the Stage 4 demo.
- Reviewers run the release locally with JDK 21 and Docker. Hosting and publishing a separate
  service image would require a follow-up decision.
- Rehearse the Bruno walkthrough on the demo laptop with local PostgreSQL. The release
  candidate's Maven and GitHub Actions results go in the [test plan](../testing.md#ci-results-log).
- On the demo laptop, use a fresh Compose volume so the init script creates `ledger_owner`
  and `ledger_app`. If the volume predates V1, back up any data you need before using
  `docker compose down -v` to discard the old development volume.

## Brain notes cited

- [[testcontainers-isolated-postgresql-tests]] explains the boundary between the local database
  and the disposable test database.
- [[github-actions-maven-gitleaks]] describes how CI verifies the build on a fresh runner.
