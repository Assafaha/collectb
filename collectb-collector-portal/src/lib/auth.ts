import { UserManager, WebStorageStateStore, type User } from "oidc-client-ts";
import { COLLECTOR_CLIENT_ID, ISSUER, OAUTH_SCOPE } from "./config";

let manager: UserManager | null = null;

/**
 * The OIDC client (Authorization Code + PKCE, no client secret). Browser only.
 *
 * Every endpoint is deliberately a path on this app's own origin (proxied to the API by the
 * rewrites in next.config.ts), so the authorize redirect and the code exchange never cross
 * origins and no CORS setup is needed - the same approach as the admin portal. The tokens are kept
 * in sessionStorage by the library; a server-side session (BFF) is a later hardening step.
 */
export function getUserManager(): UserManager {
  if (!manager) {
    const origin = window.location.origin;
    manager = new UserManager({
      authority: ISSUER,
      client_id: COLLECTOR_CLIENT_ID,
      redirect_uri: `${origin}/callback`,
      post_logout_redirect_uri: `${origin}/`,
      response_type: "code",
      scope: OAUTH_SCOPE,
      loadUserInfo: false,
      // The server gives a public client no refresh token, so renewal repeats the code flow with prompt=none in a
      // hidden frame (back to /callback), riding on the authorization server's login session.
      automaticSilentRenew: true,
      maxSilentRenewTimeoutRetries: 2, // a session that ended never answers the frame; stop asking
      userStore: new WebStorageStateStore({ store: window.sessionStorage }),
      // A started sign-in (its PKCE verifier) ends with the tab too; by default the library keeps it in localStorage.
      // Its own prefix, because the library cleans up everything it finds under the prefix of this store.
      stateStore: new WebStorageStateStore({ store: window.sessionStorage, prefix: "oidc.state." }),
      // `metadata` (not `metadataSeed`) so the library never fetches the discovery document cross-origin.
      metadata: {
        issuer: ISSUER,
        authorization_endpoint: `${origin}/oauth2/authorize`,
        token_endpoint: `${origin}/oauth2/token`,
        jwks_uri: `${origin}/oauth2/jwks`,
      },
    });
  }
  return manager;
}

/** The signed-in user. A token that ran out (the computer slept, say) is renewed first if the session still allows. */
export async function getCurrentUser(): Promise<User | null> {
  const manager = getUserManager();
  const user = await manager.getUser();
  if (!user || !user.expired) {
    return user;
  }
  try {
    return await manager.signinSilent();
  } catch {
    await manager.removeUser();
    return null;
  }
}

/** Starts the login by redirecting to the shared authorization server. */
export function login(): Promise<void> {
  return getUserManager().signinRedirect();
}

/** Ends the local session and the authorization server's browser session (GET /logout, as the admin portal does). */
export async function logout(): Promise<void> {
  await getUserManager().removeUser();
  try {
    await fetch("/logout", { credentials: "include" });
  } catch {
    // best effort: the local tokens are already gone
  }
}
