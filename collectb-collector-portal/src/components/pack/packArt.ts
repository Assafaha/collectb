import { cardsLabel, formatOdds, type PublicPack } from "@/lib/packs";

/**
 * What is printed on a pack, drawn on canvases: the ink, and a second map that says where the film is bare foil,
 * holographic or matte. Everything is our own drawing; the only pictures are the brand's published artwork.
 */

const W = 1024;
const H = Math.round(W * 1.78);
const SEAL_PX = Math.round(H * (0.1 / 1.78));

export interface Palette {
  dark: string;
  mid: string;
  bright: string;
  accent: string;
}

const PALETTES: readonly Palette[] = [
  { dark: "#0a1c5c", mid: "#1f5be0", bright: "#5fd4ff", accent: "#ffd447" },
  { dark: "#5a0713", mid: "#d8202f", bright: "#ff9a3c", accent: "#ffe27a" },
  { dark: "#06382f", mid: "#0e9a6c", bright: "#b4f25a", accent: "#fff07a" },
  { dark: "#2a0a5e", mid: "#7a2be0", bright: "#ff6ad5", accent: "#7df3ff" },
  { dark: "#0d0f16", mid: "#3a4150", bright: "#d9b45a", accent: "#ffe9a8" },
  { dark: "#5b1d02", mid: "#f07a0c", bright: "#ffe05a", accent: "#ffffff" },
];

export type Pattern = "rays" | "shards" | "speed";
const PATTERNS: readonly Pattern[] = ["rays", "shards", "speed"];

function hash(text: string): number {
  let value = 2166136261;
  for (const char of text) value = Math.imul(value ^ char.charCodeAt(0), 16777619) >>> 0;
  return value;
}

/** A pack looks the same every time; different packs mostly do not look alike. */
export function designOf(packId: string): { palette: Palette; pattern: Pattern; seed: number } {
  const seed = hash(packId);
  return { seed, palette: PALETTES[seed % PALETTES.length], pattern: PATTERNS[Math.floor(seed / 7) % PATTERNS.length] };
}

/** Breaks a name into at most three lines of similar length. */
export function titleLines(name: string): string[] {
  const words = name.trim().toUpperCase().split(/\s+/);
  const wanted = Math.min(3, words.length, Math.ceil(name.trim().length / 11));
  const target = Math.ceil(words.join(" ").length / wanted);
  const lines: string[] = [];
  for (const word of words) {
    const last = lines.at(-1);
    if (last !== undefined && (last.length + word.length + 1 <= target + 2 || lines.length === wanted)) {
      lines[lines.length - 1] = `${last} ${word}`;
    } else lines.push(word);
  }
  return lines;
}

/** Repeatable random numbers, so a pack is drawn the same way each time. */
function random(seed: number) {
  let state = seed;
  return () => {
    state = (Math.imul(state, 1664525) + 1013904223) >>> 0;
    return state / 4294967296;
  };
}

type Pen = CanvasRenderingContext2D;

function canvas(width: number, height: number): [HTMLCanvasElement, Pen] {
  const element = document.createElement("canvas");
  element.width = width;
  element.height = height;
  return [element, element.getContext("2d")!];
}

/** Colour channels of the finish map: red holographic, green rough, blue metallic. */
const finish = (holo: number, rough: number, metal: number) =>
  `rgb(${Math.round(holo * 255)},${Math.round(rough * 255)},${Math.round(metal * 255)})`;
const FOIL = finish(0.55, 0.3, 0.95);
const HOLO = finish(1, 0.2, 1);
const INK = finish(0, 0.42, 0.2);
const SEAL_FINISH = finish(0.35, 0.34, 1);

export interface PrintedSide {
  ink: HTMLCanvasElement;
  finish: HTMLCanvasElement;
}

/** Draws the same shape as ink and as finish. */
function both(ink: Pen, map: Pen, inkStyle: string | CanvasGradient, finishStyle: string, draw: (g: Pen) => void) {
  ink.fillStyle = ink.strokeStyle = inkStyle;
  map.fillStyle = map.strokeStyle = finishStyle;
  draw(ink);
  draw(map);
}

function polygon(g: Pen, points: readonly (readonly [number, number])[]) {
  g.beginPath();
  points.forEach(([x, y], i) => (i ? g.lineTo(x, y) : g.moveTo(x, y)));
  g.closePath();
}

