"use client";

import { useEffect, useRef } from "react";
import * as THREE from "three";
import { RoomEnvironment } from "three/examples/jsm/environments/RoomEnvironment.js";

/**
 * R-12 prototype, Three.js variant: a foil booster pack in WebGL. Idle it sways; once `opening` is true it spins a
 * few turns, the top strip rips off, and the pack fades out, then `onDone` is called. THROWAWAY, like the page.
 */

const W = 1;
const H = 1.4;
const D = 0.09;
const STRIP = 0.15; // fraction of the height that tears off
const SPIN_MS = 2400;
const TEAR_MS = 1300; // the strip tears across
const STRIP_FLY_MS = 550;
const FADE_MS = 600;
const TURNS = 3;

export interface PackSceneProps {
  title: string;
  heroUrl?: string;
  opening: boolean;
  /** Reduced motion: no swirling, shooting stars or sway. */
  calm?: boolean;
  onDone: () => void;
}

const ease = (k: number) => (k < 0.5 ? 4 * k * k * k : 1 - Math.pow(-2 * k + 2, 3) / 2);
const clamp01 = (k: number) => Math.min(1, Math.max(0, k));

/** Draws one face of the pack. `art` is the featured card's image, when it could be loaded. */
function drawFace(title: string, art: HTMLImageElement | null, withPrint: boolean) {
  const canvas = document.createElement("canvas");
  canvas.width = 512;
  canvas.height = 717;
  const g = canvas.getContext("2d")!;
  const { width: w, height: h } = canvas;

  const base = g.createLinearGradient(0, 0, w * 0.4, h);
  base.addColorStop(0, "#1d3380");
  base.addColorStop(0.36, "#3b5fd0");
  base.addColorStop(0.68, "#172766");
  base.addColorStop(1, "#101a47");
  g.fillStyle = base;
  g.fillRect(0, 0, w, h);

  // crinkled foil: soft diagonal bands and grain
  for (let x = -h; x < w; x += 26) {
    g.fillStyle = Math.floor(x / 26) % 2 ? "rgba(255,255,255,0.07)" : "rgba(0,0,0,0.09)";
    g.beginPath();
    g.moveTo(x, 0);
    g.lineTo(x + 14, 0);
    g.lineTo(x + 14 + h * 0.18, h);
    g.lineTo(x + h * 0.18, h);
    g.fill();
  }
  for (let i = 0; i < 4000; i++) {
    g.fillStyle = `rgba(255,255,255,${Math.random() * 0.1})`;
    g.fillRect(Math.random() * w, Math.random() * h, 1.5, 1.5);
  }

  // crimped top and bottom
  for (const y of [0, h - 34]) {
    for (let x = 0; x < w; x += 6) {
      g.fillStyle = (x / 6) % 2 ? "rgba(255,255,255,0.55)" : "rgba(0,0,0,0.35)";
      g.fillRect(x, y, 3, 34);
    }
  }

  if (!withPrint) return canvas;

  g.textAlign = "center";
  g.font = "800 30px system-ui, sans-serif";
  const gold = g.createLinearGradient(0, 120, 0, 150);
  gold.addColorStop(0, "#fff6cf");
  gold.addColorStop(1, "#e0a92e");
  g.fillStyle = gold;
  g.fillText("C O L L E C T B", w / 2, 150);

  // the window onto the featured card
  const wx = 46;
  const wy = 175;
  const ww = w - 92;
  const wh = 250;
  g.save();
  g.beginPath();
  g.roundRect(wx, wy, ww, wh, 16);
  g.clip();
  g.fillStyle = "#0b1230";
  g.fillRect(wx, wy, ww, wh);
  if (art) {
    // enlarge the card scan so only its illustration shows
    const iw = ww * 1.5;
    const ih = iw * (art.naturalHeight / art.naturalWidth);
    g.drawImage(art, wx - ww * 0.25, wy - wh * 0.6, iw, ih);
  } else {
    g.fillStyle = "#f2cd6b";
    g.font = "700 120px Georgia, serif";
    g.fillText("C", w / 2, wy + wh / 2 + 42);
  }
  g.restore();
  g.lineWidth = 7;
  g.strokeStyle = "#f2cd6b";
  g.beginPath();
  g.roundRect(wx, wy, ww, wh, 16);
  g.stroke();

  g.fillStyle = "#fff";
  g.font = "600 40px system-ui, sans-serif";
  g.shadowColor = "rgba(0,0,0,0.6)";
  g.shadowBlur = 8;
  g.fillText(title.toUpperCase(), w / 2, 490, w - 70);
  g.shadowBlur = 0;

  g.fillStyle = "#f6d77e";
  g.beginPath();
  g.roundRect(w / 2 - 70, 525, 140, 42, 21);
  g.fill();
  g.fillStyle = "#3a2706";
  g.font = "700 26px system-ui, sans-serif";
  g.fillText("5 cards", w / 2, 554);

  g.fillStyle = "rgba(255,255,255,0.7)";
  g.font = "500 17px system-ui, sans-serif";
  g.fillText("AUTHENTICATED DIGITAL COLLECTIBLES", w / 2, 640);
  return canvas;
}

