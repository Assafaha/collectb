import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { useEffect } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import PackOpening3dPrototype from "./page";

// jsdom has no WebGL: the scene is replaced by a stand-in that reports "pack gone" as soon as it is told to open
vi.mock("./PackScene", () => ({
  default: function PackScene({ opening, onDone }: { opening: boolean; onDone: () => void }) {
    useEffect(() => {
      if (opening) onDone();
    }, [opening, onDone]);
    return <div data-testid="pack-scene" data-opening={opening} />;
  },
}));

function mockMotionSetting(reduce: boolean) {
  window.matchMedia = vi.fn().mockImplementation((query: string) => ({
    matches: reduce && query.includes("prefers-reduced-motion"),
    media: query,
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
  })) as unknown as typeof window.matchMedia;
}

describe("PackOpening3dPrototype", () => {
  beforeEach(() => {
    vi.stubGlobal("fetch", vi.fn(() => Promise.reject(new Error("offline"))));
    mockMotionSetting(false);
  });
  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
  });

  it("opens the pack scene, then leaves the fan of cards in view", async () => {
    render(<PackOpening3dPrototype />);
    expect(await screen.findByTestId("pack-scene")).toHaveAttribute("data-opening", "false");

    fireEvent.click(screen.getByRole("button", { name: /sealed pack/i }));

    expect(await screen.findByRole("button", { name: "Card 1 of 5, face down. Reveal it" })).toBeInTheDocument();
    expect(screen.queryByTestId("pack-scene")).not.toBeInTheDocument();
  });

  it("skips the scene when the device asks for reduced motion", async () => {
    mockMotionSetting(true);
    render(<PackOpening3dPrototype />);
    await screen.findByTestId("pack-scene");

    fireEvent.click(screen.getByRole("button", { name: /sealed pack/i }));

    expect(screen.getByRole("button", { name: "Card 1 of 5, face down. Reveal it" })).toBeInTheDocument();
  });
});
