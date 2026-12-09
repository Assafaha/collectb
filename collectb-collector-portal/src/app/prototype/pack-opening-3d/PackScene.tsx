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
const RIP_MS = 700;
const FADE_MS = 600;
const TURNS = 3;

export interface PackSceneProps {
  title: string;
  heroUrl?: string;
  opening: boolean;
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

/** A slab of the pack's front/back: `v0` to `v1` is the part of the foil texture (0 bottom, 1 top) it shows. */
function slab(height: number, v0: number, v1: number, front: THREE.Material, back: THREE.Material, edge: THREE.Material) {
  const geometry = new THREE.BoxGeometry(W, height, D);
  const uv = geometry.attributes.uv;
  // BoxGeometry orders faces +x -x +y -y +z -z, four vertices each: remap the front (+z) and back (-z) faces
  for (let i = 16; i < 24; i++) uv.setY(i, v0 + uv.getY(i) * (v1 - v0));
  return new THREE.Mesh(geometry, [edge, edge, edge, edge, front, back]);
}

export default function PackScene({ title, heroUrl, opening, onDone }: PackSceneProps) {
  const host = useRef<HTMLDivElement>(null);
  const openingRef = useRef(opening);
  const onDoneRef = useRef(onDone);
  const startedAt = useRef<number | null>(null);

  useEffect(() => {
    openingRef.current = opening;
    onDoneRef.current = onDone;
  });

  useEffect(() => {
    const el = host.current;
    if (!el) return;
    let disposed = false;
    let raf = 0;
    const disposables: { dispose: () => void }[] = [];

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
      const height = Math.round(width * 1.25);
      renderer.setSize(width, height, false);
      renderer.domElement.style.width = `${width}px`;
      renderer.domElement.style.height = `${height}px`;
      camera.aspect = width / height;
      camera.updateProjectionMatrix();
    }
    resize();
    const observer = new ResizeObserver(resize);
    observer.observe(el);

    const materials: THREE.MeshStandardMaterial[] = [];
    let strip: THREE.Object3D | null = null;

    function build(art: HTMLImageElement | null) {
      const frontTexture = new THREE.CanvasTexture(drawFace(title, art, true));
      const backTexture = new THREE.CanvasTexture(drawFace(title, null, false));
      for (const t of [frontTexture, backTexture]) {
        t.colorSpace = THREE.SRGBColorSpace;
        t.anisotropy = 4;
        disposables.push(t);
      }
      const foil = (map: THREE.Texture) => {
        const m = new THREE.MeshStandardMaterial({ map, metalness: 0.75, roughness: 0.32, transparent: true });
        materials.push(m);
        disposables.push(m);
        return m;
      };
      const edge = new THREE.MeshStandardMaterial({ color: 0x9aa7d6, metalness: 0.9, roughness: 0.4, transparent: true });
      materials.push(edge);
      disposables.push(edge);
      const front = foil(frontTexture);
      const back = foil(backTexture);

      const body = slab(H * (1 - STRIP), 0, 1 - STRIP, front, back, edge);
      body.position.y = -H * STRIP * 0.5;
      pack.add(body);

      // the strip pivots about its bottom-right corner so it can peel away from the left
      const piece = slab(H * STRIP, 1 - STRIP, 1, front, back, edge);
      const pivot = new THREE.Group();
      pivot.position.set(W / 2, H / 2 - H * STRIP, 0);
      piece.position.set(-W / 2, (H * STRIP) / 2, 0);
      pivot.add(piece);
      pack.add(pivot);
      strip = pivot;
    }

    let artLoaded = false;
    (heroUrl ? loadImage(heroUrl) : Promise.resolve(null)).then((art) => {
      if (disposed) return;
      build(art);
      artLoaded = true;
    });

    let doneCalled = false;
    const t0 = performance.now();
    const frame = (now: number) => {
      raf = requestAnimationFrame(frame);
      if (!artLoaded) return;

      if (openingRef.current && startedAt.current === null) startedAt.current = now;
      const since = startedAt.current === null ? 0 : now - startedAt.current;

      if (startedAt.current === null) {
        // idle: a slow sway so the foil catches the light
        const s = (now - t0) / 1000;
        pack.rotation.y = Math.sin(s * 0.9) * 0.35;
        pack.rotation.x = Math.sin(s * 0.6) * 0.06;
        pack.position.y = Math.sin(s * 1.3) * 0.03;
      } else {
        // spin a few turns, ending face-on
        const spin = ease(clamp01(since / SPIN_MS));
        pack.rotation.y = spin * Math.PI * 2 * TURNS;
        pack.rotation.x *= 0.9;
        pack.position.y *= 0.9;
        pack.scale.setScalar(1 + 0.08 * Math.sin(spin * Math.PI));

        // rip: the strip peels off to the right and up, a flash of light behind it
        const rip = clamp01((since - SPIN_MS) / RIP_MS);
        if (strip) {
          const e = rip * rip;
          strip.rotation.z = -e * 1.3;
          strip.rotation.y = e * 1.6;
          strip.position.set(W / 2 + e * 1.6, H / 2 - H * STRIP + e * 1.2, e * 0.6);
        }
        flash.intensity = rip > 0 && rip < 1 ? 18 * Math.sin(rip * Math.PI) : 0;

        // fade the pack and the strip out
        const fade = clamp01((since - SPIN_MS - RIP_MS * 0.5) / FADE_MS);
        for (const m of materials) m.opacity = 1 - fade;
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

  return <div ref={host} style={{ width: "min(80vw, 20rem)" }} />;
}
