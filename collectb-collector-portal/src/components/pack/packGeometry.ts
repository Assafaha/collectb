import * as THREE from "three";

/**
 * The shape of a sealed foil booster: two sheets of film, crimped flat at the top and bottom with a serrated cut, and
 * filled out in between by the cards. It is worked out from one height function, so the front, the back, the strip that
 * tears off and the creases all meet exactly.
 */

export const PACK_WIDTH = 1;
export const PACK_HEIGHT = 1.78;
/** The flat, ridged seal at each end. */
export const SEAL = 0.1;
/** Where the pack tears: just below the top seal. */
export const TEAR_Y = PACK_HEIGHT / 2 - 0.175;

const HALF_W = PACK_WIDTH / 2;
const HALF_H = PACK_HEIGHT / 2;
const THICKNESS = 0.075; // half of it, at the fullest point
const TEETH = 48;
const COLS = TEETH * 2; // a column on every tooth and every notch
const TOOTH = 0.014;

const smooth = (from: number, to: number, value: number) => {
  const k = Math.min(1, Math.max(0, (value - from) / (to - from)));
  return k * k * (3 - 2 * k);
};

/** Distance inwards from the nearest seal; negative on the seal itself. */
const inside = (y: number) => Math.min(HALF_H - SEAL - y, y + HALF_H - SEAL);

/** How far the film stands off the middle of the pack. `seed` gives the two sides different creases. */
export function filmHeight(x: number, y: number, seed: number): number {
  const d = inside(y);
  const u = Math.min(1, Math.abs(x) / HALF_W);
  const across = Math.pow(1 - Math.pow(u, 3.4), 0.6);
  if (d <= 0) return 0.004 * across;
  const fill = Math.pow(smooth(0, 0.34, d), 0.8);
  // the crimp gathers the film, so creases run out of each seal and die away
  const gather = Math.exp(-d / 0.12) * smooth(0, 0.05, d);
  const creases =
    0.55 * Math.sin(x * 31 + seed * 2.1 + d * 5) +
    0.35 * Math.sin(x * 53 - seed * 1.3 - d * 9) +
    0.25 * Math.sin(x * 83 + seed * 4.7);
  // and a hand has held it: a few soft dents
  const dents =
    Math.sin(x * 5.1 + y * 3.7 + seed) * Math.sin(y * 4.3 - x * 2.2 + seed * 3) +
    0.5 * Math.sin(x * 11 - y * 7 + seed * 5);
  return Math.max(0, across * (0.004 + THICKNESS * fill + 0.013 * gather * creases + 0.0035 * fill * dents));
}

/** The filled middle draws the sides in, so the seals are the widest part. */
function drawnIn(x: number, y: number): number {
  return x * (1 - 0.035 * smooth(0, 0.3, inside(y)));
}

/** The ragged line of the tear, as a height. */
export function tearLine(x: number): number {
  const u = x + HALF_W;
  return TEAR_Y + 0.008 * Math.sin(u * 23 + 1.7) + 0.005 * Math.sin(u * 61 + 0.4) + 0.003 * Math.sin(u * 137 + 2.9);
}

/** Up on a tooth, down in a notch. */
const cut = (col: number) => (col % 2 ? TOOTH : 0);

type Side = 1 | -1;

export interface Sheet {
  geometry: THREE.BufferGeometry;
  /** x and y per vertex before the film was shaped. */
  flat: Float32Array;
  rest: Float32Array;
  restNormals: Float32Array;
}

interface SheetPlan {
  rows: number;
  bottom: (x: number, col: number) => number;
  top: (x: number, col: number) => number;
  /** 1 for the front, -1 for the back. */
  side: Side;
  /** Lifts the sheet off the film, for parts lying on it. */
  lift?: number;
  /** Only this much of the width, for the seam down the back. */
  from?: number;
  to?: number;
}

