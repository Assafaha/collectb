import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import Packs from "./page";
import { ApiError } from "@/lib/api";

const { push, user, checkout, query } = vi.hoisted(() => ({
  push: vi.fn(),
  user: vi.fn(),
  checkout: vi.fn(),
  query: { value: "" },
}));

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push }),
  useSearchParams: () => new URLSearchParams(query.value),
}));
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

const many = (count: number) =>
  Array.from({ length: count }, (_, index) => ({ ...pack, packId: `p${index + 1}`, name: `Pack ${index + 1}` }));

describe("Packs", () => {
  beforeEach(() => {
    query.value = "";
    user.mockResolvedValue(null);
  });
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

  it("shows one page of packs, says where it is and links the others", async () => {
    query.value = "page=2";
    answer({ items: many(21) });
    render(<Packs />);

    expect(await screen.findByText("Page 2 of 3: packs 10–18 of 21")).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "Pack 10" })).toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: "Pack 9" })).not.toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: "Pack 19" })).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Page 2" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "Previous" })).toHaveAttribute("href", "/packs");
    expect(screen.getByRole("link", { name: "Next" })).toHaveAttribute("href", "/packs?page=3");
  });

  it("moves focus to the position when the page changes, not on arrival", async () => {
    answer({ items: many(10) });
    const view = render(<Packs />);
    const position = await screen.findByText("Page 1 of 2: packs 1–9 of 10");
    expect(position).not.toHaveFocus();

    query.value = "page=2";
    view.rerender(<Packs />);

    await waitFor(() => expect(position).toHaveFocus());
  });

  it("takes the page along to checkout", async () => {
    query.value = "page=2";
    answer({ items: many(10) });
    user.mockResolvedValue({ access_token: "t" });
    checkout.mockResolvedValue({ orderId: "o1", status: "HELD" });
    render(<Packs />);

    fireEvent.click(await screen.findByRole("button", { name: "Buy Pack 10" }));

    await waitFor(() => expect(push).toHaveBeenCalledWith("/checkout?order=o1&page=2"));
  });

  it("shows the last page when the address is past it", async () => {
    query.value = "page=7";
    answer({ items: many(10) });
    render(<Packs />);

    expect(await screen.findByText("Page 2 of 2: packs 10–10 of 10")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Next" })).not.toBeInTheDocument();
  });

  it("has no page links when everything fits", async () => {
    answer({ items: many(9) });
    render(<Packs />);

    expect(await screen.findByText("9 packs")).toBeInTheDocument();
    expect(screen.queryByRole("navigation", { name: "Pages" })).not.toBeInTheDocument();
  });

  it("shows where the page sits, for a visitor and for a collector", async () => {
    answer({ items: [] });
    render(<Packs />);
    expect(screen.getByRole("link", { name: "Home" })).toHaveAttribute("href", "/");

    cleanup();
    answer({ items: [] });
    user.mockResolvedValue({ access_token: "t" });
    render(<Packs />);
    expect(await screen.findByRole("link", { name: "My packs" })).toHaveAttribute("href", "/my-packs");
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
