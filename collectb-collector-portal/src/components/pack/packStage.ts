import * as THREE from "three";
import type { PublicPack } from "@/lib/packs";
import { PACK_FOOT, PackModel, SharedParts } from "./packModel";
import { PACK_HEIGHT, PACK_WIDTH, TEAR_Y } from "./packGeometry";

const TURN_MS = 750;
const TOGETHER_MS = 40; // a pack ready within this turns in as the old one turns out
const RING = 1.7; // the packs sit on a ring this wide, seen from in front
const FLIP_MS = 2300;
const FLIPS = 3;
const TEAR_MS = 1150;
const THROW_MS = 650;
const RISE_MS = 1100;
const FLAKES = 90;

const clamp01 = (k: number) => Math.min(1, Math.max(0, k));
const easeInOut = (k: number) => (k < 0.5 ? 4 * k * k * k : 1 - Math.pow(-2 * k + 2, 3) / 2);
const smooth = (k: number) => k * k * (3 - 2 * k);

/** A dark studio with strip lights: foil looks like foil only when it has something sharp to reflect. */
function studio(renderer: THREE.WebGLRenderer): THREE.Texture {
  const room = new THREE.Scene();
  const made: { dispose(): void }[] = [];
  const lamp = (width: number, height: number, power: number, colour: number, x: number, y: number, z: number) => {
    const geometry = new THREE.PlaneGeometry(width, height);
    const material = new THREE.MeshBasicMaterial({
      color: new THREE.Color(colour).multiplyScalar(power),
      side: THREE.DoubleSide,
    });
    const mesh = new THREE.Mesh(geometry, material);
    mesh.position.set(x, y, z);
    mesh.lookAt(0, 0, 0);
    room.add(mesh);
    made.push(geometry, material);
  };
  const walls = new THREE.SphereGeometry(20, 24, 16);
  const paint = new THREE.MeshBasicMaterial({ color: 0x3a3f4c, side: THREE.BackSide });
  room.add(new THREE.Mesh(walls, paint));
  made.push(walls, paint);
  lamp(8, 4, 9, 0xffffff, 0, 9, 4);
  lamp(1.6, 11, 11, 0xffffff, -7, 1, 5);
  lamp(1.2, 11, 9, 0xdfeaff, 7, 0, 4);
  lamp(5, 3, 2.2, 0xffffff, 1, 1, 11);
  lamp(3, 8, 5, 0xffe2c0, 5, 2, -8);
  lamp(3, 8, 5, 0xc8dcff, -5, 2, -8);
  const generator = new THREE.PMREMGenerator(renderer);
  const texture = generator.fromScene(room, 0.015, 0.1, 40).texture;
  generator.dispose();
  made.forEach((item) => item.dispose());
  return texture;
}

function softDot(): HTMLCanvasElement {
  const element = document.createElement("canvas");
  element.width = element.height = 128;
  const g = element.getContext("2d")!;
  const fade = g.createRadialGradient(64, 64, 0, 64, 64, 64);
  fade.addColorStop(0, "rgba(0,0,0,0.6)");
  fade.addColorStop(0.5, "rgba(0,0,0,0.25)");
  fade.addColorStop(1, "rgba(0,0,0,0)");
  g.fillStyle = fade;
  g.fillRect(0, 0, 128, 128);
  return element;
}

export interface StageOptions {
  /** Reduced motion: no sway, no flips; the pack changes and opens at once. */
  calm: boolean;
  /** The artwork for a pack's cover; may take its time, never fails. */
  artFor: (pack: PublicPack) => Promise<HTMLImageElement[]>;
  /** The asked-for pack is not printed yet; onReady follows. */
  onLoading: () => void;
  onReady: () => void;
  onOpened: () => void;
}

type Act =
  | { kind: "rest" }
  | { kind: "turn"; at: number; from?: PackModel; way: 1 | -1 }
  | { kind: "rip"; at: number }
  | { kind: "opened" };

