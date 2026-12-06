/**
 * Which portal a signed-in user belongs in (D-12): collectors use this app, brand and platform
 * staff use the Angular brand/admin portal. Users with both kinds of role choose, and the choice
 * is remembered for next time.
 */
export type Portal = "collector" | "brand";

export type PortalDecision =
  | { kind: "collector" }
  | { kind: "brand" }
  | { kind: "choose"; remembered: Portal | null };

/** Roles that belong to the brand/admin portal (see the seeded roles in 005-seed-identity.xml). */
const BRAND_PORTAL_ROLES = new Set(["BRAND_VIEWER", "BRAND_EDITOR", "BRAND_ADMIN", "PLATFORM_ADMIN"]);

export const LAST_PORTAL_KEY = "collectb.lastPortal";

export function isPortal(value: unknown): value is Portal {
  return value === "collector" || value === "brand";
}

/**
 * Decides where to send the user after login. A user with no brand role lands in the collector
 * portal (every self-registered user is a collector by default); a user with only brand roles is
 * sent to the brand portal; a user with both is asked, unless they chose before.
 */
export function decidePortal(roles: readonly string[], lastPortal: string | null): PortalDecision {
  const hasBrandRole = roles.some((role) => BRAND_PORTAL_ROLES.has(role));
  const hasCollectorRole = roles.includes("COLLECTOR");

  if (hasBrandRole && hasCollectorRole) {
    const remembered = isPortal(lastPortal) ? lastPortal : null;
    return remembered ? { kind: remembered } : { kind: "choose", remembered: null };
  }
  if (hasBrandRole) {
    return { kind: "brand" };
  }
  return { kind: "collector" };
}