function loadImage(url: string): Promise<HTMLImageElement | null> {
  return new Promise((resolve) => {
    const image = new Image();
    // WebGL may only use an image served with CORS headers; without them the art is left out
    image.crossOrigin = "anonymous";
    image.onload = () => resolve(image);
    image.onerror = () => resolve(null);
    image.src = url;
  });
}

// ---- the torn edge: one jagged line shared by the pack below it and the strip above it ----

const JAG = 0.014; // how far the torn edge wanders, as a fraction of the height
const MARGIN = 0.02; // how far each piece extends past the straight line so the two overlap on the jag
const COLS = 64; // the strip is cut into columns so it can bend

/** Height of the torn edge at fraction `u` across (0 to 1), as an offset from the straight line: deterministic. */
function jag(u: number) {
  return (
    0.55 * Math.sin(u * 61.3 + 1.7) + 0.3 * Math.sin(u * 137.1 + 0.4) + 0.15 * Math.sin(u * 311.7 + 2.9)
  );
}

/** Copy of `full` that keeps only the part below (`below`) or above the torn edge, with a bright fibre along the edge. */
function cutAlongTear(full: HTMLCanvasElement, below: boolean) {
  const { width: w, height: h } = full;
  const out = document.createElement("canvas");
  out.width = w;
  out.height = h;
  const g = out.getContext("2d")!;
  const edge: [number, number][] = [];
  for (let x = 0; x <= w; x += 4) edge.push([x, (STRIP + jag(x / w) * JAG) * h]);

  g.save();
  g.beginPath();
  if (below) {
    g.moveTo(0, h);
    edge.forEach(([x, y]) => g.lineTo(x, y));
    g.lineTo(w, h);
  } else {
    g.moveTo(0, 0);
    edge.forEach(([x, y]) => g.lineTo(x, y));
    g.lineTo(w, 0);
  }
  g.closePath();
  g.clip();
  g.drawImage(full, 0, 0);
  g.restore();

  g.beginPath();
  edge.forEach(([x, y], i) => (i ? g.lineTo(x, y) : g.moveTo(x, y)));
  g.lineWidth = 3;
  g.strokeStyle = "rgba(255,255,255,0.9)";
  g.stroke();
  return out;
}

/** A soft round dot, for sparkles and glows. */
function radialCanvas() {
  const c = document.createElement("canvas");
  c.width = c.height = 64;
  const g = c.getContext("2d")!;
  const grad = g.createRadialGradient(32, 32, 0, 32, 32, 32);
  grad.addColorStop(0, "rgba(255,255,255,1)");
  grad.addColorStop(0.25, "rgba(255,255,255,0.55)");
  grad.addColorStop(1, "rgba(255,255,255,0)");
  g.fillStyle = grad;
  g.fillRect(0, 0, 64, 64);
  return c;
}

