import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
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
    render(<CollectibleCard name="Frost Moth" serial={77} confirming />);

    expect(screen.getByText("Confirming")).toBeInTheDocument();
  });
});
