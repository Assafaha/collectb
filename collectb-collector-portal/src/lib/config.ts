/**
 * Public, non-secret configuration. Everything here is safe to ship to the browser: the collector
 * client is a PKCE public client with no secret (see Oauth2ClientSeeder in collectb-identity).
 */

/** OAuth client id of this portal, registered at the authorization server (separate from the admin portal's). */
export const COLLECTOR_CLIENT_ID = "collectb-collector";

/** The authorization server's issuer, exactly as it appears in tokens (collectb.oauth2.issuer-uri). */
export const ISSUER = process.env.NEXT_PUBLIC_ISSUER ?? "http://localhost:8080";

/** Where brand and platform users are sent (the Angular admin portal). */
export const BRAND_PORTAL_URL = process.env.NEXT_PUBLIC_BRAND_PORTAL_URL ?? "http://127.0.0.1:3000";

export const OAUTH_SCOPE = "openid collectb.read collectb.write";
