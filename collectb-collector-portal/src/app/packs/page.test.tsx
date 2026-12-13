import { render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import Packs from "./page";

const pack = {
  packId: "p1",
  name: "Origins booster",
  brandName: "Acme",
  collectionName: "Origins",
  priceMinor: 499,
  currency: "USD",
  cardCount: 3,
  saleEndsAt: null,
  slots: [{ cards: 3, odds: [{ rarity: "Rare", weightBp: 7000 }, { rarity: "Ultra Rare", weightBp: 3000 }] }],
};

function answer(body: unknown, status = 200) {
  vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(JSON.stringify(body), { status })));
}

describe("Packs", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("shows price, size and odds, with no way to buy", async () => {
    answer({ items: [pack] });
    render(<Packs />);

    expect(await screen.findByRole("heading", { name: "Origins booster" })).toBeInTheDocument();
    expect(screen.getByText("$4.99")).toBeInTheDocument();
    expect(screen.getByText("3 × Rare 70%, Ultra Rare 30%")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /buy/i })).not.toBeInTheDocument();
  });

  it("says when nothing is on sale", async () => {
    answer({ items: [] });
    render(<Packs />);

    expect(await screen.findByText("No packs on sale right now")).toBeInTheDocument();
  });

  it("offers a retry when the list cannot be read", async () => {
    answer({}, 500);
    render(<Packs />);

    expect(await screen.findByRole("alert")).toHaveTextContent("Could not load the packs.");
  });
});