/** Shows one pack at a time, turns to the next, and rips the one in front. Throws when there is no WebGL. */
export class PackStage {
  private readonly renderer: THREE.WebGLRenderer;
  private readonly scene = new THREE.Scene();
  private readonly camera = new THREE.PerspectiveCamera(26, 1, 0.1, 40);
  private readonly shared: SharedParts;
  private readonly models = new Map<string, Promise<PackModel | undefined>>();
  private readonly shadow: THREE.Mesh<THREE.PlaneGeometry, THREE.MeshBasicMaterial>;
  private readonly flakes: THREE.InstancedMesh<THREE.PlaneGeometry, THREE.MeshStandardMaterial>;
  private readonly flight: { from: THREE.Vector3; speed: THREE.Vector3; spin: THREE.Vector3; at: number }[] = [];
  private readonly observer: ResizeObserver;
  private current?: PackModel;
  private wanted?: string;
  private act: Act = { kind: "rest" };
  private readonly tilt = { x: 0, y: 0, toX: 0, toY: 0 };
  private nudgedAt = -Infinity;
  private frame = 0;
  private disposed = false;

  constructor(
    private readonly host: HTMLElement,
    private readonly options: StageOptions,
  ) {
    this.renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
    this.renderer.toneMapping = THREE.ACESFilmicToneMapping;
    this.renderer.toneMappingExposure = 1.05;
    this.shared = new SharedParts(Math.min(8, this.renderer.capabilities.getMaxAnisotropy()));
    this.scene.environment = studio(this.renderer);

    const key = new THREE.DirectionalLight(0xffffff, 1.4);
    key.position.set(-2, 3, 4);
    this.scene.add(key);

    this.shadow = new THREE.Mesh(
      new THREE.PlaneGeometry(1.7, 0.9),
      new THREE.MeshBasicMaterial({ map: new THREE.CanvasTexture(softDot()), transparent: true, depthWrite: false }),
    );
    this.shadow.rotation.x = -Math.PI / 2;
    this.shadow.position.y = PACK_FOOT - 0.07;
    this.shadow.visible = false;
    this.scene.add(this.shadow);

    this.flakes = new THREE.InstancedMesh(
      new THREE.PlaneGeometry(0.016, 0.01),
      new THREE.MeshStandardMaterial({ color: 0xffffff, metalness: 1, roughness: 0.2, side: THREE.DoubleSide }),
      FLAKES,
    );
    this.flakes.frustumCulled = false;
    this.flakes.visible = false;
    this.scene.add(this.flakes);

    const element = this.renderer.domElement;
    element.style.display = "block";
    host.appendChild(element);
    this.observer = new ResizeObserver(() => this.resize());
    this.observer.observe(host);
    this.resize();
    this.frame = requestAnimationFrame(this.draw);
  }

  /** Brings a pack to the front, coming from the right (1) or the left (-1). Its neighbours are made ready. */
  async show(packs: readonly PublicPack[], index: number, way: 1 | -1) {
    const pack = packs[index];
    if (this.wanted === pack.packId) return;
    this.wanted = pack.packId;
    const near = [...new Set([0, 1, -1].map((step) => packs[(index + step + packs.length) % packs.length]))];

    // the old one starts to leave at once, so nothing done to it can end up on the new one
    if (this.act.kind === "turn") this.putAway(this.act.from);
    const old = this.current;
    this.current = undefined;
    const left = performance.now();
    this.act = { kind: "turn", at: left, from: old, way };
    if (this.options.calm) this.putAway(old);
    if (!this.printed.has(pack.packId)) this.options.onLoading();

    const model = await this.model(pack);
    // another turn may have been asked for while this one was printed
    if (!model || this.disposed || this.wanted !== pack.packId) return;
    const now = performance.now();
    if (now - left > TOGETHER_MS || !old) {
      // it comes on its own: the old one is gone, or was never there
      this.putAway(old);
      this.act = old ? { kind: "turn", at: now, way } : { kind: "rest" };
    }
    if (this.options.calm) this.act = { kind: "rest" };
    this.current = model;
    model.seal();
    model.group.visible = true;
    this.options.onReady();

    const keep = new Set(near.map((each) => each.packId));
    for (const [id, made] of this.models) {
      if (keep.has(id)) continue;
      this.models.delete(id);
      this.printed.delete(id);
      // the one still turning away is let go of when it is out of sight
      made.then((gone) => gone && (this.isTurningAway(gone) ? this.leaving.add(gone) : gone.dispose()));
    }
    for (const each of near) {
      if (this.disposed || this.wanted !== pack.packId) return;
      await this.model(each);
    }
  }

  /** The packs whose model is ready to be shown. */
  private readonly printed = new Set<string>();
  private readonly leaving = new Set<PackModel>();
  private isTurningAway(model: PackModel) {
    return this.act.kind === "turn" && this.act.from === model;
  }

