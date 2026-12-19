import { afterEach, describe, expect, it, vi } from "vitest";
import { packsReturn, rememberPacksPage, takePacksReturn } from "./returnTo";

describe("return to the pack list", () => {
  afterEach(() => {
    sessionStorage.clear();
    vi.useRealTimers();
  });

  it("gives the remembered page once", () => {
    rememberPacksPage(3);

    expect(takePacksReturn()).toBe("/packs?page=3");
    expect(packsReturn()).toBeNull();
  });

  it("is forgotten after a while", () => {
    vi.useFakeTimers();
    rememberPacksPage(1);
    vi.advanceTimersByTime(31 * 60_000);

    expect(packsReturn()).toBeNull();
  });

  it("can only ever name the pack list", () => {
    sessionStorage.setItem("collectb.returnToPacks", `//evil.example:${Date.now()}`);

    expect(packsReturn()).toBe("/packs");
  });
});
