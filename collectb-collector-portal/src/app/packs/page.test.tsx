import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { useSyncExternalStore } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import Packs from "./page";
import { ApiError } from "@/lib/api";
import { packsReturn } from "@/lib/returnTo";

const { push, user, checkout, query } = vi.hoisted(() => ({
  push: vi.fn(),
  user: vi.fn(),
  checkout: vi.fn(),
  query: { value: "", changed: () => {} },
}));

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push }),
  // as in Next, the address changed through history.replaceState is seen by the page
  useSearchParams: () =>
    new URLSearchParams(
      useSyncExternalStore(
        (changed) => {
          query.changed = changed;
          return () => {};
        },
        () => query.value,
      ),
    ),
}));
// jsdom has no WebGL; the viewer has its own test
vi.mock("@/components/pack/PackViewer", () => ({
  default: ({ packs, index, way }: { packs: { name: string }[]; index: number; way: number }) => (
    <div data-testid="viewer" data-way={way}>{`3D ${packs[index].name}`}</div>
  ),
}));
vi.mock("@/lib/auth", () => ({ getCurrentUser: user, logout: vi.fn() }));
vi.mock("@/lib/shop", () => ({ checkout }));

const pack = {
  packId: "p1",
  name: "Origins booster",
  brandName: "Acme",
  collectionId: "c1",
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
    vi.spyOn(window.history, "replaceState").mockImplementation((_state, _unused, url) => {
      query.value = String(url).split("?")[1] ?? "";
      query.changed();
    });
    user.mockResolvedValue(null);
  });
  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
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
    checkout.mockRejectedValue(new ApiError(403, "Confirm your birth date in Account to buy packs"));
    render(<Packs />);

    fireEvent.click(await screen.findByRole("button", { name: "Buy Origins booster" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("Confirm your birth date in Account");
    expect(screen.getByRole("link", { name: "Open Account" })).toHaveAttribute("href", "/profile/account");
    expect(push).not.toHaveBeenCalled();
  });

  it("offers a visitor sign-in or an account, and remembers the page", async () => {
    query.value = "page=10";
    answer({ items: many(10) });
    user.mockResolvedValue(null);
    render(<Packs />);

    fireEvent.click(await screen.findByRole("button", { name: "Buy Pack 10" }));

    expect(await screen.findByRole("link", { name: "create an account" })).toHaveAttribute("href", "/register");
    expect(screen.getByRole("link", { name: "sign in" })).toHaveAttribute("href", "/sign-in");
    expect(packsReturn()).toBe("/packs?page=10");
    expect(push).not.toHaveBeenCalled();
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

  it("shows one pack at a time and turns either way, round the end", async () => {
    answer({ items: many(3) });
    render(<Packs />);

    expect(await screen.findByRole("heading", { name: "Pack 1" })).toBeInTheDocument();
    expect(screen.getAllByRole("button", { name: /^Buy/ })).toHaveLength(1);
    expect(screen.getByRole("status")).toHaveTextContent("Pack 1 of 3: Pack 1");

    fireEvent.click(screen.getByRole("button", { name: "Next pack" }));
    expect(screen.getByRole("heading", { name: "Pack 2" })).toBeInTheDocument();
    expect(await screen.findByText("3D Pack 2")).toHaveAttribute("data-way", "1");
    expect(query.value).toBe("page=2");

    fireEvent.click(screen.getByRole("button", { name: "Previous pack" }));
    fireEvent.click(screen.getByRole("button", { name: "Previous pack" }));
    expect(screen.getByRole("heading", { name: "Pack 3" })).toBeInTheDocument();
    expect(screen.getByText("3D Pack 3")).toHaveAttribute("data-way", "-1");
    expect(screen.getByRole("button", { name: "Buy Pack 3" })).toBeInTheDocument();

    fireEvent.keyDown(screen.getByRole("button", { name: "Next pack" }), { key: "ArrowRight" });
    expect(screen.getByRole("heading", { name: "Pack 1" })).toBeInTheDocument();

    // Alt+Left is the browser's Back
    fireEvent.keyDown(screen.getByRole("button", { name: "Next pack" }), { key: "ArrowLeft", altKey: true });
    expect(screen.getByRole("heading", { name: "Pack 1" })).toBeInTheDocument();
  });

  it("stays on a pack while it is being held, so a refusal is seen", async () => {
    answer({ items: many(2) });
    user.mockResolvedValue({ access_token: "t" });
    let refuse: (reason: Error) => void = () => {};
    checkout.mockReturnValue(new Promise((_, reject) => (refuse = reject)));
    render(<Packs />);
    fireEvent.click(await screen.findByRole("button", { name: "Buy Pack 1" }));
    await waitFor(() => expect(checkout).toHaveBeenCalled());

    fireEvent.click(screen.getByRole("button", { name: "Next pack" }));
    expect(screen.getByRole("heading", { name: "Pack 1" })).toBeInTheDocument();
    refuse(new ApiError(409, "Sold out"));
    expect(await screen.findByRole("alert")).toHaveTextContent("Sold out");

    fireEvent.click(screen.getByRole("button", { name: "Next pack" }));
    expect(screen.getByRole("heading", { name: "Pack 2" })).toBeInTheDocument();
  });

  it("does not carry one pack's message over to the next", async () => {
    answer({ items: many(2) });
    render(<Packs />);
    fireEvent.click(await screen.findByRole("button", { name: "Buy Pack 1" }));
    await screen.findByRole("link", { name: "create an account" });

    fireEvent.click(screen.getByRole("button", { name: "Next pack" }));

    expect(screen.queryByRole("link", { name: "create an account" })).not.toBeInTheDocument();
  });

  it("takes the page along to checkout", async () => {
    query.value = "page=10";
    answer({ items: many(10) });
    user.mockResolvedValue({ access_token: "t" });
    checkout.mockResolvedValue({ orderId: "o1", status: "HELD" });
    render(<Packs />);

    fireEvent.click(await screen.findByRole("button", { name: "Buy Pack 10" }));

    await waitFor(() => expect(push).toHaveBeenCalledWith("/checkout?order=o1&page=10"));
  });

  it("shows the last pack when the address is past it", async () => {
    query.value = "page=70";
    answer({ items: many(10) });
    render(<Packs />);

    expect(await screen.findByRole("heading", { name: "Pack 10" })).toBeInTheDocument();
  });

  it("has nothing to turn to when there is one pack", async () => {
    answer({ items: [pack] });
    render(<Packs />);

    await screen.findByRole("heading", { name: "Origins booster" });
    expect(screen.queryByRole("button", { name: "Next pack" })).not.toBeInTheDocument();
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