  private putAway(model?: PackModel) {
    if (!model) return;
    model.group.visible = false;
    if (this.leaving.delete(model)) model.dispose();
  }

  private model(pack: PublicPack): Promise<PackModel | undefined> {
    let made = this.models.get(pack.packId);
    if (!made) {
      made = this.options.artFor(pack).then((art) => {
        if (this.disposed) return undefined;
        const model = new PackModel(pack, art, this.shared);
        model.group.visible = false;
        this.scene.add(model.group);
        if (this.models.has(pack.packId)) this.printed.add(pack.packId);
        return model;
      });
      this.models.set(pack.packId, made);
    }
    return made;
  }

  /** Flips the pack in front a few times and tears it open. Says whether it could. */
  rip(): boolean {
    if (!this.current || this.act.kind !== "rest") return false;
    // an earlier one may have been turned away from halfway
    this.torn = 0;
    if (this.options.calm) {
      this.current.tear(1);
      this.current.throwStrip(1);
      this.current.open(1);
      this.act = { kind: "opened" };
      this.options.onOpened();
    } else {
      this.act = { kind: "rip", at: performance.now() };
    }
    return true;
  }

  /** Puts a sealed one in the place of the ripped pack. */
  seal() {
    if (this.act.kind !== "opened") return;
    this.current?.seal();
    this.act = this.options.calm ? { kind: "rest" } : { kind: "turn", at: performance.now(), way: 1 };
  }

  /** A small answer to a single press. */
  nudge() {
    if (this.act.kind === "rest" && !this.options.calm) this.nudgedAt = performance.now();
  }

  /** Where the pointer is over the stage, -1 to 1 each way; the pack leans towards it. */
  lean(x: number, y: number) {
    this.tilt.toX = y * 0.22;
    this.tilt.toY = x * 0.55;
  }

  private resize() {
    const width = this.host.clientWidth;
    const height = this.host.clientHeight;
    if (!width || !height) return;
    this.renderer.setSize(width, height);
    this.camera.aspect = width / height;
    const spread = 2 * Math.tan(THREE.MathUtils.degToRad(this.camera.fov / 2));
    const distance = Math.max(PACK_HEIGHT / 0.84 / spread, PACK_WIDTH / 0.6 / (spread * this.camera.aspect));
    this.camera.position.set(0, 0.22, distance);
    this.camera.lookAt(0, -0.05, 0);
    this.camera.updateProjectionMatrix();
  }

  /** Places a pack on the ring, `angle` round from the front. */
  private place(model: PackModel, angle: number) {
    model.group.position.set(Math.sin(angle) * RING, 0, (Math.cos(angle) - 1) * RING);
    model.group.rotation.set(this.tilt.x, angle + this.tilt.y, 0);
    model.group.scale.setScalar(1);
  }

  private readonly draw = (now: number) => {
    this.frame = requestAnimationFrame(this.draw);
    if (document.hidden) return;
    const { tilt, act, current } = this;
    const s = now / 1000;
    const sway = this.options.calm ? 0 : 1;
    tilt.x += (tilt.toX + sway * 0.035 * Math.sin(s * 0.7) - tilt.x) * 0.08;
    tilt.y += (tilt.toY + sway * 0.3 * Math.sin(s * 0.55) - tilt.y) * 0.08;

    let lift = 0;
    if (act.kind === "turn") {
      const k = clamp01((now - act.at) / TURN_MS);
      const turned = (smooth(k) * Math.PI) / 2;
      if (current) this.place(current, act.way * (Math.PI / 2 - turned));
      if (act.from) this.place(act.from, -act.way * turned);
      if (k === 1) {
        this.putAway(act.from);
        this.act = { kind: "rest" };
      }
    } else if (current && act.kind === "rest") {
      this.place(current, 0);
      const since = (now - this.nudgedAt) / 1000;
      if (since < 0.6) current.group.rotation.z = 0.05 * Math.sin(since * 32) * (1 - since / 0.6);
      lift = sway * 0.02 * Math.sin(s * 1.2);
      current.group.position.y = lift;
    } else if (current && act.kind === "rip") {
      lift = this.playRip(current, now - act.at);
    } else if (current) {
      current.group.rotation.set(tilt.x * 0.6, tilt.y * 0.6, 0);
    }
    this.shadow.visible = !!current || (act.kind === "turn" && !!act.from?.group.visible);
    this.shadow.material.opacity = 1 - lift * 1.6;
    this.shadow.position.x = act.kind === "turn" ? 0 : (current?.group.position.x ?? 0);
    this.moveFlakes(now);
    this.renderer.render(this.scene, this.camera);
  };

