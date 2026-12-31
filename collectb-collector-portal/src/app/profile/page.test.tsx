import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError, getMyVault, getProductFacts, type VaultItem } from "@/lib/api";
import Home from "./page";

const session = { accessToken: "test-token", me: { userId: "u1", displayName: "Omri" } };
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
    collectionId: "c1",
    collectionName: "Kanto",
    rarity: "Uncommon",
    rarityLevel: 2,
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
    sessionStorage.clear();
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

  const more = () => fireEvent.click(screen.getByText(/^More filters/));
  const cards = () => [...document.querySelectorAll("[data-item]")].map((card) => card.getAttribute("data-item"));
  const choose = (label: string, value: string) =>
    fireEvent.change(screen.getByLabelText(label), { target: { value } });

  const mixed = [
    item({ adcId: "m1", templateId: "t-pika", serial: 9 }),
    item({
      adcId: "m2",
      brandId: "b2",
      brandName: "Dragon Ball",
      collectionId: "c2",
      collectionName: "Saiyan Saga",
      templateName: "Goku",
      rarity: "Legendary",
      serial: 3,
      acquisitionType: "TRANSFER",
    }),
    item({ adcId: "m3", templateId: "t-pika", serial: 1, assetStatus: "FROZEN" }),
  ];

  it("searches by card, collection or serial number and clears again", async () => {
    vi.mocked(getMyVault).mockResolvedValue(mixed);
    render(<Home />);
    await screen.findByText("3 items");

    choose("Search", "saiyan");
    expect(cards()).toEqual(["m2"]);
    expect(screen.getByText("1 of 3 items")).toBeInTheDocument();

    choose("Search", "#9");
    expect(cards()).toEqual(["m1"]);

    choose("Search", "nothing like it");
    expect(screen.getByRole("heading", { name: "No cards match “nothing like it”" })).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "Clear filters" }));
    expect(cards()).toEqual(["m1", "m3", "m2"]);
  });

  it("narrows by brand, status, how it was got and duplicates", async () => {
    vi.mocked(getMyVault).mockResolvedValue(mixed);
    render(<Home />);
    await screen.findByText("3 items");
    more();

    choose("Brand", "b2");
    expect(cards()).toEqual(["m2"]);
    choose("Brand", "");

    choose("Status", "Frozen");
    expect(cards()).toEqual(["m3"]);
    choose("Status", "");

    choose("How I got it", "TRANSFER");
    expect(cards()).toEqual(["m2"]);
    choose("How I got it", "");

    fireEvent.click(screen.getByLabelText("Duplicates only"));
    expect(cards()).toEqual(["m1", "m3"]);
    expect(screen.getByText("More filters (1)")).toBeInTheDocument();
  });

  it("drops the chosen collection when another brand is chosen", async () => {
    vi.mocked(getMyVault).mockResolvedValue(mixed);
    render(<Home />);
    await screen.findByText("3 items");
    more();

    choose("Collection", "c2");
    expect(cards()).toEqual(["m2"]);
    choose("Brand", "b1");
    expect(cards()).toEqual(["m1", "m3"]);
  });

  it("sorts by name, and by the brand's own rarity levels", async () => {
    vi.mocked(getMyVault).mockResolvedValue([
      item({ adcId: "r1", templateName: "Abra", rarity: "Common", rarityLevel: 1 }),
      item({ adcId: "r2", templateName: "Zubat", rarity: "Mythic", rarityLevel: 5 }),
      item({ adcId: "r3", templateName: "Mew", rarity: "Uncommon", rarityLevel: 2 }),
    ]);
    render(<Home />);
    await screen.findAllByText("3 items");

    choose("Sort within each brand", "rarity");
    expect(cards()).toEqual(["r2", "r3", "r1"]);
    choose("Sort within each brand", "name");
    expect(cards()).toEqual(["r1", "r3", "r2"]);
  });

  it("does not count a cancelled or failed issuance as a duplicate", async () => {
    vi.mocked(getMyVault).mockResolvedValue([
      item({ adcId: "d1", templateId: "same" }),
      item({ adcId: "d2", templateId: "same", issuanceStatus: "CANCELLED" }),
      item({ adcId: "d3", templateId: "same", issuanceStatus: "ISSUANCE_FAILED" }),
    ]);
    render(<Home />);
    await screen.findAllByText("3 items");

    expect(screen.queryByLabelText("Duplicates only")).not.toBeInTheDocument();
  });

  it("keeps the filters and sort for this account when the page is loaded again", async () => {
    vi.mocked(getMyVault).mockResolvedValue(mixed);
    const first = render(<Home />);
    await screen.findByText("3 items");
    choose("Search", "pika");
    choose("Sort within each brand", "serial");
    first.unmount();

    render(<Home />);
    await screen.findByText("2 of 3 items");
    expect(screen.getByLabelText("Search")).toHaveValue("pika");
    expect(cards()).toEqual(["m3", "m1"]);
    cleanup();

    session.me.userId = "u2";
    render(<Home />);
    expect(await screen.findByText("3 items")).toBeInTheDocument();
    session.me.userId = "u1";
  });

  it("remembers that the filters were cleared, keeping the sort", async () => {
    vi.mocked(getMyVault).mockResolvedValue(mixed);
    const first = render(<Home />);
    await screen.findByText("3 items");
    choose("Sort within each brand", "serial");
    choose("Search", "pika");
    fireEvent.click(screen.getByRole("button", { name: "Clear filters" }));
    first.unmount();

    render(<Home />);
    expect(await screen.findByText("3 items")).toBeInTheDocument();
    expect(screen.getByLabelText("Sort within each brand")).toHaveValue("serial");
  });

  it("ignores a saved view it cannot read", async () => {
    sessionStorage.setItem("collectb.vault-view:u1", '{"filters":{"q":7},"sort":"price"}');
    vi.mocked(getMyVault).mockResolvedValue(mixed);
    render(<Home />);

    expect(await screen.findByText("3 items")).toBeInTheDocument();
    expect(screen.getByLabelText("Sort within each brand")).toHaveValue("newest");
  });

  it("sorts inside each brand without moving the brands", async () => {
    vi.mocked(getMyVault).mockResolvedValue(mixed);
    render(<Home />);
    await screen.findByText("3 items");

    choose("Sort within each brand", "serial");
    expect(cards()).toEqual(["m3", "m1", "m2"]);
    choose("Sort within each brand", "oldest");
    expect(cards()).toEqual(["m3", "m1", "m2"]);
    choose("Sort within each brand", "newest");
    expect(cards()).toEqual(["m1", "m3", "m2"]);
  });
});

