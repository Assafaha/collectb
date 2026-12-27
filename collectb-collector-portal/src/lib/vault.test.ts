import { describe, expect, it } from "vitest";
import type { VaultItem } from "./api";
import { itemState } from "./vault";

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
