import type { VaultItem } from "./api";

export type Tier = "common" | "rare" | "epic" | "legendary";

/** Rarity is free text in the catalog; these names get a frame and foil of their own, the rest look common. */
const TIERS: Record<string, Tier> = {
  rare: "rare",
  "holo rare": "epic",
  epic: "epic",
  "ultra rare": "legendary",
  "secret rare": "legendary",
  legendary: "legendary",
};

const TIER_ORDER: Tier[] = ["legendary", "epic", "rare", "common"];

export function rarityTier(rarity: string | null | undefined): Tier {
  return TIERS[rarity?.trim().toLowerCase() ?? ""] ?? "common";
}

/** The rarity names actually held, rarest first. */
export function rarities(items: VaultItem[]): string[] {
  const names = new Set(items.map((item) => item.rarity?.trim()).filter((name): name is string => !!name));
  return [...names].sort(
    (a, b) => TIER_ORDER.indexOf(rarityTier(a)) - TIER_ORDER.indexOf(rarityTier(b)) || a.localeCompare(b),
  );
}

export interface BrandGroup {
  brandId: string;
  name: string;
  items: VaultItem[];
}

/** One group per brand, keeping the order of the items, so the brand of the newest item comes first. */
export function byBrand(items: VaultItem[]): BrandGroup[] {
  const groups = new Map<string, BrandGroup>();
  for (const item of items) {
    const group = groups.get(item.brandId);
    if (group) group.items.push(item);
    else groups.set(item.brandId, { brandId: item.brandId, name: item.brandName ?? "Unknown brand", items: [item] });
  }
  return [...groups.values()];
}

export interface ItemState {
  /** Short label for the card; absent for a normal issued item. */
  badge?: string;
  /** The sentence on the detail view. */
  text: string;
  tone: "good" | "wait" | "stopped";
}

/** Only an ISSUED, active, settled item reads as issued to you; anything else, unknown values included, does not. */
export function itemState(item: VaultItem): ItemState {
  const { issuanceStatus, assetStatus, ownershipStatus } = item;
  if (issuanceStatus === "CANCELLED") return { badge: "Cancelled", text: "Issuance was cancelled", tone: "stopped" };
  if (issuanceStatus === "ISSUANCE_FAILED") {
    return { badge: "Not issued", text: "Issuance has not gone through", tone: "stopped" };
  }
  if (issuanceStatus !== "ISSUED") return { badge: "Confirming", text: "Confirming issuance", tone: "wait" };
  if (assetStatus === "FROZEN") return { badge: "Frozen", text: "Frozen", tone: "stopped" };
  if (assetStatus === "REVOKED") return { badge: "Revoked", text: "Revoked", tone: "stopped" };
  if (assetStatus !== "ACTIVE") return { badge: "Retired", text: "No longer active", tone: "stopped" };
  if (ownershipStatus !== "ACTIVE") return { badge: "Transfer pending", text: "Transfer pending", tone: "wait" };
  if (item.reserved) {
    return { badge: "Offered", text: "Promised to another collector. It is yours until they accept it, or pay for it.", tone: "wait" };
  }
  if (item.transferConfirming) {
    return { badge: "Confirming", text: "Yours. You can send it on once the transfer is confirmed.", tone: "wait" };
  }
  return { text: item.acquisitionType === "TRANSFER" ? "Yours" : "Issued to you", tone: "good" };
}

export type VaultSort = "newest" | "oldest" | "rarity" | "name" | "serial";

/** Empty text means the filter is off. */
export interface VaultFilters {
  q: string;
  brand: string;
  collection: string;
  rarity: string;
  status: string;
  acquired: string;
  duplicates: boolean;
}

export const NO_FILTERS: VaultFilters = {
  q: "",
  brand: "",
  collection: "",
  rarity: "",
  status: "",
  acquired: "",
  duplicates: false,
};

/** The card's badge, or "Ready" for one without any. */
export function statusName(item: VaultItem): string {
  return itemState(item).badge ?? "Ready";
}