function background(ink: Pen, map: Pen, { dark, mid, bright }: Palette, pattern: Pattern, seed: number, plain: boolean) {
  const cx = W / 2;
  const cy = H * 0.57;
  const rnd = random(seed);
  const base = ink.createRadialGradient(cx, cy, 40, cx, cy, H * 0.62);
  base.addColorStop(0, plain ? mid : bright);
  base.addColorStop(0.34, mid);
  base.addColorStop(1, dark);
  both(ink, map, base, FOIL, (g) => g.fillRect(0, 0, W, H));
  if (plain) return;

  const facet = (light: boolean, points: [number, number][]) =>
    both(ink, map, light ? "rgba(255,255,255,0.2)" : "rgba(0,0,10,0.22)", light ? HOLO : FOIL, (g) => {
      polygon(g, points);
      g.fill();
    });
  if (pattern === "rays") {
    for (let i = 0; i < 44; i++) {
      const angle = (i / 44) * Math.PI * 2 + rnd() * 0.05;
      const width = 0.025 + rnd() * 0.045;
      facet(i % 2 === 1, [
        [cx, cy],
        [cx + Math.cos(angle - width) * H, cy + Math.sin(angle - width) * H],
        [cx + Math.cos(angle + width) * H, cy + Math.sin(angle + width) * H],
      ]);
    }
  } else if (pattern === "shards") {
    for (let i = 0; i < 90; i++) {
      const angle = rnd() * Math.PI * 2;
      const far = 240 + rnd() * 900;
      const size = 30 + far * 0.16 * rnd();
      const corner = (): [number, number] => [
        cx + Math.cos(angle) * far * 0.7 + (rnd() - 0.5) * size * 2.4,
        cy + Math.sin(angle) * far + (rnd() - 0.5) * size * 3.4,
      ];
      facet(rnd() > 0.45, [corner(), corner(), corner()]);
    }
  } else {
    for (let i = 0; i < 70; i++) {
      const y = rnd() * H * 1.5 - H * 0.1;
      const thick = 3 + rnd() * rnd() * 46;
      const rise = W * 0.52;
      facet(i % 3 > 0, [
        [-20, y],
        [W + 20, y - rise],
        [W + 20, y - rise + thick * 0.4],
        [-20, y + thick],
      ]);
    }
  }
  // printed dots thinning out from the lower corner
  ink.fillStyle = "rgba(255,255,255,0.16)";
  for (let row = 0; row < 38; row++) {
    for (let col = 0; col < 38; col++) {
      const radius = 9 - (row + col) * 0.24;
      if (radius <= 0.6) break;
      ink.beginPath();
      ink.arc(col * 26 + (row % 2) * 13, H - SEAL_PX - row * 23, radius, 0, 7);
      ink.fill();
    }
  }
}

function seals(ink: Pen, map: Pen, { dark, accent }: Palette) {
  for (const y of [0, H - SEAL_PX]) {
    both(ink, map, dark, SEAL_FINISH, (g) => g.fillRect(0, y, W, SEAL_PX));
    ink.fillStyle = "rgba(255,255,255,0.32)";
    ink.fillRect(0, y, W, SEAL_PX);
    both(ink, map, accent, HOLO, (g) => g.fillRect(0, y === 0 ? SEAL_PX : y - 7, W, 7));
  }
}

const DISPLAY = `"Arial Black", "Helvetica Neue", Roboto, system-ui, sans-serif`;
const TEXT = `system-ui, "Segoe UI", Roboto, sans-serif`;

