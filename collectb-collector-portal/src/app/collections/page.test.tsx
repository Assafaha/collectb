import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import Item from "./[collectionId]/page";
import Collections from "./page";

const query = vi.hoisted(() => ({ value: "" }));

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: vi.fn() }),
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