/** A shooting star: a tail that fades to nothing behind a bright head on the right. */
function streakCanvas() {
  const c = document.createElement("canvas");
  c.width = 256;
  c.height = 16;
  const g = c.getContext("2d")!;
  const grad = g.createLinearGradient(0, 0, 256, 0);
  grad.addColorStop(0, "rgba(255,255,255,0)");
  grad.addColorStop(0.8, "rgba(255,240,200,0.75)");
  grad.addColorStop(1, "rgba(255,255,255,1)");
  g.fillStyle = grad;
  g.beginPath();
  g.moveTo(0, 8);
  g.lineTo(240, 2);
  g.lineTo(256, 8);
  g.lineTo(240, 14);
  g.closePath();
  g.fill();
  return c;
}

function foilTexture(canvas: HTMLCanvasElement) {
  const t = new THREE.CanvasTexture(canvas);
  t.colorSpace = THREE.SRGBColorSpace;
  t.anisotropy = 4;
  return t;
}

/** Part of the foil texture (v0 at the bottom to v1 at the top) mapped onto a geometry's uv. */
function remapV(geometry: THREE.BufferGeometry, v0: number, v1: number, from = 0, to?: number) {
  const uv = geometry.attributes.uv;
  for (let i = from; i < (to ?? uv.count); i++) uv.setY(i, v0 + uv.getY(i) * (v1 - v0));
}

