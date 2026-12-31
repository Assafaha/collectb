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
