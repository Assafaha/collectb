import { describe, expect, it } from "vitest";
import type { VaultItem } from "./api";
import { byBrand, itemState } from "./vault";

const issued = { issuanceStatus: "ISSUED", assetStatus: "ACTIVE", ownershipStatus: "ACTIVE" } as VaultItem;

describe("itemState", () => {
  it("reads a settled item as issued", () => {
    expect(itemState(issued)).toEqual({ text: "Issued to you", tone: "good" });
  });

  it.each([
    [{ issuanceStatus: "PENDING_ISSUANCE" }, "Confirming"],
    [{ issuanceStatus: "SOMETHING_NEW" }, "Confirming"],
    [{ issuanceStatus: "ISSUANCE_FAILED" }, "Not issued"],
    [{ issuanceStatus: "CANCELLED" }, "Cancelled"],
    [{ assetStatus: "FROZEN" }, "Frozen"],
    [{ assetStatus: "REVOKED" }, "Revoked"],
    [{ assetStatus: "BURNED" }, "Retired"],
    [{ ownershipStatus: "TRANSFER_PENDING" }, "Transfer pending"],
    [{ reserved: true }, "Offered"],
    [{ transferConfirming: true }, "Confirming"],
    [{ reserved: true, assetStatus: "FROZEN" }, "Frozen"],
  ])("badges %o as %s", (change, badge) => {
    expect(itemState({ ...issued, ...change }).badge).toBe(badge);
  });
});

describe("byBrand", () => {
  it("gathers interleaved brands without changing the order of their items", () => {
    const held = [
      { adcId: "1", brandId: "a", brandName: "A" },
      { adcId: "2", brandId: "b", brandName: null },
      { adcId: "3", brandId: "a", brandName: "A" },
    ] as VaultItem[];

    expect(byBrand(held).map(({ name, items }) => [name, items.map((item) => item.adcId)])).toEqual([
      ["A", ["1", "3"]],
      ["Unknown brand", ["2"]],
    ]);
  });
});
