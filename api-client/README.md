# API client collection

Bruno collection (https://www.usebruno.com) for manual testing and the Stage 4 live demo.
Bruno stores requests as plain-text `.bru` files, so the collection is versioned and reviewed like
code. Postman users can import `docs/openapi.yaml` instead.

Requests currently included:

- `users-and-wallets/`: create user, create wallet, get wallet, list entries (FR-1)
- `deposits/`: deposit and replay it with the same key (FR-1.6, FR-2.3)
- `transfers/`: transfer, replay it with the same key, and a 6,000 transfer to run from two
  clients at once (FR-2.3, FR-2.8, FR-2.9, FR-3.1)
- `transactions-and-reversals/`: read a transaction, reverse the transfer, and try to reverse it
  again (FR-4.2, FR-4.3, FR-4.7)
- `reconciliation/`: run reconciliation, and the same request without a token or without
  accepting JSON (FR-5, NFR-SEC-4)

Keep tokens in a Bruno environment file that is **not** committed (`environments/*.bru` holding
secrets is listed in `.gitignore`).

"Create INR wallet" sets `sourceWalletId` (the newest wallet) and `destinationWalletId` (the one
before it), "Deposit" sets `transactionId`, and "Transfer" sets `transferId` for the reversal.
Set `adminToken` to the local `ADMIN_TOKEN` value for reversal.

To run requests from the command line, use Bruno CLI 4.4.0 from this folder, for example
`npx @usebruno/cli@4.4.0 run transfers/transfer.bru --env local`. Script variables such as
`transferId` carry over only within one `bru run`, so list a whole sequence in one run. **Don't pass
`adminToken` with `--env-var` through `npx`:** npm prints the full command line, token included.
Put it in a separate environment file, for example `environments/demo.bru`. `.gitignore` keeps every
environment file except `local.bru` and `local-alt-port.bru` out of Git.
