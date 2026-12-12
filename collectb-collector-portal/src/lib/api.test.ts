import { afterEach, describe, expect, it, vi } from "vitest";
import { getMyVault } from "./api";

describe("getMyVault", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("reads every page of the vault, in order", async () => {
    const fetch = vi.fn(async (path: string) => {
      const page = Number(new URL(path, "http://x").searchParams.get("page"));
      return Response.json({ items: [{ adcId: `a${page}` }], totalPages: 3 });
    });
    vi.stubGlobal("fetch", fetch);

    const items = await getMyVault("test-token");

    expect(items.map((item) => item.adcId)).toEqual(["a0", "a1", "a2"]);
    expect(fetch).toHaveBeenCalledTimes(3);
  });
});
