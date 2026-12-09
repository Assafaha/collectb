import type { FrameSummary } from "./frameMeter";
import type { Pool } from "./packPrototype";

export type MotionMode = "system" | "reduce" | "full";

/** The text a person copies onto the R-12 board card after trying the prototype on a phone. */
export function describeResult(
  summary: FrameSummary | null,
  reducedMotion: boolean,
  mode: MotionMode,
  source: Pool["source"],
): string {
  const nav = typeof navigator === "undefined" ? undefined : (navigator as Navigator & { deviceMemory?: number });
  const win = typeof window === "undefined" ? undefined : window;
  return [
    "R-12 pack opening trial",
    `Device: ${nav?.userAgent ?? "unknown"}`,
    `Cores: ${nav?.hardwareConcurrency ?? "?"}, memory: ${nav?.deviceMemory ?? "?"} GB, pixel ratio: ${
      win ? Math.round(win.devicePixelRatio * 100) / 100 : "?"
    }, viewport: ${win ? `${win.innerWidth}x${win.innerHeight}` : "?"}`,
    `Motion: ${reducedMotion ? "reduced" : "full"} (setting: ${mode})`,
    "Approach: CSS transforms and opacity, no library",
    `Cards from: ${source}`,
    summary
      ? `Frames: ${summary.frames}, average ${summary.avgFps} fps, 95th percentile ${summary.p95Ms} ms, worst ${summary.worstMs} ms, slow (>33 ms) ${summary.slowFrames}`
      : "Frames: not measured",
  ].join("\n");
}
