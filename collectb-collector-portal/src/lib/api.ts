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
  /** The collector's own view only: the confirmed birth date, as yyyy-mm-dd. */
  birthDate?: string | null;
  ageConfirmedAt?: string | null;
  country?: string | null;
  region?: string | null;
  /** The public name in the community; null until chosen. */
  nickname?: string | null;
  nicknameChangeableFrom?: string | null;
}

export function getMyCollectorProfile(accessToken: string): Promise<CollectorProfile> {
  return apiGet<CollectorProfile>("/api/v1/collectors/me", accessToken);
}

export interface CollectorDetails {
  /** Left out once the birth date is confirmed: it cannot change. */
  birthDate?: string;
  country: string;
  region?: string;
}

/** Saves the collector's own birth date, country and state. A 400 or 409 body is a sentence for the collector. */
export async function saveMyDetails(accessToken: string, details: CollectorDetails): Promise<CollectorProfile> {
  const response = await fetch("/api/v1/collectors/me/profile", {
    method: "PUT",
    headers: { Authorization: `Bearer ${accessToken}`, "Content-Type": "application/json", Accept: "application/json" },
    body: JSON.stringify(details),
  });
  if (!response.ok) {
    const reason = response.status === 400 || response.status === 409 ? await response.text() : "";
    throw new ApiError(response.status, reason || "Could not save your details. Please try again.");
  }
  return (await response.json()) as CollectorProfile;
}

/** Chooses or changes the public nickname. A 400 or 409 body is a sentence for the collector. */
export async function saveMyNickname(accessToken: string, nickname: string): Promise<CollectorProfile> {
  const response = await fetch("/api/v1/collectors/me/nickname", {
    method: "PUT",
    headers: { Authorization: `Bearer ${accessToken}`, "Content-Type": "application/json", Accept: "application/json" },
    body: JSON.stringify({ nickname }),
  });
  if (!response.ok) {
    const reason = response.status === 400 || response.status === 409 ? await response.text() : "";
    throw new ApiError(response.status, reason || "Could not save your nickname. Please try again.");
  }
  return (await response.json()) as CollectorProfile;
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
    // The body of a 400 or 429 is the API's plain-text reason (the email is taken, too many tries); others are not for users.
    const reason = response.status === 400 || response.status === 429 ? await response.text() : "";
    throw new ApiError(response.status, reason || "Could not create the account. Please try again.");
  }
}

/** Mirrors com.example.collectb.vault.web.VaultItemResponse (the fields this portal shows). */
export interface VaultItem {
  adcId: string;
  templateId: string;
  brandId: string;
  brandName: string | null;
  templateName: string | null;
  collectionId: string | null;
  collectionName: string | null;
  rarity: string | null;
  /** The rarity's place in its brand's list; higher is rarer. */
  rarityLevel: number | null;
  editionSize: number | null;
  serial: number;
  issuanceStatus: string;
  assetStatus: string;
  ownershipStatus: string;
  acquisitionType: string;
  acquiredAt: string;
  /** Offered to another collector, who has not answered yet. */
  reserved: boolean;
  /** Yours already; the transfer that brought it is not confirmed yet, so it cannot be sent on. */
  transferConfirming: boolean;
}

interface VaultPage {
  items: VaultItem[];
  totalPages: number;
}

/** Everything the collector holds. All pages are read so the rarity filter covers the whole collection. */
export async function getMyVault(accessToken: string): Promise<VaultItem[]> {
  const read = (page: number) => apiGet<VaultPage>(`/api/v1/collectors/me/adcs?page=${page}&size=100`, accessToken);
  const first = await read(0);
  const rest = await Promise.all(Array.from({ length: Math.max(first.totalPages - 1, 0) }, (_, i) => read(i + 1)));
  return [first, ...rest].flatMap((page) => page.items);
}

/** The public catalog's artwork route: redirects to the file, and 404s once the template is no longer published. */
export function artworkUrl(templateId: string): string {
  return `/api/v1/catalog/templates/${templateId}/media`;
}

/** What the public catalog says about an item's product; parts that are no longer public are missing. */
export interface ProductFacts {
  collectionName?: string;
  traits?: Record<string, string>;
}

async function publicGet<T>(path: string): Promise<T | undefined> {
  try {
    const response = await fetch(path, { headers: { Accept: "application/json" } });
    return response.ok ? ((await response.json()) as T) : undefined;
  } catch {
    return undefined;
  }
}

export async function getProductFacts(templateId: string): Promise<ProductFacts> {
  const template = await publicGet<{ collectionId: string; traits: Record<string, string> }>(
    `/api/v1/catalog/templates/${templateId}`,
  );
  const collection =
    template && (await publicGet<{ name: string }>(`/api/v1/catalog/collections/${template.collectionId}`));
  return { collectionName: collection?.name, traits: template?.traits };
}