function title(ink: Pen, map: Pen, name: string, { dark, accent }: Palette) {
  const lines = titleLines(name);
  // one size for the whole name, as large as its longest line allows
  let size = [210, 176, 136][lines.length - 1];
  const setFont = () => (ink.font = map.font = `italic 900 ${size}px ${DISPLAY}`);
  for (const g of [ink, map]) {
    g.save();
    g.translate(W / 2, 474);
    g.rotate(-0.055);
    g.textAlign = "center";
    g.textBaseline = "middle";
    g.lineJoin = "round";
  }
  setFont();
  while (size > 40 && Math.max(...lines.map((text) => ink.measureText(text).width)) > W * 0.8) {
    size -= 4;
    setFont();
  }
  const outline = (width: number) => (ink.lineWidth = map.lineWidth = width);
  lines.forEach((text, i) => {
    const y = (i - (lines.length - 1) / 2) * size * 0.98;
    outline(size * 0.2);
    both(ink, map, dark, INK, (g) => {
      // stacked copies give the letters a side
      for (let depth = 16; depth >= 0; depth -= 2) g.strokeText(text, depth * 0.5, y + depth);
    });
    outline(size * 0.085);
    both(ink, map, "#ffffff", finish(0.2, 0.25, 0.7), (g) => g.strokeText(text, 0, y));
    const fill = ink.createLinearGradient(0, y - size / 2, 0, y + size / 2);
    fill.addColorStop(0.1, "#ffffff");
    fill.addColorStop(0.5, accent);
    fill.addColorStop(0.52, "#e8890c");
    fill.addColorStop(0.95, accent);
    both(ink, map, fill, finish(0.45, 0.22, 0.8), (g) => g.fillText(text, 0, y));
  });
  ink.restore();
  map.restore();
}

/** Up to three published cards, fanned, the first on top. Whole cards, so any artwork survives. */
function cardFan(ink: Pen, map: Pen, art: readonly HTMLImageElement[]) {
  const places = art.length === 2 ? [0.6, -0.8] : [0, -1, 1];
  art.slice(0, 3).map((picture, i) => ({ picture, at: places[i], main: i === 0 })).reverse().forEach(({ picture, at, main }) => {
    const width = main ? 540 : 450;
    const ratio = Math.min(1.5, Math.max(0.8, picture.naturalHeight / picture.naturalWidth));
    const height = width * ratio;
    for (const g of [ink, map]) {
      g.save();
      g.translate(W / 2 + at * 205, main ? 1090 : 1124);
      g.rotate(at * 0.2 - (main ? 0.035 : 0));
      g.beginPath();
      g.roundRect(-width / 2, -height / 2, width, height, 24);
    }
    ink.shadowColor = "rgba(0,0,0,0.65)";
    ink.shadowBlur = 50;
    ink.shadowOffsetY = 18;
    both(ink, map, "#111111", finish(0.12, 0.34, 0.25), (g) => g.fill());
    ink.shadowColor = "transparent";
    ink.clip();
    // cover the frame, keeping the middle
    const scale = Math.max(width / picture.naturalWidth, height / picture.naturalHeight);
    const w = picture.naturalWidth * scale;
    const h = picture.naturalHeight * scale;
    ink.drawImage(picture, -w / 2, -h / 2, w, h);
    ink.restore();
    map.restore();
  });
}

/** A cut stone, for a set whose artwork cannot be shown. */
function emblem(ink: Pen, map: Pen, { dark, mid, bright, accent }: Palette) {
  const cx = W / 2;
  const cy = 1090;
  const ring = (radius: number) =>
    Array.from({ length: 8 }, (_, i): [number, number] => {
      const angle = ((i + 0.5) / 8) * Math.PI * 2;
      return [cx + Math.cos(angle) * radius * 0.86, cy + Math.sin(angle) * radius];
    });
  const outer = ring(330);
  const inner = ring(170);
  ink.lineWidth = map.lineWidth = 46;
  ink.lineJoin = map.lineJoin = "round";
  both(ink, map, dark, INK, (g) => {
    polygon(g, outer);
    g.stroke();
  });
  [bright, mid, dark, mid, bright, accent, "#ffffff", accent].forEach((shade, i) => {
    const next = (i + 1) % 8;
    both(ink, map, shade, finish(0.9, 0.12, 0.95), (g) => {
      polygon(g, [outer[i], outer[next], inner[next], inner[i]]);
      g.fill();
    });
  });
  const face = ink.createLinearGradient(cx - 150, cy - 170, cx + 150, cy + 170);
  face.addColorStop(0, "#ffffff");
  face.addColorStop(0.45, bright);
  face.addColorStop(1, mid);
  both(ink, map, face, HOLO, (g) => {
    polygon(g, inner);
    g.fill();
  });
}

/** One centred line of text, shrunk to fit. */
function line(g: Pen, text: string, y: number, size: number, weight: number, width = W * 0.8) {
  g.textAlign = "center";
  g.textBaseline = "middle";
  do {
    g.font = `${weight} ${size}px ${TEXT}`;
    size -= 2;
  } while (size > 16 && g.measureText(text).width > width);
  g.fillText(text, W / 2, y, width);
}

