# Development seed data

Reference for the data the application creates in an empty local database, so you don't have to
dig through the changelogs. **Development only**: these credentials exist solely in local and
test databases and must never be used or reproduced in any shared, staging or production
environment.

Source of truth: `collectb-platform-api/src/main/resources/db/changelog/changes/005-seed-identity.xml`
(roles, permissions, role-permission grants) and `.../changes/insert.sql` (users, credentials,
brand, role assignments, collector profile). If the seed changes, update this file too.

## Platform users

All three users share the same password.

| Email | Password | Display name | Actor type | Role (scope) | Notes |
|---|---|---|---|---|---|
| `admin@example.com` | `abc123` | Assaf Aharoni | `PLATFORM_ADMIN` | `PLATFORM_ADMIN` (platform-wide) | Root seed user. Can manage brands and identity, and read any collector (`COLLECTOR_PROFILE:READ_ANY`). |
| `Satoshi@example.com` | `abc123` | Satoshi | `BRAND_USER` | `BRAND_ADMIN` (scope: brand `POKEMON`) | Manages only the Pokemon brand. Email has a capital `S`. |
| `omri@example.com` | `abc123` | Omri Harari | `COLLECTOR` | `COLLECTOR` (own account) | Has a collector profile: account `ACTIVE`, eligibility `ELIGIBLE`, KYC and onboarding `NOT_STARTED`. |

Notes:
- Passwords are stored as Argon2id hashes (`{argon2}` prefix); the plaintext above is only what you
  type at login.
- `admin@example.com` also has a placeholder Google OIDC credential record with no usable secret.
  It is not a way to log in.
- Login is OAuth2 authorization code + PKCE only (no password grant). For API smoke tests there is
  also `POST /api/v1/auth/login` with `{"email": "...", "password": "..."}`, which returns an
  `accessToken`.
- Anyone who registers through `POST /api/v1/auth/register` becomes a `COLLECTOR` with an automatic
  collector profile. Those users are not part of the seed.

## Other seeded data

| What | Value |
|---|---|
| Brand | `POKEMON` ("Pokemon"), id `11111111-1111-1111-1111-111111111111`, license `ACTIVE` |
| Roles | `COLLECTOR`, `BRAND_VIEWER`, `BRAND_EDITOR`, `BRAND_ADMIN`, `PLATFORM_ADMIN`, `SUPPORT_AGENT`, `COMPLIANCE_OFFICER`, `SERVICE_ACCOUNT` |
| OAuth2 client | `collectb-web` (redirect URIs for the admin portal at `http://127.0.0.1:3000/callback`; see `Oauth2ClientSeeder`) |

## Local endpoints

| What | URL |
|---|---|
| Platform API | http://localhost:8080 |
| Admin portal (`npm start` in `collectb-admin-portal/`) | http://127.0.0.1:3000 |
| PostgreSQL (`docker compose up -d`) | `localhost:5432`, database `collectdb`, user `collectdb` |

## Resetting local data

The seed runs once on an empty database. After editing changesets or seed data (allowed until the
platform goes public, see `CLAUDE.md`), recreate the local database:

```bash
docker compose down -v && docker compose up -d
```

Integration tests use Testcontainers and always start from an empty database.
