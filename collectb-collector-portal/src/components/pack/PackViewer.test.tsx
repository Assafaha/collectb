import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { StageOptions } from "./packStage";
import PackViewer from "./PackViewer";

const { stage, made } = vi.hoisted(() => ({
  stage: { show: vi.fn(), rip: vi.fn(), seal: vi.fn(), nudge: vi.fn(), lean: vi.fn(), dispose: vi.fn() },
  made: { options: undefined as StageOptions | undefined, fails: false },
}));

// jsdom has no WebGL and no 2D canvas
vi.mock("./packStage", () => ({
  PackStage: class {
    constructor(_host: HTMLElement, options: StageOptions) {
      if (made.fails) throw new Error("no WebGL");
      made.options = options;
      Object.assign(this, stage);
    }
  },
}));
vi.mock("./packArt", () => ({
  printFront: ({ name }: { name: string }) => {
    const ink = document.createElement("canvas");
    ink.dataset.testid = `picture of ${name}`;
    return { ink };
  },
}));
vi.mock("./coverArt", () => ({ coverArt: () => Promise.resolve([]) }));

const packs = ["One", "Two"].map((name) => ({
  packId: name,
  name,
  brandId: "b1",
  brandName: "Acme",
  collectionId: "c",
  collectionName: "Set",
  priceMinor: 499,
  currency: "USD",
  cardCount: 3,
  saleEndsAt: null,
  slots: [],
}));

const press = () => screen.getByRole("button", { name: /sealed pack/ });

describe("PackViewer", () => {
  beforeEach(() => {
    made.fails = false;
    stage.rip.mockReturnValue(true);
    window.matchMedia = vi.fn().mockReturnValue({
      matches: false,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    }) as unknown as typeof window.matchMedia;
  });
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it("rips on the second press, not the first, and can be sealed again", () => {
    render(<PackViewer packs={packs} index={0} way={1} onTurn={vi.fn()} />);

    fireEvent.click(press(), { detail: 1 });
    expect(stage.nudge).toHaveBeenCalled();
    expect(stage.rip).not.toHaveBeenCalled();
    expect(screen.getByRole("status")).toHaveTextContent("Once more");

    fireEvent.click(press(), { detail: 2 });
    expect(stage.rip).toHaveBeenCalledTimes(1);

    act(() => made.options!.onOpened());
    expect(screen.getByRole("status")).toHaveTextContent("nothing was bought");
    screen.getByRole("button", { name: "Seal it again" }).focus();
    fireEvent.click(screen.getByRole("button", { name: "Seal it again" }));
    expect(stage.seal).toHaveBeenCalled();
    expect(press()).toHaveFocus();
  });

  it("rips on one press from the keyboard", () => {
    render(<PackViewer packs={packs} index={0} way={1} onTurn={vi.fn()} />);
    fireEvent.click(press(), { detail: 0 });
    expect(stage.rip).toHaveBeenCalledTimes(1);
  });

  it("starts the next pack sealed, coming in from the asked side", () => {
    const view = render(<PackViewer packs={packs} index={0} way={1} onTurn={vi.fn()} />);
    act(() => made.options!.onOpened());
    screen.getByRole("button", { name: "Seal it again" }).focus();

    view.rerender(<PackViewer packs={packs} index={1} way={-1} onTurn={vi.fn()} />);

    expect(stage.show).toHaveBeenLastCalledWith(packs, 1, -1);
    expect(screen.queryByRole("button", { name: "Seal it again" })).not.toBeInTheDocument();
    expect(press()).toHaveFocus();
  });

  it("does not take two slow presses for a double one", () => {
    const clock = vi.spyOn(Event.prototype, "timeStamp", "get").mockReturnValue(1000);
    render(<PackViewer packs={packs} index={0} way={1} onTurn={vi.fn()} />);
    fireEvent.click(press(), { detail: 1 });
    clock.mockReturnValue(2000);
    fireEvent.click(press(), { detail: 1 });
    expect(stage.rip).not.toHaveBeenCalled();
    clock.mockRestore();
  });

  it("turns on a swipe, and the click that ends it is not a press", () => {
    const onTurn = vi.fn();
    render(<PackViewer packs={packs} index={0} way={1} onTurn={onTurn} />);
    const swipe = (type: string, clientX: number) => fireEvent(press(), new MouseEvent(type, { bubbles: true, clientX }));
    swipe("pointerdown", 200);
    swipe("pointerup", 100);
    fireEvent.click(press(), { detail: 1 });
    expect(onTurn).toHaveBeenCalledWith(1);
    expect(stage.nudge).not.toHaveBeenCalled();

    // on touch no click follows, and the next key press must still count
    swipe("pointerdown", 100);
    swipe("pointerup", 200);
    fireEvent.click(press(), { detail: 0 });
    expect(onTurn).toHaveBeenLastCalledWith(-1);
    expect(stage.rip).toHaveBeenCalledTimes(1);
  });

  it("shows a picture of the pack where there is no WebGL", async () => {
    made.fails = true;
    render(<PackViewer packs={packs} index={0} way={1} onTurn={vi.fn()} />);

    await waitFor(() => expect(screen.getByTestId("picture of One")).toBeInTheDocument());
    expect(screen.queryByRole("button", { name: /sealed pack/ })).not.toBeInTheDocument();
  });
});
