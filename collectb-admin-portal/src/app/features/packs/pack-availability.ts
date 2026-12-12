import { PackSlot } from '../../core/models';

export interface SlotAvailability {
  cards: number;
  publishedTemplates: number;
  poolSize: number;
  fillable: boolean;
}

/**
 * What the portal can know before publishing: does each slot have enough templates for its cards, all of them
 * published (the API refuses a pool holding any unpublished one). Serial stock is not included - the API checks it at
 * publish (and checkout stays authoritative).
 */
export function slotAvailability(slot: PackSlot, publishedTemplateIds: ReadonlySet<string>): SlotAvailability {
  const published = slot.templateIds.filter((id) => publishedTemplateIds.has(id)).length;
  return {
    cards: slot.itemCount,
    publishedTemplates: published,
    poolSize: slot.templateIds.length,
    fillable: published >= slot.itemCount && published === slot.templateIds.length,
  };
}
