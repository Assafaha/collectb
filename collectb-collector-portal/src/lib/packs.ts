/** Mirrors com.example.collectb.publiccatalog.web.PublicPackController. Public: no sign-in. */
export interface PublicPack {
  packId: string;
  name: string;
  brandId: string;
  brandName: string;
  collectionId: string;
  collectionName: string;
  priceMinor: number;
  currency: string;
  cardCount: number;
  saleEndsAt: string | null;
  slots: { cards: number; odds: { rarity: string; weightBp: number }[] }[];
}

export async function getPacks(): Promise<PublicPack[]> {
  const response = await fetch("/api/v1/catalog/packs", { headers: { Accept: "application/json" } });
  if (!response.ok) {
    throw new Error(`Packs failed with ${response.status}`);
  }
  return ((await response.json()) as { items: PublicPack[] }).items;
}

/** The API sends minor units; how many make one depends on the currency. */
export function formatPrice(priceMinor: number, currency: string): string {
  const format = new Intl.NumberFormat("en-US", { style: "currency", currency });
  const digits = format.resolvedOptions().maximumFractionDigits ?? 2;
  return format.format(priceMinor / 10 ** digits);
}

/** Basis points to percent: 7000 is "70%", 50 is "0.5%". */
export function formatOdds(weightBp: number): string {
  return `${weightBp / 100}%`;
}

/** The place in the packs list that an address asks for, one pack to a page; anything else is the first. */
export function pageNumber(value: string | null): number {
  const page = Number(value);
  return Number.isInteger(page) && page > 1 ? page : 1;
}

export function packsHref(page: number): string {
  return page > 1 ? `/packs?page=${page}` : "/packs";
}

/** "1 card", "3 cards". */
export function cardsLabel(count: number): string {
  return `${count} ${count === 1 ? "card" : "cards"}`;
}

/**
 * Keeps what the buyer was shown for the checkout: a pack can leave the list the moment it is held (the last one), and
 * a published definition does not change.
 */
export function keepPack(pack: PublicPack): void {
  try {
    sessionStorage.setItem(`collectb.pack:${pack.packId}`, JSON.stringify(pack));
  } catch {
    // optional: a full or blocked storage must not stop the purchase
  }
}

/** The kept pack, or else the one on the list; neither is certain. */
export async function findPack(packId: string): Promise<PublicPack | undefined> {
  const kept = sessionStorage.getItem(`collectb.pack:${packId}`);
  if (kept) return JSON.parse(kept) as PublicPack;
  return (await getPacks()).find((pack) => pack.packId === packId);
}
