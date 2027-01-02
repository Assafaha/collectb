import * as THREE from "three";
import { printBack, printCardBack, printFront, reliefMap, type PrintedPack, type PrintedSide } from "./packArt";
import {
  bodyFin,
  bodySheet,
  fibreSheet,
  openMouth,
  PACK_HEIGHT,
  peel,
  stripFin,
  stripSheet,
  TEAR_Y,
} from "./packGeometry";

const CARD_WIDTH = 0.84;
const CARD_HEIGHT = 1.17;
const MOST_CARDS = 8;

/** Made once and used by every pack on the stage. */
export class SharedParts {
  readonly relief: THREE.Texture;
  readonly cardBack: THREE.Texture;
  readonly cardShape = new THREE.PlaneGeometry(CARD_WIDTH, CARD_HEIGHT);

  constructor(readonly anisotropy: number) {
    this.relief = this.texture(reliefMap(), false);
    this.cardBack = this.texture(printCardBack(), true);
  }

  texture(source: HTMLCanvasElement, colour: boolean): THREE.Texture {
    const texture = new THREE.CanvasTexture(source);
    if (colour) texture.colorSpace = THREE.SRGBColorSpace;
    texture.anisotropy = this.anisotropy;
    return texture;
  }

  dispose() {
    this.relief.dispose();
    this.cardBack.dispose();
    this.cardShape.dispose();
  }
}

/** Splits reflected light into colours that shift as the pack turns, where the finish map says holographic (red). */
function holographic(material: THREE.MeshPhysicalMaterial) {
  material.onBeforeCompile = (shader) => {
    shader.fragmentShader = shader.fragmentShader.replace(
      "#include <opaque_fragment>",
      `
      float holoPhase = dot(normal, vec3(2.4, 1.7, 0.0)) + vMapUv.x * 0.9 + vMapUv.y * 1.6;
      vec3 holoTint = 0.5 + 0.5 * cos(6.28318 * (holoPhase + vec3(0.0, 0.33, 0.67)));
      outgoingLight = mix(outgoingLight, outgoingLight * (0.45 + 1.5 * holoTint), texelMetalness.r * 0.55);
      #include <opaque_fragment>`,
    );
  };
}

/** One booster pack: the film, the strip that tears off it, and the cards inside, face down. */
export class PackModel {
  readonly group = new THREE.Group();
  private readonly strip = new THREE.Group();
  private readonly body = [bodySheet(1), bodySheet(-1), bodyFin()];
  private readonly stripSheets = [stripSheet(1), stripSheet(-1), stripFin()];
  private readonly fibres = [fibreSheet(1), fibreSheet(-1)];
  private readonly cards: THREE.Mesh[] = [];
  private readonly owned: { dispose(): void }[] = [];
  private readonly stripMaterials: THREE.Material[] = [];

  constructor(pack: PrintedPack, art: readonly HTMLImageElement[], shared: SharedParts) {
    const film = (side: PrintedSide) => {
      const map = this.own(shared.texture(side.ink, true));
      const finish = this.own(shared.texture(side.finish, false));
      return () => {
        const material = this.own(
          new THREE.MeshPhysicalMaterial({
            map,
            metalnessMap: finish,
            roughnessMap: finish,
            metalness: 1,
            roughness: 1,
            normalMap: shared.relief,
            normalScale: new THREE.Vector2(0.5, 0.5),
            // the clear film over the print
            clearcoat: 0.55,
            clearcoatRoughness: 0.16,
          }),
        );
        holographic(material);
        return material;
      };
    };
    const inside = () =>
      this.own(new THREE.MeshStandardMaterial({ color: 0xb9bfca, metalness: 0.85, roughness: 0.42, side: THREE.BackSide }));

    const front = film(printFront(pack, art));
    const back = film(printBack(pack));
    const dress = (sheets: PackModel["body"], parent: THREE.Group) => {
      const materials = { front: front(), back: back(), inside: inside() };
      sheets.forEach(({ geometry }, i) => {
        this.own(geometry);
        parent.add(new THREE.Mesh(geometry, i === 0 ? materials.front : materials.back));
        // the unprinted side, seen in the mouth and on the curled strip; the fin lies on the film and shows none
        if (i < 2) parent.add(new THREE.Mesh(geometry, materials.inside));
      });
      return Object.values(materials);
    };
    dress(this.body, this.group);
    this.stripMaterials = dress(this.stripSheets, this.strip);
    this.group.add(this.strip);

    const fibre = this.own(new THREE.MeshStandardMaterial({ color: 0xf4f6fa, roughness: 0.9, side: THREE.DoubleSide }));
    for (const { geometry } of this.fibres) {
      this.own(geometry);
      this.group.add(new THREE.Mesh(geometry, fibre));
    }

    const card = this.own(
      new THREE.MeshPhysicalMaterial({
        map: shared.cardBack,
        roughness: 0.45,
        clearcoat: 0.6,
        clearcoatRoughness: 0.2,
        alphaTest: 0.5,
        side: THREE.DoubleSide,
      }),
    );
    const count = Math.min(MOST_CARDS, Math.max(1, pack.cardCount));
    for (let i = 0; i < count; i++) {
      const mesh = new THREE.Mesh(shared.cardShape, card);
      this.cards.push(mesh);
      this.group.add(mesh);
    }
    this.seal();
  }

