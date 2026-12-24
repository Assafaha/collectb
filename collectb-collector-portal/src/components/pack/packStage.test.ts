import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { PublicPack } from "@/lib/packs";
import { PackStage } from "./packStage";

interface FakeModel {
  name: string;
  group: { visible: boolean };
  dispose: ReturnType<typeof vi.fn>;
}
const { models } = vi.hoisted(() => ({ models: [] as FakeModel[] }));

// jsdom has no WebGL: the renderer draws nothing, and a model is only where it stands
vi.mock("three", async (original) => ({
  ...(await original<typeof import("three")>()),
  WebGLRenderer: class {
    domElement = document.createElement("canvas");
    capabilities = { getMaxAnisotropy: () => 1 };
    setPixelRatio() {}
    setSize() {}
    render() {}
    dispose() {}
  },
  PMREMGenerator: class {
    fromScene = () => ({ texture: null });
    dispose() {}
  },
}));
vi.mock("./packModel", async () => {
  const { Group } = await import("three");
  return {
    PACK_FOOT: -0.9,
    SharedParts: class {
      dispose() {}
    },
    PackModel: class {
      group = new Group();
      name: string;
      seal = vi.fn();
      tear = vi.fn();
      throwStrip = vi.fn();
      open = vi.fn();
      dispose = vi.fn();
      constructor(pack: { name: string }) {
        this.name = pack.name;
        models.push(this as unknown as FakeModel);
      }
    },
  };
});

const packs = ["A", "B", "C", "D", "E", "F"].map((name) => ({ packId: name, name }) as PublicPack);

let now = 0;
let frame: FrameRequestCallback | undefined;
/** Lets time pass, drawing as the browser would. */
function pass(ms: number) {
  for (const end = now + ms; now < end; ) {
    now += 20;
    frame?.(now);
  }
}
const settle = () => new Promise((resolve) => setTimeout(resolve));
const visible = () => models.filter((model) => model.group.visible).map((model) => model.name);

describe("PackStage", () => {
  const events = { onLoading: vi.fn(), onReady: vi.fn(), onOpened: vi.fn() };
  let waiting: Map<string, () => void>;
  let stage: PackStage;

  /** A stage on which the packs named in `slow` are printed only when released. */
  function open(slow: string[] = [], calm = false) {
    waiting = new Map();
    stage = new PackStage(document.createElement("div"), {
      calm,
      ...events,
      artFor: ({ name }) =>
        slow.includes(name) ? new Promise((resolve) => waiting.set(name, () => resolve([]))) : Promise.resolve([]),
    });
  }

  beforeEach(() => {
    now = 0;
    models.length = 0;
    vi.spyOn(performance, "now").mockImplementation(() => now);
    vi.stubGlobal("requestAnimationFrame", (callback: FrameRequestCallback) => ((frame = callback), 1));
    vi.stubGlobal("cancelAnimationFrame", () => (frame = undefined));
    vi.stubGlobal("ResizeObserver", class {
      observe() {}
      disconnect() {}
    });
    const pen = { createRadialGradient: () => ({ addColorStop() {} }), fillRect() {} };
    vi.spyOn(HTMLCanvasElement.prototype, "getContext").mockReturnValue(pen as never);
  });
  afterEach(() => {
    stage.dispose();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    vi.clearAllMocks();
  });

  it("shows one pack, turns to the next and rips it", async () => {
    open();
    void stage.show(packs, 0, 1);
    await settle();
    expect(visible()).toEqual(["A"]);

    void stage.show(packs, 1, 1);
    await settle();
    pass(1000);
    expect(visible()).toEqual(["B"]);

    expect(stage.rip()).toBe(true);
    expect(stage.rip()).toBe(false);
    pass(6000);
    expect(events.onOpened).toHaveBeenCalledTimes(1);
  });

  it("never lets a rip of the old pack count for the new one", async () => {
    open(["B"]);
    void stage.show(packs, 0, 1);
    await settle();
    stage.rip();
    pass(1000);

    void stage.show(packs, 1, 1);
    expect(events.onLoading).toHaveBeenCalledTimes(2);
    expect(stage.rip()).toBe(false);
    pass(8000);
    expect(events.onOpened).not.toHaveBeenCalled();
    expect(visible()).toEqual([]);

    waiting.get("B")!();
    await settle();
    pass(1000);
    expect(visible()).toEqual(["B"]);
    expect(stage.rip()).toBe(true);
  });

  it("ends on the pack asked for last", async () => {
    open(["B"]);
    void stage.show(packs, 0, 1);
    await settle();
    void stage.show(packs, 1, 1);
    void stage.show(packs, 0, -1);
    await settle();
    waiting.get("B")!();
    await settle();
    pass(1000);
    expect(visible()).toEqual(["A"]);
  });

  it("keeps only the shown pack and its neighbours", async () => {
    open();
    for (const index of [0, 1, 2, 3]) {
      void stage.show(packs, index, 1);
      await settle();
      pass(1000);
    }
    const kept = models.filter((model) => model.dispose.mock.calls.length === 0).map((model) => model.name);
    expect(kept.sort()).toEqual(["C", "D", "E"]);
  });

  it("opens at once with reduced motion", async () => {
    open([], true);
    void stage.show(packs, 0, 1);
    await settle();
    stage.rip();
    expect(events.onOpened).toHaveBeenCalledTimes(1);
  });

  it("lets go of what is printed after it was closed", async () => {
    open(["A"]);
    void stage.show(packs, 0, 1);
    stage.dispose();
    waiting.get("A")!();
    await settle();
    expect(models).toEqual([]);
  });
});
