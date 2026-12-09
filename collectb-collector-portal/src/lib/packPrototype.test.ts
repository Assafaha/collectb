import { describe, expect, it, vi } from "vitest";
import { summarizeFrames } from "./frameMeter";
import {
  drawPack,
  FAKE_POOL,
  loadPool,
  PACK_SIZE,
  pickHero,
  TIER_RANK,
  tierOf,
  toCard,
  type PrototypeCard,
} from "./packPrototype";

function sequence(...values: number[]) {
  let i = 0;
  return () => values[i++ % values.length];
}

describe("tierOf", () => {
  it("maps the catalog rarities to the four tiers and treats anything else as common", () => {
    expect(tierOf("Common")).toBe("common");
    expect(tierOf("Uncommon")).toBe("common");
    expect(tierOf("Rare")).toBe("rare");
    expect(tierOf("Holo Rare")).toBe("epic");
    expect(tierOf(" ultra rare ")).toBe("legendary");
    expect(tierOf("Secret Rare")).toBe("legendary");
    expect(tierOf(null)).toBe("common");
    expect(tierOf("Mythic?")).toBe("common");
  });
});

describe("drawPack", () => {
  it("draws distinct cards, best last", () => {
    const pack = drawPack(FAKE_POOL, Math.random);

    expect(pack).toHaveLength(PACK_SIZE);
    expect(new Set(pack.map((card) => card.id)).size).toBe(PACK_SIZE);
    const ranks = pack.map((card) => TIER_RANK[card.tier]);
    expect(ranks).toEqual([...ranks].sort((a, b) => a - b));
  });

  it("returns what there is when the pool is smaller than a pack", () => {
    expect(drawPack(FAKE_POOL.slice(0, 3))).toHaveLength(3);
    expect(drawPack([])).toEqual([]);
  });

  it("favours common cards but can draw a legendary", () => {
    const pool: PrototypeCard[] = [
      { id: "c", name: "C", rarity: "Common", tier: "common" },
      { id: "l", name: "L", rarity: "Secret Rare", tier: "legendary" },
    ];

    expect(drawPack(pool, () => 0, 1)[0].id).toBe("c"); // lowest ticket lands in the heavier common slot
    expect(drawPack(pool, () => 0.99, 1)[0].id).toBe("l"); // highest ticket reaches the legendary
  });

  it("always finishes when the random source returns its upper bound", () => {
    expect(drawPack(FAKE_POOL, () => 0.9999999, PACK_SIZE)).toHaveLength(PACK_SIZE);
    expect(drawPack(FAKE_POOL, sequence(0, 0.5, 0.99))).toHaveLength(PACK_SIZE);
  });
});

describe("loadPool", () => {
  const json = (body: unknown) => Promise.resolve({ ok: true, json: () => Promise.resolve(body) } as Response);

  it("builds cards with artwork from the last collection of the first brand", async () => {
    const fetcher = vi.fn((path: string) => {
      if (path.endsWith("/brands")) return json({ items: [{ brandId: "b1" }] });
      if (path.endsWith("/collections")) return json({ items: [{ collectionId: "old" }, { collectionId: "new", name: "Kanto Demo Set" }] });
      return json({
        items: Array.from({ length: 6 }, (_, i) => ({
          templateId: `t${i}`,
          displayName: `Card ${i}`,
          rarity: i === 0 ? "Holo Rare" : null,
          editionSize: 100,
          mediaUrl: `/api/v1/catalog/templates/t${i}/media`,
        })),
      });
    });

    const pool = await loadPool(fetcher as unknown as typeof fetch);

    expect(pool.source).toBe("catalog");
    expect(pool.collectionName).toBe("Kanto Demo Set");
    expect(fetcher).toHaveBeenCalledWith("/api/v1/catalog/collections/new/templates?size=100", expect.anything());
    expect(pool.cards[0]).toMatchObject({ id: "t0", tier: "epic", imageUrl: "/api/v1/catalog/templates/t0/media" });
    expect(pool.cards[1]).toMatchObject({ rarity: "Common", tier: "common" });
  });

  it("falls back to fake cards when the catalog is unreachable, empty or too small", async () => {
    const down = vi.fn(() => Promise.reject(new Error("offline")));
    const noBrands = vi.fn(() => json({ items: [] }));
    const tooFew = vi.fn((path: string) =>
      json(
        path.endsWith("/brands")
          ? { items: [{ brandId: "b" }] }
          : path.endsWith("/collections")
            ? { items: [{ collectionId: "c" }] }
            : { items: [{ templateId: "t", displayName: "T", rarity: null, editionSize: 1, mediaUrl: null }] },
      ),
    );

    for (const fetcher of [down, noBrands, tooFew]) {
      expect((await loadPool(fetcher as unknown as typeof fetch)).source).toBe("fake");
    }
  });
});

describe("pickHero", () => {
  const card = (id: string, rarity: string, imageUrl?: string): PrototypeCard => ({ id, name: id, rarity, tier: tierOf(rarity), imageUrl });

  it("prefers a better card that has artwork", () => {
    const pool = [card("a", "Common", "/a"), card("b", "Holo Rare", "/b"), card("c", "Ultra Rare")];
    expect(pickHero(pool, () => 0)?.id).toBe("b");
  });

  it("falls back to any card with artwork, then to none", () => {
    expect(pickHero([card("a", "Common", "/a"), card("b", "Rare")], () => 0.9)?.id).toBe("a");
    expect(pickHero([card("a", "Common")])).toBeUndefined();
    expect(pickHero([])).toBeUndefined();
  });
});

describe("toCard", () => {
  it("keeps a template without artwork as a card without an image", () => {
    expect(toCard({ templateId: "x", displayName: "X", rarity: "Rare", editionSize: 5, mediaUrl: null }).imageUrl).toBeUndefined();
  });
});

describe("summarizeFrames", () => {
  it("is empty without frames", () => {
    expect(summarizeFrames([])).toBeNull();
  });

  it("reports fps, the 95th percentile, the worst frame and the choppy ones", () => {
    const smooth = Array(19).fill(16.7);
    const summary = summarizeFrames([...smooth, 80]);

    expect(summary).toMatchObject({ frames: 20, worstMs: 80, slowFrames: 1 });
    expect(summary!.avgFps).toBe(50); // 20 frames in 397.3 ms
    expect(summary!.p95Ms).toBe(16.7);
  });
});
