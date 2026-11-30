# API client collection

Bruno collection (https://www.usebruno.com) for manual testing and the Stage 4 live demo.
Bruno stores requests as plain-text `.bru` files, so the collection is versioned and reviewed like
code. Postman users can import `docs/openapi.yaml` instead.

Requests currently included:

- `users-and-wallets/`: create user, create wallet, get wallet, list entries (FR-1)
- `deposits/`: folder reserved for the deposit endpoint
- `transfers/`: post one transfer (FR-2.8, FR-2.9)
- `transactions-and-reversals/`: read a transaction and reverse one (FR-4.2, FR-4.7)
- `reconciliation/`: folder reserved for the reconciliation request (FR-5)

Keep tokens in a Bruno environment file that is **not** committed (`environments/*.bru` holding
secrets is listed in `.gitignore`).

Set `sourceWalletId`, `destinationWalletId` and `transactionId` in your local environment before
running the corresponding requests. Set `adminToken` to the local `ADMIN_TOKEN` value for reversal.
