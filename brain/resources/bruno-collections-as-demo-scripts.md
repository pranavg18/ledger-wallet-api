---
type: research
created: 2026-12-01
author: rudra-shroff06
tags: [bruno, demo, api-client, testing]
requirements: [FR-2.3, FR-3.1, FR-4.3, NFR-SEC-4]
sources: [https://docs.usebruno.com/variables/overview, https://docs.usebruno.com/variables/runtime-variables, https://docs.usebruno.com/bru-cli/run/overview]
---

# Bruno collections as tested demo scripts

**TL;DR:** A Bruno request can save values from a response with `bru.setVar` and the next request
can use them as `{{name}}`, so a collection can be written as a demo script that needs no copying
of IDs. Those runtime variables live only as long as the Bruno app session, or one `bru run`,
so the CLI has to be given the whole sequence in one run.

## My takeaway

Preparing my Stage 4 demo segment, I found that the collection couldn't actually perform it.
`Transfer` used `{{$randomUUID}}`, a new key on every send, so "resend with the same key" was
impossible. `Reverse transaction` read a `transactionId` that only `Deposit` set, so it would have
reversed the wrong transaction. The Java tests were all green, because they don't use the
collection. Nothing had run the collection itself until I ran it with the Bruno CLI (#163).

## Key ideas

- **Scopes and precedence.** Bruno has global, environment, collection, folder, request and
  runtime variables. Runtime variables have the highest precedence, so a value a script sets wins
  over an environment value of the same name.
- **Runtime variables are ephemeral.** `bru.setVar(name, value)` creates one, typically in a
  post-response script, and `bru.getVar` reads it in a pre-request script. They're shared by every
  request in the collection and lost when the app is closed or restarted.
- **The CLI runs requests in the order given.** `bru run a.bru b.bru` runs them in that order,
  folders and files can be mixed, and the same file can be listed twice (our run created two users
  by repeating the two wallet requests). Each `bru run` process starts with no runtime variables.
- **Overrides.** `--env <name>` picks an environment and `--env-var name=value` overrides one
  variable. Bruno's docs say secrets set in the app aren't persisted to disk for the CLI and
  should be passed with `--env-var`, which has its own risk ([[secrets-on-the-command-line]]).
  `--env-file` reads a whole `.bru` environment file instead.
- **Two kinds of checks.** `assert` blocks compare simple values (`res.status: eq 201`). `tests`
  blocks run JavaScript with `expect`, for anything conditional, such as "201, or 422 with
  `INSUFFICIENT_FUNDS`".

## Implications for our project

- **Replay (FR-2.3):** `Transfer` now sets `transferKey` in a pre-request script and uses it as the
  `Idempotency-Key`, and `Replay transfer` sends the same key, the same pattern as `Deposit` and
  `Replay deposit`. A `{{$randomUUID}}` key is right only for requests that are never replayed,
  such as `Concurrent transfer`.
- **IDs flow by themselves:** `Create INR wallet` makes the newest wallet `sourceWalletId` and the
  previous one `destinationWalletId`, and `Transfer` saves `transferId` for the two reversal
  requests (FR-4.3). The presenter never pastes an ID live.
- **Races need two clients (FR-3.1):** one Bruno runner sends requests one after another, so the
  concurrent step uses two `bru run` processes started together. The rehearsal got one 201 in
  51 ms and one 422 in 202 ms, the second having waited for the wallet lock.
- **Run the collection before review:** a `.bru` change counts as tested only after a recorded
  CLI run, as Aprajita's Stage 3 review also concluded. Both the Java tests and the Bruno run are
  needed, because they check different things.

## Related

- [[secrets-on-the-command-line]]: why the admin token shouldn't go on the `bru` command line
- [[idempotency-keys]]: what the replay request demonstrates
- [[testing-concurrency-in-java]]: the automated version of the concurrent step
- [[engineering-process]]
