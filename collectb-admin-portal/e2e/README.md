# Portal end-to-end tests (Playwright)

Browser tests that drive the real portal against the real API (OAuth2 authorization code + PKCE login, AG Grid,
dialogs, image upload to MinIO). They complement the Vitest unit tests, which run in jsdom and cannot see layout,
login or image loading.

## Run locally

1. Start the stack (Windows): `powershell -File scripts/dev.ps1 -NoBrowser` (add `-ResetDb` for a clean seeded database).
   The tests expect the portal on `http://127.0.0.1:3000` (override with `E2E_BASE_URL`), the API on :8080 and MinIO storage.
2. Put the dev seed password (see `docs/dev-seed-data.md`) in `collectb-admin-portal/e2e/.env.local`
   (gitignored) as `E2E_PASSWORD=...`, or export it in the shell. It is never committed.
3. `cd collectb-admin-portal && npx playwright install chromium` (once), then `npm run e2e`.

On failure a screenshot and a trace are kept in `e2e-results/` (`npx playwright show-trace <trace.zip>`); the HTML
report is in `e2e-report/`.

## What they cover

- `catalog-smoke.e2e.ts`: sign in, catalog tabs and grids, the seeded template, thumbnail loading and the large image view, the template details dialog (metadata URI).
- `catalog-workflow.e2e.ts`: create/edit a collection through the dialog, template validation and inline media upload, the author never being offered the review, the reviewer approving the collection, publishing the template and then the collection, and delete with confirmation.

## Notes

- Tests are serial and use a unique code per run (`runId`), so they repeat without resetting the database. They do leave
  collections, templates and media behind; use `dev.ps1 -ResetDb` to clean up.
- Catalog rules the flow follows: a template can be reviewed/published only after its collection is approved, and a
  collection can be published only after it has a published template.
- Seeded users: the author is `Satoshi@example.com`, the independent reviewer `reviewer@example.com` (the creator or
  last editor can never review their own work).
