/** Mirrors com.example.collectb.publiccatalog.web.PublicPackController. Public: no sign-in. */
export interface PublicPack {
  packId: string;
  name: string;
  brandName: string;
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

/** The page of the packs list that an address asks for; anything else is the first. */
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
