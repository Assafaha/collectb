# Development seed data

Reference for the data the application creates in an empty local database, so you don't have to
dig through the changelogs. **Development only**: these credentials exist solely in local and
test databases and must never be used or reproduced in any shared, staging or production
environment.

Source of truth: `collectb-platform-api/src/main/resources/db/changelog/changes/005-seed-identity.xml`
(roles, permissions, role-permission grants) and `.../changes/insert.sql` (users, credentials,
brand, role assignments, collector profile). If the seed changes, update this file too.

**It never runs in production.** The roles, permissions and grants are reference data and always
run. The users, credentials, brand and role assignments (`insert.sql`) are in the changeset
`005-seed-identity-data`, which has Liquibase context `dev-seed`. The base configuration sets
`spring.liquibase.contexts=baseline` (no seed); only `application-development.properties` adds
`dev-seed`. `DevSeedDataGuard` refuses to start the `prod`/`production` profiles if `dev-seed` is
active or no contexts are set (with no contexts Liquibase would run everything). A production
environment therefore starts with no users at all, so it needs its own first-admin bootstrap
(not built yet). Do not add `spring.liquibase.contexts` overrides to a shared environment.

## Platform users

All four users share the same password.

| Email | Password | Display name | Actor type | Role (scope) | Notes |
|---|---|---|---|---|---|
| `admin@example.com` | `abc123` | Assaf Aharoni | `PLATFORM_ADMIN` | `PLATFORM_ADMIN` (platform-wide) | Root seed user. Can manage brands and identity, read any collector (`COLLECTOR_PROFILE:READ_ANY`), and suspend, reinstate or close collectors (`COLLECTOR_PROFILE:SUSPEND_ANY`, `COLLECTOR_PROFILE:CLOSE_ANY`). |
| `Satoshi@example.com` | `abc123` | Satoshi | `BRAND_USER` | `BRAND_ADMIN` (scope: brand `POKEMON`) | Manages only the Pokemon brand. Email has a capital `S`. |
| `reviewer@example.com` | `abc123` | Brand Reviewer | `BRAND_USER` | `BRAND_ADMIN` (scope: brand `POKEMON`) | Second brand admin, so content created or last edited by Satoshi can be reviewed by someone else (the creator/last editor can never approve their own work). |
| `omri@example.com` | `abc123` | Omri Harari | `COLLECTOR` | `COLLECTOR` (own account) | Has a collector profile: account `ACTIVE`, eligibility `ELIGIBLE`, KYC and onboarding `NOT_STARTED`. |

## Sample catalog (Pokemon brand)

Also development-only (context `dev-seed`, `007-seed-catalog-demo.xml` + `catalog-demo.sql`): one
`PUBLISHED` collection `CELEBRATIONS-25` with one `PUBLISHED` template `CHARIZARD-004` (Charizard 4/102,
`Holo Rare`, edition size 1000) and its artwork, so the portal has content without creating it by hand.
It was authored by Satoshi and approved by `reviewer@example.com`, matching the independent-review rule.
The fixed ids are in the SQL.

A second `PUBLISHED` collection, `KANTO-DEMO`, holds 60 `PUBLISHED` templates for building packs. It is an
invented demo set (sample HP and edition sizes). Template ids are
`55555555-0000-0000-0000-000000000NNN`, where `NNN` is the Pokedex number. Every template has artwork: a card scan (600x825 PNG from the Base Set, Jungle and Fossil sets; Mew is the
Wizards Black Star promo) under `resources/dev-seed/`, with media asset ids
`33333333-0000-0000-0000-000000000NNN`. Charizard reuses the Celebrations artwork. To change one, replace its PNG and
its row (file name, SHA-256, size) in the `media_asset` list in `catalog-demo.sql`; `DevSeedCatalogIT` checks each
row against its file.

| Rarity | Templates | Edition size each |
|---|---|---|
| Common | 22 | 1000 |
| Uncommon | 16 | 500 |
| Rare | 10 | 250 |
| Holo Rare | 6 | 100 |
| Ultra Rare | 4 | 50 |
| Secret Rare | 2 | 10 |

Both collections have their edition serials provisioned, as approval would do. The demo changelog runs after
the ADC tables are created.

Each artwork row points at `s3://collectb-dev-media/brands/<brand>/media/<id>/<file>.png`. Liquibase
cannot upload files, so `DevSeedMediaUploader` puts every bundled image (`resources/dev-seed/<file>.png`)
there at startup, only in the development profile with `collectb.media.storage.type=s3` and that bucket (the
MinIO in `docker-compose.yml`); it skips if the object exists and never blocks startup. With the default local
storage the rows exist but the image is not uploaded. The portal does not render images yet. The metadata URI
is a placeholder (`https://example.com/...`); generating real metadata is task CAT-09.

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

## Sample Vault (collector `omri@example.com`)

Also development-only (context `dev-seed`, `012-seed-adc-demo.xml` + `adc-demo.sql`): nine ADCs owned by the seeded
collector, readable at `GET /api/v1/collectors/me/adcs`. Eight are `ISSUED`; Gyarados is `PENDING_ISSUANCE` with a
`SUBMITTED` mint, so the confirming state can be seen. They did not go through issuance or any chain (the `CONFIRMED`
mint status is only there because the schema requires it) and have no registry entries. ADC ids are
`66666666-0000-0000-0000-000000000NNN`, where `NNN` is the Pokedex number; their edition serials are marked taken in
the pool. The Celebrations Charizard is deliberately left without ADCs, because ADC tests use it as their scratch
template.

| Template | Rarity | Serial |
|---|---|---|
| Charizard (#6) | Secret Rare | 4 of 10 |
| Pidgey (#16) | Common | 218 of 1000 |
| Pikachu (#25) | Uncommon | 25 of 500 |
| Eevee (#133) | Uncommon | 87 of 500 |
| Snorlax (#143) | Rare | 41 of 250 |
| Dragonite (#149) | Holo Rare | 12 of 100 |
| Mewtwo (#150) | Ultra Rare | 7 of 50 |
| Mew (#151) | Secret Rare | 3 of 10 |
| Gyarados (#130, pending) | Holo Rare | 56 of 100 |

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
