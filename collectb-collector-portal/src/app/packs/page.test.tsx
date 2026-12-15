import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import Packs from "./page";
import { ApiError } from "@/lib/api";

const { push, user, checkout } = vi.hoisted(() => ({ push: vi.fn(), user: vi.fn(), checkout: vi.fn() }));

vi.mock("next/navigation", () => ({ useRouter: () => ({ push }) }));
vi.mock("@/lib/auth", () => ({ getCurrentUser: user }));
vi.mock("@/lib/shop", () => ({ checkout }));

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
  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
    vi.resetAllMocks();
    sessionStorage.clear();
  });

  it("holds the pack and goes to its checkout", async () => {
    answer({ items: [pack] });
    user.mockResolvedValue({ access_token: "t" });
    checkout.mockRejectedValueOnce(new Error("offline")).mockResolvedValue({ orderId: "o1" });
    render(<Packs />);

    const buy = await screen.findByRole("button", { name: "Buy Origins booster" });
    fireEvent.click(buy);
    await screen.findByRole("alert");
    fireEvent.click(buy);

    await waitFor(() => expect(push).toHaveBeenCalledWith("/checkout?order=o1"));
    // the retry asks for the same order
    expect(checkout.mock.calls[1]).toEqual(checkout.mock.calls[0]);
  });

  it("returns to a waiting hold, and holds anew once it has ended", async () => {
    answer({ items: [pack] });
    user.mockResolvedValue({ access_token: "t" });
    checkout.mockResolvedValue({ orderId: "o1", status: "HELD" });
    render(<Packs />);
    const buy = await screen.findByRole("button", { name: "Buy Origins booster" });
    fireEvent.click(buy);
    await waitFor(() => expect(push).toHaveBeenCalledTimes(1));
    const first = checkout.mock.calls[0][2];

    cleanup();
    answer({ items: [pack] });
    render(<Packs />);
    fireEvent.click(await screen.findByRole("button", { name: "Buy Origins booster" }));
    await waitFor(() => expect(push).toHaveBeenCalledTimes(2));
    expect(checkout.mock.calls[1][2]).toBe(first);

    cleanup();
    answer({ items: [pack] });
    checkout.mockResolvedValueOnce({ orderId: "o1", status: "EXPIRED" }).mockResolvedValue({ orderId: "o2", status: "HELD" });
    render(<Packs />);
    fireEvent.click(await screen.findByRole("button", { name: "Buy Origins booster" }));
    await waitFor(() => expect(push).toHaveBeenLastCalledWith("/checkout?order=o2"));
    expect(checkout.mock.lastCall?.[2]).not.toBe(first);
  });

  it("says why a buyer is refused and points to the profile when it can be fixed", async () => {
    answer({ items: [pack] });
    user.mockResolvedValue({ access_token: "t" });
    checkout.mockRejectedValue(new ApiError(403, "Confirm your birth date in your profile to buy packs"));
    render(<Packs />);

    fireEvent.click(await screen.findByRole("button", { name: "Buy Origins booster" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("Confirm your birth date in your profile");
    expect(screen.getByRole("link", { name: "Open your profile" })).toHaveAttribute("href", "/profile");
    expect(push).not.toHaveBeenCalled();
  });

  it("sends a visitor to sign in", async () => {
    answer({ items: [pack] });
    user.mockResolvedValue(null);
    render(<Packs />);

    fireEvent.click(await screen.findByRole("button", { name: "Buy Origins booster" }));

    await waitFor(() => expect(push).toHaveBeenCalledWith("/sign-in"));
    expect(checkout).not.toHaveBeenCalled();
  });

  it("shows price, size, odds and a way to buy", async () => {
    answer({ items: [pack] });
    render(<Packs />);

    expect(await screen.findByRole("heading", { name: "Origins booster" })).toBeInTheDocument();
    expect(screen.getByText("$4.99")).toBeInTheDocument();
    expect(screen.getByText("3 × Rare 70%, Ultra Rare 30%")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Buy Origins booster" })).toBeInTheDocument();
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