  private torn = 0;

  private playRip(model: PackModel, since: number): number {
    const { group } = model;
    // tossed up, flipped, and caught face on
    const flip = clamp01(since / FLIP_MS);
    const hop = Math.sin(flip * Math.PI);
    const settle = 1 - smooth(clamp01(since / 400));
    // two hands: the film gives slowly, then all at once, and the pack is dragged a little after it
    const tearing = clamp01((since - FLIP_MS - 120) / TEAR_MS);
    const torn = Math.pow(tearing, 1.7);
    const strain = Math.sin(tearing * Math.PI);
    const rise = clamp01((since - FLIP_MS - 120 - TEAR_MS) / RISE_MS);
    const back = smooth(rise);
    // held a little lower and further off while it tears, so the strip has room to fly
    const held = smooth(clamp01((since - FLIP_MS + 300) / 500));

    group.rotation.set(
      this.tilt.x * settle + 0.32 * Math.sin(flip * Math.PI * 2) + this.tilt.x * 0.6 * back,
      this.tilt.y * settle + easeInOut(flip) * Math.PI * 2 * FLIPS + 0.2 * strain + this.tilt.y * 0.6 * back,
      0.1 * Math.sin(flip * Math.PI * 3) * hop - 0.07 * strain + 0.008 * strain * Math.sin(since / 17),
    );
    group.position.set(0, hop * 0.14 - 0.12 * held - 0.18 * back, 0);
    group.scale.setScalar(1 - 0.1 * hop - 0.12 * held - 0.06 * back);

    if (tearing > 0) {
      if (this.torn === 0) this.scatter(performance.now());
      model.tear(torn);
      model.throwStrip(clamp01((since - FLIP_MS - 60 - TEAR_MS) / THROW_MS));
      model.open(rise);
    }
    this.torn = torn;
    if (rise === 1) {
      this.torn = 0;
      this.act = { kind: "opened" };
      this.options.onOpened();
    }
    return hop * 0.14;
  }

  /** Specks of foil come off along the tear, as it passes. */
  private scatter(now: number) {
    this.flight.length = 0;
    for (let i = 0; i < FLAKES; i++) {
      const u = Math.random();
      this.flight.push({
        from: new THREE.Vector3(u - 0.5, TEAR_Y, 0.03),
        speed: new THREE.Vector3((Math.random() - 0.3) * 0.7, 0.3 + Math.random() * 0.8, (Math.random() - 0.2) * 0.8),
        spin: new THREE.Vector3(Math.random() * 14, Math.random() * 14, Math.random() * 14),
        at: now + Math.pow(u, 1 / 1.7) * TEAR_MS,
      });
    }
    this.flakes.visible = true;
  }

  private readonly pose = new THREE.Object3D();
  private moveFlakes(now: number) {
    if (!this.flakes.visible) return;
    let flying = false;
    this.flight.forEach(({ from, speed, spin, at }, i) => {
      const t = (now - at) / 1000;
      const seen = t >= 0 && t < 1.5;
      if (t < 1.5) flying = true;
      this.pose.position.copy(from).addScaledVector(speed, t);
      this.pose.position.y -= 0.95 * t * t;
      this.pose.rotation.set(spin.x * t, spin.y * t, spin.z * t);
      this.pose.scale.setScalar(seen ? 1 - t / 1.5 : 0);
      this.pose.updateMatrix();
      this.flakes.setMatrixAt(i, this.pose.matrix);
    });
    this.flakes.instanceMatrix.needsUpdate = true;
    this.flakes.visible = flying;
  }

  dispose() {
    this.disposed = true;
    cancelAnimationFrame(this.frame);
    this.observer.disconnect();
    for (const made of this.models.values()) made.then((model) => model?.dispose());
    this.leaving.forEach((model) => model.dispose());
    this.shared.dispose();
    this.scene.environment?.dispose();
    this.shadow.geometry.dispose();
    this.shadow.material.map?.dispose();
    this.shadow.material.dispose();
    this.flakes.geometry.dispose();
    this.flakes.material.dispose();
    this.flakes.dispose();
    this.renderer.dispose();
    this.renderer.domElement.remove();
  }
}
