import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError, getMyVault, getProductFacts, type VaultItem } from "@/lib/api";
import Home from "./page";

const session = { accessToken: "test-token", me: { displayName: "Omri" } };
const router = { replace: vi.fn(), back: vi.fn() };
let query = "";

vi.mock("next/navigation", () => ({ useRouter: () => router, useSearchParams: () => new URLSearchParams(query) }));
vi.mock("@/lib/auth", () => ({ getCurrentUser: async () => ({}), logout: vi.fn() }));
vi.mock("@/lib/useSession", () => ({ useSession: () => session, leaveIfSignedOut: vi.fn() }));
vi.mock("@/lib/api", async (original) => ({
  ...(await original<typeof import("@/lib/api")>()),
  getMyVault: vi.fn(),
  getProductFacts: vi.fn(),
}));

function item(overrides: Partial<VaultItem> & { adcId: string }): VaultItem {
  return {
    templateId: `t-${overrides.adcId}`,
    brandId: "b1",
    brandName: "Pokemon",
    templateName: "Pikachu",
    rarity: "Uncommon",
    editionSize: 500,
    serial: 25,
    issuanceStatus: "ISSUED",
    assetStatus: "ACTIVE",
    ownershipStatus: "ACTIVE",
    acquisitionType: "ISSUANCE",
    acquiredAt: "2026-12-01T10:00:00Z",
    reserved: false,
    transferConfirming: false,
    ...overrides,
  };
}

const pikachu = item({ adcId: "a1" });
const gyarados = item({
  adcId: "a2",
  templateName: "Gyarados",
  rarity: "Holo Rare",
  editionSize: 100,
  serial: 56,
  issuanceStatus: "PENDING_ISSUANCE",
});

