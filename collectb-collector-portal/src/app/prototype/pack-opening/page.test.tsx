import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import PackOpeningPrototype from "./page";

function mockMotionSetting(reduce: boolean) {
  window.matchMedia = vi.fn().mockImplementation((query: string) => ({
    matches: reduce && query.includes("prefers-reduced-motion"),
    media: query,
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
  })) as unknown as typeof window.matchMedia;
}

/** The catalog is unreachable, so the page uses its fake cards (the page's fallback path). */
function offlineCatalog() {
  vi.stubGlobal("fetch", vi.fn(() => Promise.reject(new Error("offline"))));
}

async function openPack() {
  fireEvent.click(await screen.findByRole("button", { name: /sealed pack/i }));
}

describe("PackOpeningPrototype", () => {
  beforeEach(() => {
    offlineCatalog();
    mockMotionSetting(false);
  });
  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  it("shows a sealed pack once the cards are loaded", async () => {
    render(<PackOpeningPrototype />);

    expect(screen.getByRole("status")).toHaveTextContent("Loading cards");
    expect(await screen.findByRole("button", { name: /sealed pack/i })).toBeEnabled();
  });

  it("walks through tearing the pack, revealing five cards and the result", async () => {
    render(<PackOpeningPrototype />);
    await openPack();

    // tearing takes a moment with full motion, then the first card waits face down
    expect(screen.getByRole("button", { name: /sealed pack/i })).toBeDisabled();
    for (let card = 1; card <= 5; card++) {
      fireEvent.click(await screen.findByRole("button", { name: `Reveal card ${card} of 5` }, { timeout: 2000 }));
      fireEvent.click(screen.getByRole("button", { name: card < 5 ? "Next card" : "Finish" }));
    }

    expect(await screen.findByRole("heading", { name: "Your pack" })).toBeInTheDocument();
    expect(screen.getAllByRole("figure")).toHaveLength(5);
    const result = (screen.getByLabelText("Trial result") as HTMLTextAreaElement).value;
    expect(result).toContain("Cards from: fake");
    expect(result).toContain("Motion: full (setting: system)");
    expect(result).toMatch(/Frames: \d+, average \d+ fps/);
  });

  it("skips the tear delay and marks the page when the device asks for reduced motion", async () => {
    mockMotionSetting(true);
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { container } = render(<PackOpeningPrototype />);
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0);
    });
    await openPack();

    expect(container.querySelector("main")).toHaveAttribute("data-reduced", "true");
    // no 700 ms tear: the first card is ready as soon as timers with a zero delay have run
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0);
    });
    expect(screen.getByRole("button", { name: "Reveal card 1 of 5" })).toBeInTheDocument();
  });

  it("lets the person force reduced or full motion regardless of the device", async () => {
    mockMotionSetting(true);
    const { container } = render(<PackOpeningPrototype />);
    await screen.findByRole("button", { name: /sealed pack/i });
    expect(container.querySelector("main")).toHaveAttribute("data-reduced", "true");

    fireEvent.change(screen.getByLabelText("Motion"), { target: { value: "full" } });
    expect(container.querySelector("main")).toHaveAttribute("data-reduced", "false");

    fireEvent.change(screen.getByLabelText("Motion"), { target: { value: "reduce" } });
    await waitFor(() => expect(container.querySelector("main")).toHaveAttribute("data-reduced", "true"));
  });
});
