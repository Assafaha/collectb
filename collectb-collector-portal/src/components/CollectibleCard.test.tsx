import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { CollectibleCard } from "./CollectibleCard";

describe("CollectibleCard", () => {
  afterEach(cleanup);

  it("shows name, rarity and edition", () => {
    render(<CollectibleCard name="Sunwing Drake" rarity="Legendary" serial={7} editionSize={100} />);

    expect(screen.getByRole("figure")).toHaveTextContent("Sunwing DrakeLegendary · 7 / 100");
    expect(screen.getByRole("figure")).toHaveAttribute("data-rarity", "legendary");
    expect(screen.queryByText("Confirming")).not.toBeInTheDocument();
  });

  it("treats an unknown or missing rarity as common and keeps the serial", () => {
    render(<CollectibleCard name="Odd One" rarity={null} serial={12} />);

    expect(screen.getByRole("figure")).toHaveAttribute("data-rarity", "common");
    expect(screen.getByRole("figure")).toHaveTextContent("No. 12");
  });

  it("says so while the item is not confirmed", () => {
    render(<CollectibleCard name="Frost Moth" serial={77} notice="Confirming" />);

    expect(screen.getByText("Confirming")).toBeInTheDocument();
  });

  it("shows a placeholder when the artwork cannot be loaded", () => {
    const { container } = render(<CollectibleCard name="Frost Moth" serial={77} imageUrl="/gone.png" />);

    fireEvent.error(container.querySelector("img")!);

    expect(container.querySelector("img")).toBeNull();
    expect(screen.getByRole("figure")).toHaveTextContent("FFrost Moth");
  });

  it.each([
    ["Uncommon", "common"],
    ["Holo Rare", "epic"],
    ["Secret Rare", "legendary"],
  ])("frames %s as %s", (rarity, tier) => {
    render(<CollectibleCard name="Odd One" rarity={rarity} serial={1} />);

    expect(screen.getByRole("figure")).toHaveAttribute("data-rarity", tier);
  });

  it.each([
    [false, true],
    [true, false],
  ])("with reduced motion %s, tilts: %s", (reduced, tilts) => {
    vi.stubGlobal("matchMedia", () => ({ matches: reduced }));
    render(<CollectibleCard name="Frost Moth" serial={77} />);

    fireEvent.pointerMove(screen.getByRole("figure"), { clientX: 10, clientY: 10 });

    expect(screen.getByRole("figure").style.getPropertyValue("--tilt-x") !== "").toBe(tilts);
    vi.unstubAllGlobals();
  });
});
