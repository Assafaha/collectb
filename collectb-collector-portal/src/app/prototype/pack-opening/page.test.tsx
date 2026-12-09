import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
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

  it("tears the pack into a fan, turns a picked card over and shows the result", async () => {
    render(<PackOpeningPrototype />);
    await openPack();

    // the tear and the pack dropping away take about a second with full motion
    fireEvent.click(await screen.findByRole("button", { name: "Card 1 of 5, face down. Reveal it" }, { timeout: 3000 }));

    // the picked card turns over and can be put back
    fireEvent.click(await screen.findByRole("button", { name: /Put it back/ }, { timeout: 2000 }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Look again/ })).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "Reveal all" }));
    fireEvent.click(screen.getByRole("button", { name: "See summary" }));

    expect(await screen.findByRole("heading", { name: "Your pack" })).toBeInTheDocument();
    expect(screen.getAllByRole("figure")).toHaveLength(5);
    const result = (screen.getByLabelText("Trial result") as HTMLTextAreaElement).value;
    expect(result).toContain("Cards from: fake");
    expect(result).toContain("Motion: full (setting: system)");
    expect(result).toMatch(/Frames: \d+, average \d+ fps/);
  });

  it("skips the tear and shows the fan at once when the device asks for reduced motion", async () => {
    mockMotionSetting(true);
    const { container } = render(<PackOpeningPrototype />);
    await openPack();

    expect(container.querySelector("main")).toHaveAttribute("data-reduced", "true");
    expect(screen.getByRole("button", { name: "Card 1 of 5, face down. Reveal it" })).toBeInTheDocument();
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
