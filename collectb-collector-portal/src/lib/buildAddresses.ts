/**
 * A build is for a deployment, and its addresses are fixed in it. Without them it would quietly send visitors to their own
 * computer, so the build stops instead (SEC-13). The API's address is only used on the server and may be an internal one.
 */
export function checkBuildAddresses(env: Record<string, string | undefined>): void {
  const wrong = ["NEXT_PUBLIC_ISSUER", "NEXT_PUBLIC_BRAND_PORTAL_URL"]
    .filter((name) => !isPublicHttps(env[name]))
    .map((name) => `${name} must be an https address with a public host name`);
  if (!env.PLATFORM_API_URL) {
    wrong.push("PLATFORM_API_URL must be set");
  }
  if (wrong.length > 0) {
    throw new Error(`${wrong.join("; ")}. To only check that the portal builds, run "npm run build:check".`);
  }
}

const LOCAL = /\.(localhost|local|localdomain|internal|svc|lan|home|corp|arpa|test|invalid)\.?$/;

function isPublicHttps(address: string | undefined): boolean {
  if (!address || !URL.canParse(address)) {
    return false;
  }
  const { protocol, hostname } = new URL(address);
  // a name with a dot whose last part starts with a letter, and none for local use: as the API's PublicAddressGuard, except
  // that the made-up addresses of .env.check pass
  return protocol === "https:" && /\.[a-z][a-z0-9-]*\.?$/.test(hostname) && !LOCAL.test(hostname);
}
