import { getCollection } from "@/lib/catalog";
import type { PublicPack } from "@/lib/packs";

const WAIT_MS = 4000;

function loadImage(url: string): Promise<HTMLImageElement | undefined> {
  return new Promise((resolve) => {
    const image = new Image();
    // WebGL may only use a picture served with CORS headers; without them it is left out
    image.crossOrigin = "anonymous";
    image.onload = () => resolve(image);
    image.onerror = () => resolve(undefined);
    image.src = url;
  });
}

/**
 * Pictures for a pack's cover: the scarcest published cards of its set, of a rarity the pack can hold. Never what is
 * in this pack: nobody knows that before it is paid for. Without any in time, the pack gets a drawn cover.
 */
export async function coverArt(pack: PublicPack): Promise<HTMLImageElement[]> {
  const late = new Promise<HTMLImageElement[]>((resolve) => setTimeout(() => resolve([]), WAIT_MS));
  const found = async () => {
    const { templates } = await getCollection(pack.collectionId, 1);
    const possible = new Set(pack.slots.flatMap((slot) => slot.odds.map((o) => o.rarity)));
    const chosen = templates.items
      .filter((template) => template.mediaUrl && template.rarity && possible.has(template.rarity))
      .sort((a, b) => a.editionSize - b.editionSize)
      .slice(0, 3);
    const images = await Promise.all(chosen.map((template) => loadImage(template.mediaUrl!)));
    return images.filter((image) => image !== undefined);
  };
  return Promise.race([found().catch(() => []), late]);
}
