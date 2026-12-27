# Collector app plan

Drafted 2026-12-08. The order of work, for web and mobile. Task ids refer to the Taskbridge board.

**Screen mock-ups:** [collector-app-plan.html](collector-app-plan.html) (open in a browser).

**Owner requirement:** collectors see their ADCs in a nice visualized view (R-15; binder and showcase modes proposed in R-20).

## Scope

The collector app is `collectb-collector-portal` (Next.js web). Mobile (React Native with Expo) comes after the web flow is proven (D-12).

A collector should be able to: sign up and sign in, browse and buy sealed packs, open them, see their collection, check that an item is authentic, and transfer a sealed pack. Listings and swaps stay out. Sending a single card and bidding for one were requested on 2026-12-27 and are designed in [collector-trading.md](collector-trading.md).

## Where it stands

As of 2026-12-08; the board has the current state.

- Built: landing page, sign-up, sign-in (Authorization Code + PKCE), signed-in home placeholder, read-only profile, shared UI foundation (R-11), vault list API (R-01), pack definition schema (PK-10), 60 demo templates (R-27).
- In review: session lifetime (R-09), anonymous brand list (R-10).
- No production code creates ADCs and the dev seed has no owned ones, so a vault has nothing to show (R-14).
- Collectors and anonymous visitors cannot read collections, templates or media; those services require brand roles (R-13).

## Order of work

D-12 put the public verification page first. The owner approved (2026-12-08) moving it to phase 4, because it waits on passport (A-10) and blockchain (B-07) work and several open decisions, while the other screens do not.

### Phase 0 - Unblock (small, first)

| Item | Why |
|---|---|
| Check whether a session ends after 15 minutes, and fix it | The authorization server by default gives public clients no refresh token. Read from the code and framework behavior, **not tested**. It would break checkout. |
| Limit the public brand list | `GET /api/v1/brands` is anonymous and returns every brand with `licenseStatus` and `createdByUserId`. |
| Decide D-03 (recommended: sandbox custody and chain first) | The mint batch (PK-34) needs B-01 to B-04. |
| Decide D-07 | Blocks the outbox (E-01), which blocks purchase (PK-31). |
| Decide the D-04 hash format, or defer reveal salts explicitly | Sealed packs need a per-ADC salt (PK-04). |

### Phase 1 - Look and feel (no backend needed)

- Design tokens, page layout, navigation, card component, loading, empty and error states. Mobile width first.
- Throwaway pack-opening prototype on fake data, tried on a mid-range phone before choosing animation libraries.

### Phase 2 - My collection

- R-01 vault API (in progress).
- Published-only read APIs for brand, collection, template and media, with collector-safe response types.
- Dev seed with a few owned ADCs.
- Vault grid and item detail pages, including a visible "confirming" state.
- A way to keep portal API types in step with the backend (generated types or contract tests).

### Phase 3 - Buy and open packs

1. Pack definitions: PK-10, PK-11, PK-12, and PK-13 (brand portal screens, or seed packs at first).
2. Hold and draw: PK-20, PK-21, PK-22, with brand terms PK-40.
3. Payment and fill: PK-30 (mock provider), E-01, PK-31.
4. Mint and open: B-01 to B-04, PK-34, PK-32.
5. Collector side: PK-50, PK-51, PK-63.

Two rules to add to acceptance criteria:

- The vault (R-01) must not show ADCs of a held or sealed pack, or the contents leak before opening.
- PK-63 (age and country check) needs a birth date and country. The collector profile has neither, and there is no profile update endpoint.

### Phase 4 - Verification

D-04, D-06, D-10, the rest of custody and blockchain (K-*, B-05 onwards), A-07, A-10, A-12, then R-02, R-03 and R-04. The public page is server-rendered and calls anonymous endpoints.

### Phase 5 - After purchase

Sealed pack transfer (PK-33), refund safeguard (PK-35), collector export (X-01), in-app notifications (E-08, E-09).

### Gate before public launch

- Email verification, password reset, rate limiting, server-side password policy.
- Token storage review (tokens are in `sessionStorage`, logout revokes nothing); consider a backend-for-frontend before real payments.
- Production proxy setup: the portal currently forwards the whole `/api`, admin routes included.
- Legal sign-off (PK-06), production payment provider (PK-60, PK-61), abuse controls (PK-62).

## Mobile app

React Native with Expo, using the same API and design tokens. Starts once the web collection view is stable.

- M1 (R-23): sign-in, collection gallery, item detail, showcase, tilt-driven foil.
- M2 (R-24): open and transfer sealed packs, push notifications.
- M3 (R-25): buying in the app, only after app-store rules for digital goods are checked.
- Idea (R-26): scan a code to verify.

## Board cards added 2026-12-08

R-09 session, R-10 brand list, R-11 UI foundation, R-12 pack-opening prototype, R-13 collector read APIs, R-14 seed data, R-15 collection view, R-16 API types, R-17 profile fields, R-18 account hardening, R-19 this plan, R-20 binder and showcase, R-21 rarity list, R-22 artwork and thumbnails, R-23 to R-26 mobile.

## Decisions for the owner

1. D-03: sandbox first (recommended), or a real testnet before packs.
2. D-07, and the D-04 hash format.
3. Binder and showcase modes (R-20), and a fixed rarity list (R-21).