export type PrintedPack = Pick<PublicPack, "packId" | "name" | "brandName" | "collectionName" | "cardCount" | "slots">;

export function printFront(pack: PrintedPack, art: readonly HTMLImageElement[]): PrintedSide {
  const [inkCanvas, ink] = canvas(W, H);
  const [finishCanvas, map] = canvas(W, H);
  const { palette, pattern, seed } = designOf(pack.packId);
  background(ink, map, palette, pattern, seed, false);
  if (art.length > 0) cardFan(ink, map, art);
  else emblem(ink, map, palette);

  // the maker's name on a dark plate
  both(ink, map, palette.dark, INK, (g) => {
    g.beginPath();
    g.roundRect(W / 2 - 300, 194, 600, 66, 33);
    g.fill();
  });
  both(ink, map, "#ffffff", finish(0.1, 0.3, 0.5), (g) => line(g, pack.brandName.toUpperCase(), 228, 38, 800, 540));
  title(ink, map, pack.name, palette);

  // the band along the bottom
  both(ink, map, palette.dark, INK, (g) => {
    polygon(g, [[0, 1520], [W, 1465], [W, H], [0, H]]);
    g.fill();
  });
  both(ink, map, palette.accent, HOLO, (g) => {
    polygon(g, [[0, 1520], [W, 1465], [W, 1479], [0, 1534]]);
    g.fill();
  });
  both(ink, map, "#ffffff", INK, (g) => line(g, pack.collectionName, 1590, 54, 800));
  both(ink, map, palette.accent, finish(0.2, 0.3, 0.7), (g) => line(g, cardsLabel(pack.cardCount).toUpperCase(), 1652, 38, 800));
  seals(ink, map, palette);
  return { ink: inkCanvas, finish: finishCanvas };
}

/** Wraps text into a column and returns where the next line would start. */
function column(g: Pen, text: string, x: number, y: number, size: number, weight: number) {
  const width = 300;
  g.textAlign = "left";
  g.textBaseline = "top";
  g.font = `${weight} ${size}px ${TEXT}`;
  let row = "";
  for (const word of text.split(" ")) {
    const longer = row ? `${row} ${word}` : word;
    if (row && g.measureText(longer).width > width) {
      g.fillText(row, x, y, width);
      y += size * 1.35;
      row = word;
    } else row = longer;
  }
  g.fillText(row, x, y, width);
  return y + size * 1.35;
}

export function printBack(pack: PrintedPack): PrintedSide {
  const [inkCanvas, ink] = canvas(W, H);
  const [finishCanvas, map] = canvas(W, H);
  const { palette, pattern, seed } = designOf(pack.packId);
  background(ink, map, palette, pattern, seed, true);
  // two panels, either side of the seam
  const left = 90;
  const right = W / 2 + 75;
  both(ink, map, "rgba(0,0,0,0.42)", INK, (g) => {
    for (const x of [left, right]) {
      g.beginPath();
      g.roundRect(x, 520, W / 2 - 165, 860, 30);
      g.fill();
    }
  });
  ink.fillStyle = palette.accent;
  let y = column(ink, pack.collectionName, left + 24, 560, 40, 800);
  ink.fillStyle = "#ffffff";
  y = column(ink, pack.brandName, left + 24, y + 16, 30, 600);
  column(ink, `${cardsLabel(pack.cardCount)} per pack. No card appears twice in one pack.`, left + 24, y + 24, 28, 400);
  ink.fillStyle = palette.accent;
  y = column(ink, "Odds", right + 24, 560, 40, 800);
  ink.fillStyle = "#ffffff";
  for (const slot of pack.slots) {
    const text = `${slot.cards} × ${slot.odds.map((o) => `${o.rarity} ${formatOdds(o.weightBp)}`).join(", ")}`;
    // the panel holds about this much; the page beside the pack always lists every slot
    if (y > 1200) break;
    y = column(ink, text, right + 24, y + 12, 26, 500);
  }
  ink.fillStyle = "rgba(255,255,255,0.85)";
  line(ink, "COLLECTB", 330, 84, 900);
  line(ink, "AUTHENTICATED DIGITAL COLLECTIBLES", 400, 28, 600);
  seals(ink, map, palette);
  return { ink: inkCanvas, finish: finishCanvas };
}