  private own<T extends { dispose(): void }>(item: T): T {
    this.owned.push(item);
    return item;
  }

  /** Whole again, as it was bought. */
  seal() {
    this.tear(0);
    this.throwStrip(0);
    this.open(0);
    for (const card of this.cards) card.visible = false;
  }

  /** The tear has come this far across, 0 to 1. */
  tear(progress: number) {
    for (const sheet of this.stripSheets) peel(sheet, progress);
    for (const { geometry } of this.fibres) {
      const columns = geometry.index!.count / 6;
      geometry.setDrawRange(0, Math.floor(Math.min(1, progress * 1.05) * columns) * 6);
    }
    if (progress > 0) for (const card of this.cards) card.visible = true;
  }

  /** The torn strip is let go of: 0 still in hand, 1 gone. */
  throwStrip(progress: number) {
    this.strip.visible = progress < 1;
    this.strip.position.set(progress * 0.9, progress * 0.9 - progress * progress * 0.7, progress * 0.7);
    this.strip.rotation.set(progress * 1.1, progress * 0.7, -progress * 1.5);
    for (const material of this.stripMaterials) {
      const fading = progress > 0;
      // three.js builds a different shader for see-through materials, and only when told to
      if (material.transparent !== fading) material.needsUpdate = true;
      material.transparent = fading;
      material.opacity = 1 - progress * progress;
    }
  }

  /** The mouth spreads and the cards come up out of it, 0 to 1. */
  open(progress: number) {
    openMouth(this.body[0], 1, Math.min(1, progress * 2.5));
    openMouth(this.body[1], -1, Math.min(1, progress * 2.5));
    openMouth(this.body[2], -1, Math.min(1, progress * 2.5));
    this.fibres.forEach((sheet, i) => openMouth(sheet, i === 0 ? 1 : -1, Math.min(1, progress * 2.5)));
    const count = this.cards.length;
    const asleep = TEAR_Y - 0.03 - CARD_HEIGHT / 2;
    this.cards.forEach((card, i) => {
      // the front card leads and the rest follow it, spreading a little
      const late = (count - 1 - i) * 0.05;
      const k = Math.min(1, Math.max(0, (progress - 0.15 - late) / (0.85 - late)));
      const rise = 1 - Math.pow(1 - k, 3);
      const fan = count > 1 ? i / (count - 1) - 0.5 : 0;
      card.position.set(fan * 0.07 * rise, asleep + (0.74 - Math.abs(fan) * 0.05) * rise, (i - (count - 1) / 2) * 0.005);
      card.rotation.z = -fan * 0.13 * rise;
    });
  }

  dispose() {
    this.group.removeFromParent();
    for (const item of this.owned) item.dispose();
  }
}

/** Half the height, for placing the shadow. */
export const PACK_FOOT = -PACK_HEIGHT / 2;
