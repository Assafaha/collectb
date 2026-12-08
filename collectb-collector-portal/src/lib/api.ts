/** Mirrors com.example.collectb.brandportal.web's /api/v1/me response (the fields this portal uses). */
export interface Me {
  userId: string;
  email: string;
  displayName: string;
  actorType: string;
  roles: string[];
  permissions: string[];
}

export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message);
  }
}

/** Calls the Platform API on this app's own origin (proxied by next.config.ts) with the user's access token. */
export async function apiGet<T>(path: string, accessToken: string): Promise<T> {
  const response = await fetch(path, {
    headers: { Authorization: `Bearer ${accessToken}`, Accept: "application/json" },
  });
  if (!response.ok) {
    throw new ApiError(response.status, `GET ${path} failed with ${response.status}`);
  }
  return (await response.json()) as T;
}

export function getMe(accessToken: string): Promise<Me> {
  return apiGet<Me>("/api/v1/me", accessToken);
}

/** Mirrors com.example.collectb.collector.web.CollectorProfileResponse (the fields this portal shows). */
export interface CollectorProfile {
  collectorId: string;
  displayName: string;
  accountStatus: string;
  kycStatus: string;
  eligibilityStatus: string;
  onboardingStatus: string;
  createdAt: string;
}

export function getMyCollectorProfile(accessToken: string): Promise<CollectorProfile> {
  return apiGet<CollectorProfile>("/api/v1/collectors/me", accessToken);
}

export interface Registration {
  email: string;
  displayName: string;
  password: string;
}

/**
 * Creates a collector account (public endpoint). The response also carries an access token, which is
 * deliberately ignored: this portal only signs in through Authorization Code + PKCE.
 */
export async function registerCollector(registration: Registration): Promise<void> {
  const response = await fetch("/api/v1/auth/register", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(registration),
  });
  if (!response.ok) {
    // A 400 body is the API's plain-text reason (e.g. the email is taken); anything else is not for users.
    const reason = response.status === 400 ? await response.text() : "";
    throw new ApiError(response.status, reason || "Could not create the account. Please try again.");
  }
}
