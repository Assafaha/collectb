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

All five users share the same password.

| Email | Password | Display name | Actor type | Role (scope) | Notes |
|---|---|---|---|---|---|
| `padmin@example.com` | `abc123` | Assaf Aharoni | `PLATFORM_ADMIN` | `PLATFORM_ADMIN` (platform-wide) | Root seed user. Can manage brands and identity, read any collector (`COLLECTOR_PROFILE:READ_ANY`), and suspend, reinstate or close collectors (`COLLECTOR_PROFILE:SUSPEND_ANY`, `COLLECTOR_PROFILE:CLOSE_ANY`). |
| `buser2@example.com` | `abc123` | buser2 | `BRAND_USER` | `BRAND_ADMIN` (scope: brand `POKEMON`) | Manages only the Pokemon brand. Author of the sample catalog and packs. |
| `buser1@example.com` | `abc123` | buser1 | `BRAND_USER` | `BRAND_ADMIN` (scope: brand `POKEMON`) | Manages only the Pokemon brand. Approved the sample catalog and packs. With two brand admins, content one creates or last edits can be reviewed by the other (never by its creator or last editor). |
| `omri@example.com` | `abc123` | Omri Harari | `COLLECTOR` | `COLLECTOR` (own account) | Has a collector profile: account `ACTIVE`, eligibility `ELIGIBLE`, KYC and onboarding `NOT_STARTED`. A confirmed birth date and place (US, NY), so the purchase age and place checks pass. |
| `assaf@example.com` | `abc123` | assaf | `COLLECTOR` | `COLLECTOR` (own account) | Second collector, with the same profile state as Omri but an empty collection. |

## Sample catalog (Pokemon brand)

Also development-only (context `dev-seed`, `007-seed-catalog-demo.xml` + `catalog-demo.sql`): one
`PUBLISHED` collection `CELEBRATIONS-25` with one `PUBLISHED` template `CHARIZARD-004` (Charizard 4/102,
`Holo Rare`, edition size 1000) and its artwork, so the portal has content without creating it by hand.
It was authored by `buser2@example.com` and approved by `buser1@example.com`, matching the independent-review rule.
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
storage the rows exist but the image is not uploaded. The portal does not render images yet. Cards get their metadata
file (CAT-09) when a pack is filled; the seeded templates carry no metadata fields.

Notes:
- Passwords are stored as Argon2id hashes (`{argon2}` prefix); the plaintext above is only what you
  type at login.
- `padmin@example.com` also has a placeholder Google OIDC credential record with no usable secret.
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
the pool. The eight issued cards have tokens on the pretend chain (`025-seed-card-tokens-demo.xml`), so they can be sent to another
collector. The Celebrations Charizard is deliberately left without ADCs, because ADC tests use it as their scratch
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

## Sample packs (Pokemon brand)

Also development-only (context `dev-seed`, `014-seed-pack-demo.xml` + `pack-demo.sql`). Pack ids are
`77777777-0000-0000-0000-000000000NNN`, where `NNN` is the number below. Packs 1 to 7 are on sale.

| # | Pack | Cards | Price | State | Odds |
|---|---|---|---|---|---|
| 1 | Kanto Mini Pack | 3 | $1.99 | Published | 2 Common; 1 Uncommon 80% / Rare 20% |
| 2 | Kanto Booster | 5 | $4.99 | Published | 3 Common; 1 Uncommon; 1 Rare 70% / Holo 25% / Ultra 5% |
| 3 | Kanto Classic Booster | 10 | $9.99 | Published | 6 Common; 3 Uncommon; 1 Rare 65% / Holo 25% / Ultra 8% / Secret 2% |
| 4 | Kanto Jumbo Box | 20 | $17.99 | Published | 12 Common; 5 Uncommon; 2 Rare; 1 Holo 90% / Ultra 10% |
| 5 | Kanto Premium Pack | 5 | $19.99 | Published | 2 Uncommon; 2 Rare; 1 Holo 70% / Ultra 25% / Secret 5% |
| 6 | Ultra Chase Card | 1 | $29.99 | Published | Ultra 80% / Secret 20% |
| 7 | Celebrations Charizard | 1 | $14.99 | Published | Holo (the Celebrations set) |
| 8 | Kanto Holiday Pack (coming soon) | 5 | $7.99 | Published, sale starts 30 days after seeding | 4 Common; 1 Holo |
| 9 | Kanto Evolution Pack (draft) | 5 | $5.99 | Draft | 3 Uncommon; 2 Rare |
| 10 | Kanto Starter Pack (in review) | 3 | $2.99 | Ready for review | 3 Common 70% / Uncommon 30% |
| 11 | Kanto Collector Pack (approved) | 6 | $12.99 | Approved, not published | 5 Uncommon 80% / Rare 20%; 1 Ultra |

Secret Rare templates have 10 copies each and Ultra Rare 50, so packs that can draw them sell out first. The brand
also gets commercial terms (10 minute hold, 15% platform fee, monthly payout), without which a held pack cannot be
paid for. Packs can be browsed at the collector portal's `/packs`; there is no buying from the portal yet.

## Other seeded data

| What | Value |
|---|---|
| Brand | `POKEMON` ("Pokemon"), id `11111111-1111-1111-1111-111111111111`, license `ACTIVE` |
| Roles | `COLLECTOR`, `BRAND_VIEWER`, `BRAND_EDITOR`, `BRAND_ADMIN`, `PLATFORM_ADMIN`, `SUPPORT_AGENT`, `COMPLIANCE_OFFICER`, `SERVICE_ACCOUNT` |
| OAuth2 client | `collectb-web` (redirect URIs for the admin portal at `http://127.0.0.1:3000/callback`; from `collectb.oauth2.clients.admin-origins`; see `Oauth2ClientSeeder`) |

## Local endpoints

| What | URL |
|---|---|
| Platform API | http://localhost:8080 |
| Admin portal (`npm start` in `collectb-admin-portal/`) | http://127.0.0.1:3000 |
| PostgreSQL (`docker compose up -d`) | `localhost:5432`, database `collectdb`, user `collectdb` (owns the tables). The API itself runs as `collectb_app`, created by changeset 000-01 (PK-26) |

## Resetting local data

The seed runs once on an empty database. After editing changesets or seed data (allowed until the
platform goes public, see `CLAUDE.md`), recreate the local database:

```bash
docker compose down -v && docker compose up -d
```

Integration tests use Testcontainers and always start from an empty database.