function sheet({ rows, bottom, top, side, lift = 0, from = -HALF_W, to = HALF_W }: SheetPlan): Sheet {
  const count = (COLS + 1) * (rows + 1);
  const flat = new Float32Array(count * 2);
  const position = new Float32Array(count * 3);
  const normal = new Float32Array(count * 3);
  const uv = new Float32Array(count * 2);
  const seed = side === 1 ? 1 : 2.6;
  const height = (x: number, y: number) => filmHeight(x, y, seed);
  const e = 0.002;
  const n = new THREE.Vector3();
  let i = 0;
  for (let row = 0; row <= rows; row++) {
    for (let col = 0; col <= COLS; col++, i++) {
      const x = from + ((to - from) * col) / COLS;
      const y0 = bottom(x, col);
      const y = y0 + ((top(x, col) - y0) * row) / rows;
      flat.set([x, y], i * 2);
      position.set([drawnIn(x, y), y, side * (height(x, y) + lift)], i * 3);
      // kept finite at the folded sides, where the film turns the corner
      const dx = THREE.MathUtils.clamp((height(x + e, y) - height(x - e, y)) / (2 * e), -3, 3);
      const dy = THREE.MathUtils.clamp((height(x, y + e) - height(x, y - e)) / (2 * e), -3, 3);
      n.set(-dx, -dy, side).normalize();
      normal.set([n.x, n.y, n.z], i * 3);
      // the back is printed to be read from behind
      uv.set([side === 1 ? x + 0.5 : 0.5 - x, (y + HALF_H) / PACK_HEIGHT], i * 2);
    }
  }
  const index: number[] = [];
  for (let row = 0; row < rows; row++) {
    for (let col = 0; col < COLS; col++) {
      const a = row * (COLS + 1) + col;
      const b = a + 1;
      const c = a + COLS + 1;
      const d = c + 1;
      if (side === 1) index.push(a, b, d, a, d, c);
      else index.push(a, d, b, a, c, d);
    }
  }
  const geometry = new THREE.BufferGeometry();
  geometry.setAttribute("position", new THREE.BufferAttribute(position, 3));
  geometry.setAttribute("normal", new THREE.BufferAttribute(normal, 3));
  geometry.setAttribute("uv", new THREE.BufferAttribute(uv, 2));
  geometry.setIndex(index);
  return { geometry, flat, rest: position.slice(), restNormals: normal.slice() };
}

const bottomCut = (_x: number, col: number) => -HALF_H + cut(col);
const topCut = (_x: number, col: number) => HALF_H - cut(col);
const FIN = { side: -1, lift: 0.007, from: -0.045, to: 0.06 } as const;

/** Everything below the tear. */
export const bodySheet = (side: Side) => sheet({ rows: 130, bottom: bottomCut, top: tearLine, side });

/** The strip above it. */
export const stripSheet = (side: Side) => sheet({ rows: 16, bottom: tearLine, top: topCut, side });

/** The film is joined down the back in a flat fin, which the tear cuts like the rest. */
export const bodyFin = () => sheet({ rows: 130, bottom: bottomCut, top: tearLine, ...FIN });
export const stripFin = () => sheet({ rows: 16, bottom: tearLine, top: topCut, ...FIN });

/** The pale fibre left along a tear. Its triangles run left to right, so it can be drawn as the tear travels. */
export const fibreSheet = (side: Side) =>
  sheet({ rows: 1, bottom: (x) => tearLine(x) - 0.004, top: (x) => tearLine(x) + 0.005, side, lift: 0.0015 });

/**
 * Rolls the torn part of the strip towards the viewer. `progress` is how far across the tear has come, 0 to 1. The
 * film keeps its thickness, and its normals turn with it.
 */
export function peel({ geometry, rest, restNormals }: Sheet, progress: number): void {
  const position = geometry.attributes.position as THREE.BufferAttribute;
  const normal = geometry.attributes.normal as THREE.BufferAttribute;
  const front = -HALF_W + progress * PACK_WIDTH * 1.05;
  const curl = 1.9;
  for (let i = 0; i < position.count; i++) {
    const x = rest[i * 3];
    const y = rest[i * 3 + 1];
    const z = rest[i * 3 + 2];
    const torn = Math.max(0, front - x);
    const sin = Math.sin(curl * torn);
    const cos = Math.cos(curl * torn);
    if (torn > 0) {
      position.setXYZ(i, front - sin / curl + z * sin, y + 0.28 * torn * torn, (1 - cos) / curl + z * cos);
    } else position.setXYZ(i, x, y, z);
    const nx = restNormals[i * 3];
    const nz = restNormals[i * 3 + 2];
    normal.setXYZ(i, nx * cos + nz * sin, restNormals[i * 3 + 1], nz * cos - nx * sin);
  }
  position.needsUpdate = true;
  normal.needsUpdate = true;
}

/** Spreads the mouth of the torn pack so the cards can come out. */
export function openMouth({ geometry, flat, rest }: Sheet, side: Side, open: number): void {
  const position = geometry.attributes.position as THREE.BufferAttribute;
  for (let i = 0; i < position.count; i++) {
    const below = Math.max(0, TEAR_Y - flat[i * 2 + 1]);
    const u = Math.min(1, Math.abs(flat[i * 2]) / HALF_W);
    const spread = 0.075 * open * (1 - Math.pow(u, 4)) * Math.exp(-below / 0.16);
    position.setZ(i, rest[i * 3 + 2] + side * spread);
  }
  position.needsUpdate = true;
}
