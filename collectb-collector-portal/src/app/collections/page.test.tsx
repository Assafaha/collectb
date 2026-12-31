import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import Item from "./[collectionId]/page";
import Collections from "./page";

const query = vi.hoisted(() => ({ value: "" }));
const replace = vi.hoisted(() => vi.fn());

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace }),
  useSearchParams: () => new URLSearchParams(query.value),
  useParams: () => ({ collectionId: "c1" }),
}));
vi.mock("@/lib/auth", () => ({ getCurrentUser: async () => null, logout: vi.fn() }));

const collection = { collectionId: "c1", brandId: "b1", name: "Kanto", description: null };
const page = (items: unknown[]) => ({ items, totalItems: items.length, totalPages: 1 });

function answer(routes: Record<string, unknown>) {
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string) => {
      const path = url.replace("/api/v1/catalog", "").split("?")[0];
      return path in routes
        ? new Response(JSON.stringify(routes[path]), { status: 200 })
        : new Response("Not found", { status: 404 });
    }),
  );
}

describe("Collections", () => {
  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
    query.value = "";
    replace.mockReset();
  });

  const brands = [
    { brandId: "b1", name: "Acme", description: null },
    { brandId: "b2", name: "Zenith", description: null },
  ];
  const johto = { collectionId: "c2", brandId: "b2", name: "Johto", description: null };

  /** Answers by whole address, so a test can see what was asked for. */
  function catalog(extra: Record<string, unknown> = {}) {
    const routes: Record<string, unknown> = {
      "/brands?size=100": page(brands),
      "/brands?page=0&size=10": page(brands),
      "/brands/b1": brands[0],
      "/brands/b2": brands[1],
      "/brands/b1/collections?size=100": page([collection]),
      "/brands/b2/collections?size=100": page([johto]),
      "/packs": { items: [{ brandId: "b2", collectionId: "c2" }] },
      ...extra,
    };
    const fetched = vi.fn(async (url: string) => {
      const path = url.replace("/api/v1/catalog", "");
      return path in routes
        ? new Response(JSON.stringify(routes[path]), { status: 200 })
        : new Response("Not found", { status: 404 });
    });
    vi.stubGlobal("fetch", fetched);
    return fetched;
  }

  it("asks the server to search, keeping only the matching collections of a brand found that way", async () => {
    query.value = "q=joh";
    catalog({
      "/brands?q=joh&page=0&size=10": page([brands[1]]),
      "/brands/b2/collections?size=100&q=joh": page([johto]),
    });
    render(<Collections />);

    expect(await screen.findByRole("link", { name: "Johto" })).toBeInTheDocument();
    expect(screen.getByRole("searchbox", { name: "Search brands and collections" })).toHaveValue("joh");
    expect(screen.getByRole("link", { name: "Clear filters" })).toHaveAttribute("href", "/collections");
  });

  it("puts the search and the filters in the address", async () => {
    catalog();
    render(<Collections />);
    await screen.findByRole("link", { name: "Kanto" });

    fireEvent.change(screen.getByRole("searchbox"), { target: { value: " kan " } });
    fireEvent.click(screen.getByRole("button", { name: "Search" }));
    expect(replace).toHaveBeenLastCalledWith("/collections?q=kan", { scroll: false });

    fireEvent.change(screen.getByLabelText("Brand"), { target: { value: "b2" } });
    expect(replace).toHaveBeenLastCalledWith("/collections?q=kan&brand=b2", { scroll: false });

    fireEvent.click(screen.getByLabelText("With packs on sale"));
    expect(replace).toHaveBeenLastCalledWith("/collections?q=kan&onSale=true", { scroll: false });
  });

  it("ends the search when the box is emptied, and says when a search finds no card", async () => {
    query.value = "q=zzz";
    catalog({
      "/collections/c1": collection,
      "/collections/c1/rarities": [],
      "/collections/c1/templates?q=zzz&page=0&size=24": page([]),
    });
    render(<Item />);

    expect(await screen.findByRole("heading", { name: "No cards match “zzz”" })).toBeInTheDocument();
    fireEvent.change(screen.getByRole("searchbox"), { target: { value: "" } });
    expect(replace).toHaveBeenLastCalledWith("/collections/c1", { scroll: false });
  });

  it("takes typed search text along when another filter changes", async () => {
    catalog();
    render(<Collections />);
    await screen.findByRole("link", { name: "Kanto" });

    fireEvent.change(screen.getByRole("searchbox"), { target: { value: " joh " } });
    fireEvent.change(screen.getByLabelText("Brand"), { target: { value: "b2" } });
    expect(replace).toHaveBeenLastCalledWith("/collections?q=joh&brand=b2", { scroll: false });
    cleanup();

    catalog({ "/collections/c1": collection, "/collections/c1/rarities": [], "/collections/c1/templates?page=0&size=24": page([]) });
    render(<Item />);
    await screen.findByText("No cards released yet");
    fireEvent.change(screen.getByRole("searchbox"), { target: { value: "owl" } });
    fireEvent.change(screen.getByLabelText("Sort"), { target: { value: "NAME" } });
    expect(replace).toHaveBeenLastCalledWith("/collections/c1?q=owl&sort=NAME", { scroll: false });
  });

  it("empties typed but unsubmitted text when the filters are cleared", async () => {
    query.value = "brand=b2";
    catalog();
    render(<Collections />);
    await screen.findByRole("link", { name: "Johto" });

    fireEvent.change(screen.getByRole("searchbox"), { target: { value: "joh" } });
    fireEvent.click(screen.getByRole("link", { name: "Clear filters" }));
    expect(screen.getByRole("searchbox")).toHaveValue("");
  });

  it("shows one chosen brand", async () => {
    query.value = "brand=b2";
    catalog();
    render(<Collections />);

    expect(await screen.findByRole("link", { name: "Johto" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Kanto" })).not.toBeInTheDocument();
  });

  it("shows only collections with packs on sale", async () => {
    query.value = "onSale=true";
    catalog();
    render(<Collections />);

    expect(await screen.findByRole("link", { name: "Johto" })).toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: "Acme" })).not.toBeInTheDocument();
  });

  it("narrows a chosen brand, or what is on sale, by the search too", async () => {
    query.value = "brand=b2&q=joh";
    catalog({ "/brands/b2/collections?size=100&q=joh": page([johto]) });
    render(<Collections />);
    expect(await screen.findByRole("link", { name: "Johto" })).toBeInTheDocument();
    cleanup();

    query.value = "onSale=true&q=kan";
    catalog({ "/brands/b2/collections?size=100&q=kan": page([]) });
    render(<Collections />);
    expect(await screen.findByText(/^No collections match/)).toBeInTheDocument();
  });

  it("says when nothing matches", async () => {
    query.value = "q=zzz";
    catalog({ "/brands?q=zzz&page=0&size=10": page([]) });
    render(<Collections />);

    expect(await screen.findByText(/^No collections match/)).toBeInTheDocument();
  });

  it("filters and sorts a collection's cards on the server", async () => {
    query.value = "q=pika&rarity=Rare&sort=RARITY";
    const fetched = catalog({
      "/collections/c1": collection,
      "/collections/c1/rarities": ["Rare", "Common"],
      "/collections/c1/templates?q=pika&rarity=Rare&sort=RARITY&page=0&size=24": page([
        { templateId: "t1", displayName: "Pikachu", rarity: "Rare", editionSize: 100, mediaUrl: null },
      ]),
    });
    render(<Item />);

    expect(await screen.findByText("1 matching item")).toBeInTheDocument();
    expect(screen.getByLabelText("Rarity")).toHaveValue("Rare");
    expect(fetched).toHaveBeenCalledWith(
      "/api/v1/catalog/collections/c1/templates?q=pika&rarity=Rare&sort=RARITY&page=0&size=24",
      expect.anything(),
    );

    fireEvent.change(screen.getByLabelText("Sort"), { target: { value: "NAME" } });
    expect(replace).toHaveBeenLastCalledWith("/collections/c1?q=pika&rarity=Rare&sort=NAME", { scroll: false });
  });

  it("lists each brand's collections", async () => {
    answer({
      "/brands": page([{ brandId: "b1", name: "Acme", description: null }]),
      "/brands/b1/collections": page([collection]),
    });
    render(<Collections />);

    expect(await screen.findByRole("link", { name: "Kanto" })).toHaveAttribute("href", "/collections/c1");
    expect(screen.getByRole("heading", { name: "Acme" })).toBeInTheDocument();
  });

  it("shows a collection's items and where it sits", async () => {
    answer({
      "/collections/c1": collection,
      "/collections/c1/templates": page([
        { templateId: "t1", displayName: "Pikachu", rarity: "Rare", editionSize: 100, mediaUrl: null },
      ]),
    });
    render(<Item />);

    expect(await screen.findByRole("heading", { name: "Kanto" })).toBeInTheDocument();
    expect(screen.getByText("Rare · edition of 100")).toBeInTheDocument();
    const trail = screen.getByRole("navigation", { name: "Breadcrumb" });
    expect(trail).toHaveTextContent("CollectionsKanto");
  });

  it("lists the packs that draw from the collection", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string) => {
        const body = url.endsWith("/packs")
          ? { items: [{ packId: "p1", name: "Kanto booster", collectionId: "c1", priceMinor: 499, currency: "USD" }] }
          : url.includes("/templates")
            ? page([])
            : collection;
        return new Response(JSON.stringify(body), { status: 200 });
      }),
    );
    render(<Item />);

    expect(await screen.findByRole("link", { name: "Kanto booster" })).toHaveAttribute("href", "/packs");
  });

  it("shows the last page when the address is past it", async () => {
    query.value = "page=9";
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string) => {
        if (url.endsWith("/packs")) return new Response(JSON.stringify({ items: [] }), { status: 200 });
        const body = url.includes("/templates")
          ? { items: [], totalItems: 30, totalPages: 2 }
          : collection;
        return new Response(JSON.stringify(body), { status: 200 });
      }),
    );
    render(<Item />);

    expect(await screen.findByText(/page 2 of 2/)).toBeInTheDocument();
    expect(fetch).toHaveBeenCalledWith("/api/v1/catalog/collections/c1/templates?page=1&size=24", expect.anything());
  });

  it("offers a retry when the catalog cannot be read", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => new Response("", { status: 500 })));
    render(<Collections />);

    expect(await screen.findByRole("alert")).toHaveTextContent("Could not load the collections.");
  });

  it("says when a collection is not public", async () => {
    answer({});
    render(<Item />);

    expect(await screen.findByText("That collection was not found.")).toBeInTheDocument();
  });
});
