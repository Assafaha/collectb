/**
 * R-12 prototype: measures how smooth an animation was, so a phone trial leaves numbers and not only an impression.
 * It records the time between animation frames while running; a dropped frame shows up as a long interval.
 */

export interface FrameSummary {
  frames: number;
  /** Average frames per second over the measured time. */
  avgFps: number;
  /** The frame time that 95% of frames beat, in ms (a 60 Hz screen is 16.7). */
  p95Ms: number;
  worstMs: number;
  /** Frames that took longer than 33 ms, i.e. were visibly choppy (below 30 fps). */
  slowFrames: number;
}

const SLOW_FRAME_MS = 33;

export function summarizeFrames(intervalsMs: readonly number[]): FrameSummary | null {
  if (intervalsMs.length === 0) return null;
  const sorted = [...intervalsMs].sort((a, b) => a - b);
  const total = intervalsMs.reduce((sum, ms) => sum + ms, 0);
  return {
    frames: intervalsMs.length,
    avgFps: Math.round((intervalsMs.length / total) * 1000),
    p95Ms: Math.round(sorted[Math.min(sorted.length - 1, Math.ceil(sorted.length * 0.95) - 1)] * 10) / 10,
    worstMs: Math.round(sorted[sorted.length - 1] * 10) / 10,
    slowFrames: intervalsMs.filter((ms) => ms > SLOW_FRAME_MS).length,
  };
}

export interface FrameMeter {
  stop(): FrameSummary | null;
}

/** Starts recording frame intervals; call `stop()` for the summary. Does nothing where there is no animation loop. */
export function startFrameMeter(): FrameMeter {
  const intervals: number[] = [];
  let last: number | null = null;
  let handle = 0;
  const canMeasure = typeof requestAnimationFrame === "function";

  const tick = (now: number) => {
    if (last !== null) intervals.push(now - last);
    last = now;
    handle = requestAnimationFrame(tick);
  };
  if (canMeasure) handle = requestAnimationFrame(tick);

  return {
    stop() {
      if (canMeasure) cancelAnimationFrame(handle);
      return summarizeFrames(intervals);
    },
  };
}
