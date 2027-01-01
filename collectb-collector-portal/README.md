# Collectb collector portal

Next.js 16 (App Router) app: the public landing page and, behind login, the collector surface
(D-12). Talks only to the Platform API.

```bash
npm install
npm run dev      # http://127.0.0.1:3001 (port fixed; must match the redirect URIs below)
npm test         # Vitest
npm run lint
npm run build:check   # production build with the made-up addresses of .env.check, to see that it builds
```

The whole stack starts with `powershell -File scripts/dev.ps1` (collector portal on :3001).

## Pages

Every page shares one menu: Packs on sale, Collections, Profile (Sign in for a visitor).

- Public: `/` landing, `/register` sign-up, `/packs` the shop (one 3D pack at a time, `?page=` is its place in the list; see `src/components/pack/`), `/collections` and `/collections/{id}`.
- Signed in: `/checkout`, and everything that is the collector's own under Profile: `/profile` (My collection),
  `/profile/packs` (My packs), `/profile/offers` (cards offered to and by the collector), `/profile/account` (details for the age and place checks).

## Sign-in

Authorization Code + PKCE against the shared authorization server, as a public client with no
secret. Every auth endpoint is a path on this app's own origin, proxied to the API by the
rewrites in `next.config.ts` (`/api`, `/oauth2`, `/login`, `/mfa`, `/logout`, `/.well-known`), so no CORS
setup is needed. Because of that proxy this app must not define routes named `/login`, `/mfa` or `/logout`;
it uses `/sign-in`.

OAuth client `collectb-collector` (seeded by `Oauth2ClientSeeder`):

| Setting | Value |
|---|---|
| Redirect URIs (development) | `http://127.0.0.1:3001/callback`, `http://localhost:3001/callback` |
| Post-logout redirect URIs (development) | `http://127.0.0.1:3001/`, `http://localhost:3001/` |
| Scopes | `openid collectb.read collectb.write` |

Elsewhere they are made from this portal's origins in the API's `collectb.oauth2.clients.collector-origins`. After sign-in, `/api/v1/me` roles decide
the portal: brand-only users are told so on `/brand-account`, with a link to the brand portal (`NEXT_PUBLIC_BRAND_PORTAL_URL`), users with
both kinds of role choose once and the choice is remembered.

Environment, optional in development. `npm run build` needs all three and stops unless the two public ones are https addresses
with a public host name, because a build keeps them: `NEXT_PUBLIC_ISSUER` (default `http://localhost:8080`),
`NEXT_PUBLIC_BRAND_PORTAL_URL` (default `http://127.0.0.1:3000`), `PLATFORM_API_URL` (rewrite
target, default `http://localhost:8080`).

**Behind a proxy.** This app's rewrites do not add the visitor's address: they pass on the `X-Forwarded-For` they get. Name this
server in the API's `collectb.web.trusted-proxies` only when it can be reached solely through a load balancer that adds the
address, or a visitor can pretend to come from anywhere.