export default function PackScene({ title, heroUrl, opening, calm = false, onDone }: PackSceneProps) {
  const host = useRef<HTMLDivElement>(null);
  const openingRef = useRef(opening);
  const onDoneRef = useRef(onDone);
  const calmRef = useRef(calm);
  const startedAt = useRef<number | null>(null);

  useEffect(() => {
    openingRef.current = opening;
    onDoneRef.current = onDone;
    calmRef.current = calm;
  });

  useEffect(() => {
    const el = host.current;
    if (!el) return;
    let disposed = false;
    let raf = 0;
    const disposables: { dispose: () => void }[] = [];
    const track = <T extends { dispose: () => void }>(item: T) => {
      disposables.push(item);
      return item;
    };

    const renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
    renderer.toneMapping = THREE.ACESFilmicToneMapping;
    el.appendChild(renderer.domElement);
    renderer.domElement.style.display = "block";
    renderer.domElement.style.touchAction = "pan-y";

    const scene = new THREE.Scene();
    const pmrem = new THREE.PMREMGenerator(renderer);
    scene.environment = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;
    const camera = new THREE.PerspectiveCamera(32, 1, 0.1, 50);
    camera.position.set(0, 0, 4.1);

    const key = new THREE.DirectionalLight(0xffffff, 1.6);
    key.position.set(2, 3, 4);
    scene.add(key);
    const flash = new THREE.PointLight(0xffd27a, 0, 8);
    flash.position.set(0, H / 2 - 0.1, 0.6);
    scene.add(flash);

    const pack = new THREE.Group();
    scene.add(pack);

    function resize() {
      const width = el!.clientWidth;
      const height = Math.round(width * 1.15);
      renderer.setSize(width, height, false);
      renderer.domElement.style.width = `${width}px`;
      renderer.domElement.style.height = `${height}px`;
      camera.aspect = width / height;
      // keep the pack the same share of the width however wide the canvas is
      camera.position.z = 2.6 / (2 * Math.tan(THREE.MathUtils.degToRad(16)) * camera.aspect);
      camera.updateProjectionMatrix();
    }
    resize();
    const observer = new ResizeObserver(resize);
    observer.observe(el);

    // ---- the backdrop: sparkles, a glow that charges while the pack spins, shooting stars, and the burst at the rip ----

    const additive = { transparent: true, depthWrite: false, blending: THREE.AdditiveBlending } as const;
    const dot = track(new THREE.CanvasTexture(radialCanvas()));
    const streak = track(new THREE.CanvasTexture(streakCanvas()));

    const glow = new THREE.Mesh(
      track(new THREE.PlaneGeometry(4.2, 4.2)),
      track(new THREE.MeshBasicMaterial({ map: dot, color: 0xffc766, opacity: 0, ...additive })),
    );
    glow.position.z = -0.7;
    scene.add(glow);
    const shock = new THREE.Mesh(
      track(new THREE.PlaneGeometry(1, 1)),
      track(new THREE.MeshBasicMaterial({ map: dot, color: 0xfff1c2, opacity: 0, ...additive })),
    );
    shock.position.set(0, H / 2 - 0.2, 0.4);
    scene.add(shock);

    const SPARKS = 150;
    const orbit = Array.from({ length: SPARKS }, () => ({
      r: 0.55 + Math.random() * 1.1,
      theta: Math.random() * Math.PI * 2,
      z: -0.8 + Math.random() * 2,
      speed: (0.15 + Math.random() * 0.35) * (Math.random() < 0.5 ? -1 : 1),
      phase: Math.random() * 10,
      tint: [new THREE.Color(0xffffff), new THREE.Color(0xffd780), new THREE.Color(0x9fd0ff)][Math.floor(Math.random() * 3)],
    }));
    const sparkGeometry = track(new THREE.BufferGeometry());
    sparkGeometry.setAttribute("position", new THREE.BufferAttribute(new Float32Array(SPARKS * 3), 3));
    sparkGeometry.setAttribute("color", new THREE.BufferAttribute(new Float32Array(SPARKS * 3), 3));
    const sparks = new THREE.Points(
      sparkGeometry,
      track(new THREE.PointsMaterial({ map: dot, size: 0.13, vertexColors: true, sizeAttenuation: true, ...additive })),
    );
    sparks.frustumCulled = false;
    scene.add(sparks);

    const BURST = 220;
    const burstVelocity = new Float32Array(BURST * 3);
    const burstLife = new Float32Array(BURST);
    const burstGeometry = track(new THREE.BufferGeometry());
    burstGeometry.setAttribute("position", new THREE.BufferAttribute(new Float32Array(BURST * 3), 3));
    burstGeometry.setAttribute("color", new THREE.BufferAttribute(new Float32Array(BURST * 3), 3));
    const burst = new THREE.Points(
      burstGeometry,
      track(new THREE.PointsMaterial({ map: dot, size: 0.17, vertexColors: true, sizeAttenuation: true, ...additive })),
    );
    burst.frustumCulled = false;
    scene.add(burst);
    let burstAt = -1; // seconds since the burst went off, or -1 if it has not yet

    const STARS = 8;
    const stars = Array.from({ length: STARS }, () => {
      const mesh = new THREE.Mesh(
        track(new THREE.PlaneGeometry(1, 0.07)),
        track(new THREE.MeshBasicMaterial({ map: streak, opacity: 0, ...additive })),
      );
      mesh.visible = false;
      scene.add(mesh);
      return { mesh, vx: 0, vy: 0, age: 0, life: 1 };
    });
    let nextStar = 0.6;

    function launchStar() {
      const star = stars.find((s) => !s.mesh.visible);
      if (!star) return;
      const angle = -(0.45 + Math.random() * 0.5); // down and to the right
      const speed = 3.4 + Math.random() * 2.4;
      star.vx = Math.cos(angle) * speed;
      star.vy = Math.sin(angle) * speed;
      star.age = 0;
      star.life = 0.55 + Math.random() * 0.3;
      star.mesh.position.set(-1.9 + Math.random() * 1.6, 0.6 + Math.random() * 1.0, -0.6 + Math.random() * 1.4);
      star.mesh.rotation.z = angle;
      star.mesh.scale.set(0.7 + Math.random() * 0.7, 1, 1);
      star.mesh.visible = true;
    }

    function explode() {
      const pos = burstGeometry.attributes.position as THREE.BufferAttribute;
      for (let i = 0; i < BURST; i++) {
        const theta = Math.random() * Math.PI * 2;
        const lift = Math.random() * 0.8 - 0.1; // mostly outward and up
        const speed = 1.2 + Math.random() * 3.2;
        pos.setXYZ(i, (Math.random() - 0.5) * W * 0.8, H / 2 - 0.2, 0.3);
        burstVelocity[i * 3] = Math.cos(theta) * speed;
        burstVelocity[i * 3 + 1] = Math.sin(theta) * speed * 0.7 + lift * 2;
        burstVelocity[i * 3 + 2] = (Math.random() - 0.3) * speed * 0.6;
        burstLife[i] = 0.7 + Math.random() * 0.9;
      }
      burstAt = 0;
    }

    /** One frame of the backdrop. `charge` (0 to 1) is how wound-up the pack is; `t` seconds, `dt` since the last frame. */
    function backdrop(t: number, dt: number, charge: number, tear: number, calm: boolean) {
      // glow: faint at rest, swelling and pulsing as the pack charges, a flare when it tears
      const pulse = 1 + 0.06 * charge * Math.sin(t * 9);
      glow.scale.setScalar((0.7 + 0.7 * charge + 0.5 * tear) * pulse);
      (glow.material as THREE.MeshBasicMaterial).opacity = calm ? 0.1 : 0.12 + 0.5 * charge + 0.3 * Math.sin(tear * Math.PI);

      // sparkles twinkle and swirl in faster and tighter the more charged the pack is
      const pos = sparkGeometry.attributes.position as THREE.BufferAttribute;
      const col = sparkGeometry.attributes.color as THREE.BufferAttribute;
      for (let i = 0; i < SPARKS; i++) {
        const o = orbit[i];
        if (!calm) o.theta += o.speed * (1 + charge * 5) * dt;
        const r = o.r * (1 - 0.3 * charge) + 0.05 * Math.sin(t * 2 + o.phase);
        pos.setXYZ(i, Math.cos(o.theta) * r * 1.05, Math.sin(o.theta) * r * 1.25, o.z);
        const twinkle = calm ? 0.5 : Math.pow(Math.max(0, Math.sin(t * (2.5 + charge * 4) + o.phase)), 3);
        const b = (0.25 + 0.75 * twinkle) * (0.55 + 0.6 * charge);
        col.setXYZ(i, o.tint.r * b, o.tint.g * b, o.tint.b * b);
      }
      pos.needsUpdate = true;
      col.needsUpdate = true;

      // shooting stars: now and then at rest, a shower while the pack charges
      if (!calm) {
        nextStar -= dt;
        if (nextStar <= 0) {
          launchStar();
          nextStar = (1.1 - 0.95 * charge) * (0.6 + Math.random() * 0.8);
        }
      }
      for (const s of stars) {
        if (!s.mesh.visible) continue;
        s.age += dt;
        const k = s.age / s.life;
        if (k >= 1) {
          s.mesh.visible = false;
          continue;
        }
        s.mesh.position.x += s.vx * dt;
        s.mesh.position.y += s.vy * dt;
        (s.mesh.material as THREE.MeshBasicMaterial).opacity = Math.sin(k * Math.PI);
      }

      // the burst: sparks fly out of the tear and fade, and a ring of light rolls outward
      if (burstAt >= 0) {
        burstAt += dt;
        const pos2 = burstGeometry.attributes.position as THREE.BufferAttribute;
        const col2 = burstGeometry.attributes.color as THREE.BufferAttribute;
        for (let i = 0; i < BURST; i++) {
          const k = 1 - burstAt / burstLife[i];
          if (k <= 0) {
            col2.setXYZ(i, 0, 0, 0);
            continue;
          }
          pos2.setXYZ(
            i,
            pos2.getX(i) + burstVelocity[i * 3] * dt,
            pos2.getY(i) + burstVelocity[i * 3 + 1] * dt - 0.6 * dt * burstAt,
            pos2.getZ(i) + burstVelocity[i * 3 + 2] * dt,
          );
          const b = Math.min(1, k * 1.6);
          col2.setXYZ(i, b, 0.85 * b, 0.45 * b);
        }
        pos2.needsUpdate = true;
        col2.needsUpdate = true;
        const ring = clamp01(burstAt / 0.7);
        shock.scale.setScalar(0.3 + ring * 5);
        (shock.material as THREE.MeshBasicMaterial).opacity = 0.8 * (1 - ring) * (1 - ring);
        if (burstAt > 2) burstAt = -2;
      }
    }

    const bodyMaterials: THREE.Material[] = [];
    const stripMaterials: THREE.Material[] = [];
    const caps: THREE.Object3D[] = [];
    const stripGroup = new THREE.Group();
    let stripGeometry: THREE.PlaneGeometry | null = null;
    let flat: Float32Array | null = null;

    function build(art: HTMLImageElement | null) {
      const front = drawFace(title, art, true);
      const back = drawFace(title, null, false);
      const foil = (canvas: HTMLCanvasElement, side: THREE.Side, list: THREE.Material[]) => {
        const m = track(
          new THREE.MeshStandardMaterial({
            map: track(foilTexture(canvas)),
            metalness: 0.75,
            roughness: 0.32,
            transparent: true,
            alphaTest: 0.5,
            side,
          }),
        );
        list.push(m);
        return m;
      };
      const edge = track(new THREE.MeshStandardMaterial({ color: 0x9aa7d6, metalness: 0.9, roughness: 0.4, transparent: true }));
      bodyMaterials.push(edge);
      const hidden = track(new THREE.MeshBasicMaterial({ visible: false }));

      // the pack below the tear: a slab whose front and back are cut along the jagged edge
      const bodyV1 = 1 - STRIP + MARGIN;
      const bodyHeight = H * bodyV1;
      const body = new THREE.BoxGeometry(W, bodyHeight, D);
      track(body);
      remapV(body, 0, bodyV1, 16, 24); // BoxGeometry faces are +x -x +y -y +z -z, four vertices each: front and back
      const bodyMesh = new THREE.Mesh(body, [edge, edge, hidden, edge, foil(cutAlongTear(front, true), THREE.FrontSide, bodyMaterials), foil(cutAlongTear(back, true), THREE.FrontSide, bodyMaterials)]);
      bodyMesh.position.y = -H / 2 + bodyHeight / 2;
      pack.add(bodyMesh);

      // the strip above the tear: a bendable sheet (front and back skins), so it can peel and curl
      const stripV0 = 1 - STRIP - MARGIN;
      const stripHeight = H * (STRIP + MARGIN);
      const plane = new THREE.PlaneGeometry(W, stripHeight, COLS, 1);
      track(plane);
      plane.translate(0, H / 2 - stripHeight / 2, 0);
      remapV(plane, stripV0, 1);
      stripGeometry = plane;
      flat = Float32Array.from(plane.attributes.position.array);
      const frontSkin = new THREE.Mesh(plane, foil(cutAlongTear(front, false), THREE.FrontSide, stripMaterials));
      frontSkin.position.z = D / 2;
      // the inside of the foil, seen once the strip curls over
      const backSkin = new THREE.Mesh(plane, foil(cutAlongTear(back, false), THREE.BackSide, stripMaterials));
      backSkin.position.z = D / 2;
      stripGroup.add(frontSkin, backSkin);
      pack.add(stripGroup);

      // closes the hollow between the skins at the top and sides until the tear begins
      const top = new THREE.Mesh(new THREE.BoxGeometry(W, 0.012, D), edge);
      track(top.geometry);
      top.position.y = H / 2;
      const left = new THREE.Mesh(new THREE.BoxGeometry(0.012, stripHeight, D), edge);
      track(left.geometry);
      left.position.set(-W / 2, H / 2 - stripHeight / 2, 0);
      const right = left.clone();
      right.position.x = W / 2;
      caps.push(top, left, right);
      pack.add(top, left, right);
    }

    /** Bends the strip for a tear that has reached fraction `p` of the way across: the torn part curls up and over. */
    function peel(p: number) {
      if (!stripGeometry || !flat) return;
      const position = stripGeometry.attributes.position;
      const front = -W / 2 + p * W * 1.06;
      const curl = 1.7; // how tightly the torn part rolls toward the viewer
      for (let i = 0; i < position.count; i++) {
        const x0 = flat[i * 3];
        const y0 = flat[i * 3 + 1];
        const s = front - x0;
        if (s <= 0) {
          position.setXYZ(i, x0, y0, 0);
          continue;
        }
        const angle = curl * s;
        position.setXYZ(i, front - Math.sin(angle) / curl, y0 + 0.3 * s * s * p, (1 - Math.cos(angle)) / curl);
      }
      position.needsUpdate = true;
      stripGeometry.computeVertexNormals();
    }

    let artLoaded = false;
    (heroUrl ? loadImage(heroUrl) : Promise.resolve(null)).then((art) => {
      if (disposed) return;
      build(art);
      artLoaded = true;
    });

    let doneCalled = false;
    const t0 = performance.now();
    let last = t0;
    const frame = (now: number) => {
      raf = requestAnimationFrame(frame);
      const dt = Math.min(0.05, (now - last) / 1000);
      last = now;
      if (!artLoaded) return;

      if (openingRef.current && startedAt.current === null) startedAt.current = now;
      const since = startedAt.current === null ? 0 : now - startedAt.current;

      if (startedAt.current === null) {
        // idle: a slow sway so the foil catches the light
        const s = (now - t0) / 1000;
        if (!calmRef.current) {
          pack.rotation.y = Math.sin(s * 0.9) * 0.35;
          pack.rotation.x = Math.sin(s * 0.6) * 0.06;
          pack.position.y = Math.sin(s * 1.3) * 0.03;
        }
        backdrop(s, dt, 0, 0, calmRef.current);
      } else {
        // spin a few turns, ending face-on
        const spin = ease(clamp01(since / SPIN_MS));
        const spinAngle = spin * Math.PI * 2 * TURNS;
        pack.rotation.x *= 0.9;
        pack.position.y *= 0.9;
        pack.scale.setScalar(1 + 0.08 * Math.sin(spin * Math.PI));

        // tear: it starts slowly, as foil does, then lets go; the pack is pulled around a little by the hand
        const p = clamp01((since - SPIN_MS) / TEAR_MS);
        const pull = p * p * (3 - 2 * p);
        peel(pull);
        if (pull > 0.3 && burstAt === -1) explode();
        backdrop(since / 1000, dt, Math.max(spin, p > 0 ? 1 - p * 0.4 : 0), pull, calmRef.current);
        if (p > 0) caps.forEach((c) => (c.visible = false));
        pack.rotation.y = spinAngle + 0.22 * Math.sin(pull * Math.PI);
        pack.rotation.z = -0.1 * Math.sin(pull * Math.PI) + 0.012 * Math.sin(since / 24) * Math.sin(pull * Math.PI);
        flash.intensity = p > 0.15 && p < 1 ? 14 * Math.sin(clamp01((p - 0.15) / 0.85) * Math.PI) : 0;

        // the torn strip is flung away and fades; then the pack fades too
        const fly = clamp01((since - SPIN_MS - TEAR_MS + 150) / STRIP_FLY_MS);
        stripGroup.position.set(fly * 1.5, fly * 1.7, fly * 0.9);
        stripGroup.rotation.set(fly * 0.9, 0, -fly * 1.1);
        for (const m of stripMaterials) m.opacity = 1 - fly;
        const fade = clamp01((since - SPIN_MS - TEAR_MS) / FADE_MS);
        for (const m of bodyMaterials) m.opacity = 1 - fade;
        if (fade >= 1 && !doneCalled) {
          doneCalled = true;
          onDoneRef.current();
        }
      }
      renderer.render(scene, camera);
    };
    raf = requestAnimationFrame(frame);

    return () => {
      disposed = true;
      cancelAnimationFrame(raf);
      observer.disconnect();
      disposables.forEach((d) => d.dispose());
      pmrem.dispose();
      renderer.dispose();
      renderer.domElement.remove();
    };
  }, [title, heroUrl]);

  return (
    <div
      ref={host}
      style={{
        width: "100%",
        // fade the canvas out towards its edges so sparkles do not stop at a hard line
        maskImage: "radial-gradient(closest-side, #000 68%, transparent 100%)",
        WebkitMaskImage: "radial-gradient(closest-side, #000 68%, transparent 100%)",
      }}
    />
  );
}
