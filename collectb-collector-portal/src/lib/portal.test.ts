import { describe, expect, it } from "vitest";
import { decidePortal } from "./portal";

describe("decidePortal", () => {
  it("sends a user with no brand role to the collector portal", () => {
    expect(decidePortal(["COLLECTOR"], null)).toEqual({ kind: "collector" });
    expect(decidePortal([], null)).toEqual({ kind: "collector" });
  });

  it("sends a brand-only user to the brand portal", () => {
    expect(decidePortal(["BRAND_EDITOR"], null)).toEqual({ kind: "brand" });
    expect(decidePortal(["PLATFORM_ADMIN"], "collector")).toEqual({ kind: "brand" });
  });

  it("asks a user with both kinds of role, unless they chose before", () => {
    expect(decidePortal(["COLLECTOR", "BRAND_ADMIN"], null)).toEqual({ kind: "choose", remembered: null });
    expect(decidePortal(["COLLECTOR", "BRAND_ADMIN"], "brand")).toEqual({ kind: "brand" });
    expect(decidePortal(["COLLECTOR", "BRAND_ADMIN"], "collector")).toEqual({ kind: "collector" });
  });

  it("ignores a stored value that is not a portal", () => {
    expect(decidePortal(["COLLECTOR", "BRAND_ADMIN"], "junk")).toEqual({ kind: "choose", remembered: null });
  });
});
