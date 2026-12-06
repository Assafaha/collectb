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