describe("My collection", () => {
  beforeEach(() => {
    query = "";
    router.replace.mockReset();
    router.back.mockReset();
    vi.mocked(getMyVault).mockReset().mockResolvedValue([pikachu, gyarados]);
    vi.mocked(getProductFacts).mockReset().mockResolvedValue({ collectionName: "Kanto Demo" });
  });
  afterEach(cleanup);

  it("shows each held item with artwork, linking to its detail", async () => {
    const { container } = render(<Home />);

    const link = await screen.findByRole("link", { name: /Pikachu/ });
    expect(link).toHaveAttribute("href", "/profile?item=a1");
    expect(link).toHaveTextContent("Uncommon · 25 / 500");
    expect(container.querySelector("img")).toHaveAttribute("src", "/api/v1/catalog/templates/t-a1/media");
    expect(screen.getByText("2 items · 1 confirming")).toBeInTheDocument();
  });

  it("asks again while an item is being confirmed", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    render(<Home />);
    await screen.findByText("2 items · 1 confirming");
    vi.mocked(getMyVault).mockResolvedValue([pikachu]);

    await act(() => vi.advanceTimersByTimeAsync(5000));
    expect(screen.queryByText(/confirming/)).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: /Gyarados/ })).not.toBeInTheDocument();
    vi.useRealTimers();
  });

  it("offers the shop when there is nothing yet", async () => {
    vi.mocked(getMyVault).mockResolvedValue([]);
    render(<Home />);

    expect(await screen.findByRole("link", { name: "Browse packs on sale" })).toHaveAttribute("href", "/packs");
  });

  it("marks a pending item as confirming, never as issued", async () => {
    query = "item=a2";
    render(<Home />);

    const detail = await screen.findByRole("complementary", { name: "Gyarados" });
    expect(within(detail).getByText("Confirming issuance")).toBeInTheDocument();
    expect(screen.queryByText("Issued to you")).not.toBeInTheDocument();
    expect(within(screen.getByRole("link", { name: /Gyarados/ })).getByText("Confirming")).toBeInTheDocument();
  });

  it("shows the selected item's details", async () => {
    query = "item=a1";
    render(<Home />);

    const detail = await screen.findByRole("complementary", { name: "Pikachu" });
    expect(await within(detail).findByText("Kanto Demo")).toBeInTheDocument();
    expect(within(detail).getByText("Pokemon")).toBeInTheDocument();
    expect(within(detail).getByText("25 of 500")).toBeInTheDocument();
    expect(within(detail).getByText("Issued to you")).toBeInTheDocument();
  });

  it("closes the detail without leaving the collection", async () => {
    query = "item=a1";
    render(<Home />);

    fireEvent.click(await screen.findByRole("button", { name: "Back to collection" }));

    expect(router.replace).toHaveBeenCalledWith("/profile", { scroll: false });
  });

  it("goes back when closing an item opened from the gallery, and returns focus to its card", async () => {
    const { rerender } = render(<Home />);
    fireEvent.click(await screen.findByRole("link", { name: /Pikachu/ }));
    query = "item=a1";
    rerender(<Home />);

    fireEvent.click(screen.getByRole("button", { name: "Back to collection" }));
    query = "";
    rerender(<Home />);

    expect(router.back).toHaveBeenCalled();
    expect(router.replace).not.toHaveBeenCalled();
    expect(screen.getByRole("link", { name: /Pikachu/ })).toHaveFocus();
  });

  it("filters by rarity", async () => {
    render(<Home />);

    fireEvent.click(await screen.findByRole("button", { name: "Holo Rare" }));

    expect(screen.queryByRole("link", { name: /Pikachu/ })).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: /Gyarados/ })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Holo Rare" })).toHaveAttribute("aria-pressed", "true");
  });

  it("has a section per brand with its item count, the brand of the newest item first", async () => {
    const goku = item({ adcId: "a3", brandId: "b2", brandName: "Dragon Ball", templateName: "Goku" });
    vi.mocked(getMyVault).mockResolvedValue([goku, pikachu, gyarados]);
    render(<Home />);

    const pokemon = await screen.findByRole("region", { name: "Pokemon" });
    expect(screen.getAllByRole("region").map((section) => section.querySelector("h2")?.textContent)).toEqual([
      "Dragon Ball",
      "Pokemon",
    ]);
    expect(within(pokemon).getByText("2 items")).toBeInTheDocument();
    expect(within(pokemon).getAllByRole("link")).toHaveLength(2);
    expect(within(pokemon).queryByRole("link", { name: /Goku/ })).not.toBeInTheDocument();
    expect(within(screen.getByRole("region", { name: "Dragon Ball" })).getByText("1 item")).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "Holo Rare" }));
    expect(screen.queryByRole("region", { name: "Dragon Ball" })).not.toBeInTheDocument();
    expect(within(screen.getByRole("region", { name: "Pokemon" })).getByText("1 item")).toBeInTheDocument();
    expect(screen.getByText(/^1 of 3 items/)).toBeInTheDocument();
  });

  it("keeps the order of the brands under a filter", async () => {
    const goku = item({ adcId: "a3", brandId: "b2", brandName: "Dragon Ball", rarity: "Rare" });
    const vegeta = item({ adcId: "a4", brandId: "b2", brandName: "Dragon Ball" });
    vi.mocked(getMyVault).mockResolvedValue([goku, pikachu, vegeta]);
    render(<Home />);

    fireEvent.click(await screen.findByRole("button", { name: "Uncommon" }));

    expect(screen.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent)).toEqual([
      "Dragon Ball",
      "Pokemon",
    ]);
  });

  it("says so for an item the collector does not hold", async () => {
    query = "item=someone-elses";
    render(<Home />);

    expect(await screen.findByText("That item is not in your collection.")).toBeInTheDocument();
    expect(screen.queryByRole("complementary")).not.toBeInTheDocument();
  });

  it("has an empty state", async () => {
    vi.mocked(getMyVault).mockResolvedValue([]);
    render(<Home />);

    expect(await screen.findByText("No collectibles yet")).toBeInTheDocument();
  });

  it.each([403, 404])("says there is no collector profile on %i", async (status) => {
    vi.mocked(getMyVault).mockRejectedValue(new ApiError(status, "no"));
    render(<Home />);

    expect(await screen.findByText(/no collector profile/i)).toBeInTheDocument();
  });

  it("offers a retry when the API fails", async () => {
    vi.mocked(getMyVault).mockRejectedValue(new ApiError(500, "boom"));
    render(<Home />);

    expect(await screen.findByRole("alert")).toHaveTextContent(/could not load/i);
  });
});