export const ACQUIRED: Record<string, string> = {
  ISSUANCE: "Issued to me",
  TRANSFER: "From a collector",
  RECOVERY: "Recovered",
};

/** A cancelled or failed issuance is not a copy the collector has. */
function held(item: VaultItem): boolean {
  return item.issuanceStatus !== "CANCELLED" && item.issuanceStatus !== "ISSUANCE_FAILED";
}

/** The cards of which more than one copy is held. */
function duplicatedTemplates(items: VaultItem[]): Set<string> {
  const seen = new Set<string>();
  const twice = new Set<string>();
  for (const item of items) {
    if (!held(item)) continue;
    if (seen.has(item.templateId)) twice.add(item.templateId);
    seen.add(item.templateId);
  }
  return twice;
}

/** A search finds part of a name, or a serial number written as "25" or "#25". */
function matches(item: VaultItem, q: string): boolean {
  const text = q.trim().toLowerCase();
  if (!text) return true;
  if (text.replace(/^#/, "") === String(item.serial)) return true;
  return [item.templateName, item.collectionName, item.brandName].some((name) => name?.toLowerCase().includes(text));
}

export function filterVault(items: VaultItem[], filters: VaultFilters): VaultItem[] {
  const twice = filters.duplicates ? duplicatedTemplates(items) : undefined;
  return items.filter(
    (item) =>
      matches(item, filters.q) &&
      (!filters.brand || item.brandId === filters.brand) &&
      (!filters.collection || item.collectionId === filters.collection) &&
      (!filters.rarity || item.rarity?.trim() === filters.rarity) &&
      (!filters.status || statusName(item) === filters.status) &&
      (!filters.acquired || item.acquisitionType === filters.acquired) &&
      (!twice || (held(item) && twice.has(item.templateId))),
  );
}

/** Takes the items as the server lists them, newest first. */
export function sortVault(items: VaultItem[], sort: VaultSort): VaultItem[] {
  if (sort === "newest") return items;
  if (sort === "oldest") return [...items].reverse();
  const byName = (a: VaultItem, b: VaultItem) =>
    (a.templateName ?? "").localeCompare(b.templateName ?? "") || a.serial - b.serial;
  const compare = {
    name: byName,
    serial: (a: VaultItem, b: VaultItem) => a.serial - b.serial || byName(a, b),
    // levels belong to a brand's list, so this is for cards of one brand
    rarity: (a: VaultItem, b: VaultItem) => (b.rarityLevel ?? 0) - (a.rarityLevel ?? 0) || byName(a, b),
  }[sort];
  return [...items].sort(compare);
}

export interface VaultView {
  filters: VaultFilters;
  sort: VaultSort;
}

const SORT_NAMES: VaultSort[] = ["newest", "oldest", "rarity", "name", "serial"];
const viewKey = (userId: string) => `collectb.vault-view:${userId}`;

/** The view this tab last had for the account; anything missing or unreadable is the default. */
export function readVaultView(userId: string | undefined): VaultView {
  const view: VaultView = { filters: { ...NO_FILTERS }, sort: "newest" };
  if (!userId) return view;
  try {
    const saved = JSON.parse(sessionStorage.getItem(viewKey(userId)) ?? "null") as Partial<VaultView> | null;
    for (const key of Object.keys(NO_FILTERS) as (keyof VaultFilters)[]) {
      const value = saved?.filters?.[key];
      if (typeof value === typeof NO_FILTERS[key]) Object.assign(view.filters, { [key]: value });
    }
    if (saved?.sort && SORT_NAMES.includes(saved.sort)) view.sort = saved.sort;
  } catch {
    // no storage, or not ours: start afresh
  }
  return view;
}

export function writeVaultView(userId: string, view: VaultView): void {
  try {
    sessionStorage.setItem(viewKey(userId), JSON.stringify(view));
  } catch {
    // storage is full or blocked: the view just lasts as long as the page
  }
}