/** The back of every card: what is seen before a card is turned. */
export function printCardBack(): HTMLCanvasElement {
  const [element, g] = canvas(512, 715);
  g.beginPath();
  g.roundRect(0, 0, 512, 715, 26);
  g.clip();
  g.fillStyle = "#f5f2e8";
  g.fillRect(0, 0, 512, 715);
  g.beginPath();
  g.roundRect(20, 20, 472, 675, 16);
  g.clip();
  const base = g.createRadialGradient(256, 357, 30, 256, 357, 430);
  base.addColorStop(0, "#3b6be0");
  base.addColorStop(1, "#0b1440");
  g.fillStyle = base;
  g.fillRect(0, 0, 512, 715);
  g.strokeStyle = "rgba(255,255,255,0.12)";
  g.lineWidth = 3;
  for (let radius = 130; radius < 460; radius += 26) {
    g.beginPath();
    g.ellipse(256, 357, radius * 0.72, radius, 0.5, 0, 7);
    g.stroke();
  }
  g.fillStyle = "#f5b942";
  g.beginPath();
  g.arc(256, 357, 104, 0, 7);
  g.fill();
  g.fillStyle = "#0b1440";
  g.textAlign = "center";
  g.textBaseline = "middle";
  g.font = `900 140px ${DISPLAY}`;
  g.fillText("C", 256, 364);
  return element;
}

/**
 * Fine relief of the film as a normal map, shared by every pack: tight ridges across both seals, and the small
 * creases foil picks up everywhere else.
 */
export function reliefMap(): HTMLCanvasElement {
  const w = 512;
  const h = 912;
  const lattice = Float32Array.from({ length: 65536 }, random(77));
  const at = (i: number, j: number) => lattice[((j & 255) << 8) | (i & 255)];
  const noise = (x: number, y: number) => {
    const i = Math.floor(x);
    const j = Math.floor(y);
    const fx = x - i;
    const fy = y - j;
    const sx = fx * fx * (3 - 2 * fx);
    const sy = fy * fy * (3 - 2 * fy);
    const a = at(i, j) + (at(i + 1, j) - at(i, j)) * sx;
    const b = at(i, j + 1) + (at(i + 1, j + 1) - at(i, j + 1)) * sx;
    return a + (b - a) * sy;
  };
  // folded noise makes sharp lines, like creases, instead of bumps
  const crease = (x: number, y: number) => Math.pow(1 - Math.abs(noise(x, y) * 2 - 1), 5);
  const seal = 0.1 / 1.78;
  const relief = new Float32Array(w * h);
  for (let j = 0; j < h; j++) {
    const edge = Math.min(j / h, 1 - j / h);
    // stretched along the pack near the seals, where the film is gathered
    const near = Math.exp(-(edge - seal) / 0.07);
    for (let i = 0; i < w; i++) {
      relief[j * w + i] =
        edge < seal
          ? 1.6 * Math.sin((i / w) * Math.PI * 2 * 64)
          : crease(i / 120 + j / 95, j / 420 - i / 300) * 0.9 +
            crease(i / 60 - j / 80 + 40, j / 260 + i / 400 + 9) * 0.6 +
            crease(i / 15 + 90, j / 130) * 2.2 * near +
            noise(i / 3, j / 3) * 0.12;
    }
  }
  const [element, g] = canvas(w, h);
  const image = g.createImageData(w, h);
  for (let j = 0; j < h; j++) {
    for (let i = 0; i < w; i++) {
      const here = j * w + i;
      const dx = relief[j * w + Math.min(w - 1, i + 1)] - relief[j * w + Math.max(0, i - 1)];
      const dy = relief[Math.min(h - 1, j + 1) * w + i] - relief[Math.max(0, j - 1) * w + i];
      const length = Math.hypot(dx, dy, 1.6);
      image.data[here * 4] = 128 - (dx / length) * 127;
      image.data[here * 4 + 1] = 128 + (dy / length) * 127;
      image.data[here * 4 + 2] = 128 + (1.6 / length) * 127;
      image.data[here * 4 + 3] = 255;
    }
  }
  g.putImageData(image, 0, 0);
  return element;
}
