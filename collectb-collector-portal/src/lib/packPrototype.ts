/**
 * R-12 prototype: fake pack contents for the opening animation. Throwaway, like the page that uses it: nothing here
 * is the real pack, draw or purchase flow (those are PK-22 and PK-31), and nothing is sent to the API.
 */

export type Tier = "common" | "rare" | "epic" | "legendary";

export interface PrototypeCard {
  id: string;
  name: string;
  /** As written in the catalog, e.g. "Holo Rare". */
  rarity: string;
  tier: Tier;
  imageUrl?: string;
  editionSize?: number;
}

export const TIER_RANK: Record<Tier, number> = { common: 0, rare: 1, epic: 2, legendary: 3 };

/** Maps the catalog's free-text rarity to the four rims and glows the card component knows. */
export function tierOf(rarity: string | null | undefined): Tier {
  switch (rarity?.trim().toLowerCase()) {
    case "secret rare":
    case "ultra rare":
    case "legendary":
      return "legendary";
    case "holo rare":
    case "epic":
      return "epic";
    case "rare":
      return "rare";
    default:
      return "common";
  }
}

/** Relative chance of a card at each tier being drawn into a slot (invented for the prototype). */
const WEIGHT: Record<Tier, number> = { common: 60, rare: 25, epic: 11, legendary: 4 };

export const PACK_SIZE = 5;

/**
 * Picks `size` distinct cards, weighted by tier, then orders them so the best card is revealed last. `rng` returns
 * a number in [0, 1) and is injectable so the draw can be tested.
 */
export function drawPack(pool: readonly PrototypeCard[], rng: () => number = Math.random, size = PACK_SIZE): PrototypeCard[] {
  const remaining = [...pool];
  const drawn: PrototypeCard[] = [];
  while (drawn.length < size && remaining.length > 0) {
    const total = remaining.reduce((sum, card) => sum + WEIGHT[card.tier], 0);
    let ticket = rng() * total;
    let index = remaining.findIndex((card) => (ticket -= WEIGHT[card.tier]) < 0);
    if (index < 0) index = remaining.length - 1;
    drawn.push(remaining.splice(index, 1)[0]);
  }
  // stable sort: cards of one tier keep their drawn order
  return drawn.sort((a, b) => TIER_RANK[a.tier] - TIER_RANK[b.tier]);
}

const FAKE_NAMES: ReadonlyArray<[name: string, rarity: string]> = [
  ["Ember Fox", "Common"],
  ["Tide Pup", "Common"],
  ["Moss Hare", "Common"],
  ["Dust Wren", "Common"],
  ["Spark Mouse", "Uncommon"],
  ["Gale Heron", "Uncommon"],
  ["Stone Boar", "Rare"],
  ["Frost Moth", "Rare"],
  ["Glass Stag", "Holo Rare"],
  ["Sunwing Drake", "Ultra Rare"],
  ["Void Whale", "Secret Rare"],
];

/** Used when the catalog cannot be reached: invented cards without artwork. */
export const FAKE_POOL: readonly PrototypeCard[] = FAKE_NAMES.map(([name, rarity], index) => ({
  id: `fake-${index}`,
  name,
  rarity,
  tier: tierOf(rarity),
}));

interface Page<T> {
  items: T[];
}
interface PublicBrand {
  brandId: string;
}
interface PublicCollection {
  collectionId: string;
  name?: string;
}
interface PublicTemplate {
  templateId: string;
  displayName: string;
  rarity: string | null;
  editionSize: number;
  mediaUrl: string | null;
}

export function toCard(template: PublicTemplate): PrototypeCard {
  return {
    id: template.templateId,
    name: template.displayName,
    rarity: template.rarity ?? "Common",
    tier: tierOf(template.rarity),
    imageUrl: template.mediaUrl ?? undefined,
    editionSize: template.editionSize,
  };
}

async function getJson<T>(fetcher: typeof fetch, path: string): Promise<T> {
  const response = await fetcher(path, { headers: { Accept: "application/json" } });
  if (!response.ok) throw new Error(`GET ${path} failed with ${response.status}`);
  return (await response.json()) as T;
}

export interface Pool {
  cards: readonly PrototypeCard[];
  /** The collection the cards come from; names the pack. */
  collectionName?: string;
  /** "catalog" when drawn from the published catalog (with artwork), "fake" when it could not be reached. */
  source: "catalog" | "fake";
}

/**
 * The pool is the templates of the last published collection of the first brand in the public catalog (R-13, no
 * sign-in needed): in the development seed that is the Kanto demo set with artwork. Falls back to {@link FAKE_POOL}.
 */
export async function loadPool(fetcher: typeof fetch = fetch): Promise<Pool> {
  try {
    const brands = await getJson<Page<PublicBrand>>(fetcher, "/api/v1/catalog/brands");
    const brand = brands.items[0];
    if (!brand) throw new Error("no brands");
    const collections = await getJson<Page<PublicCollection>>(fetcher, `/api/v1/catalog/brands/${brand.brandId}/collections`);
    const collection = collections.items[collections.items.length - 1];
    if (!collection) throw new Error("no collections");
    const templates = await getJson<Page<PublicTemplate>>(
      fetcher,
      `/api/v1/catalog/collections/${collection.collectionId}/templates?size=100`,
    );
    const cards = templates.items.map(toCard);
    if (cards.length < PACK_SIZE) throw new Error("too few templates");
    return { cards, source: "catalog", collectionName: collection.name };
  } catch {
    return { cards: FAKE_POOL, source: "fake" };
  }
}

/**
 * The card whose artwork is printed on the pack: one of the better cards that has an image, so the cover looks like
 * a real booster with a chase card on it. Falls back to any card with an image, then to none.
 */
export function pickHero(pool: readonly PrototypeCard[], rng: () => number = Math.random): PrototypeCard | undefined {
  const withArt = pool.filter((card) => card.imageUrl);
  const best = withArt.filter((card) => TIER_RANK[card.tier] >= TIER_RANK.epic);
  const from = best.length > 0 ? best : withArt;
  return from.length > 0 ? from[Math.min(from.length - 1, Math.floor(rng() * from.length))] : undefined;
}
