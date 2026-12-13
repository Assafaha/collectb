import { PackSlot } from '../../core/models';

export interface Shortage {
  rarityName: string;
  /** Cards that could all come out as this rarity. */
  needed: number;
  available: number;
}

/**
 * Rarities without enough published templates in the set: a pack needs one for every card that could come out as the
 * rarity. Serial stock is not included - the API checks it at publish, and checkout stays authoritative.
 */
export function shortages(slots: PackSlot[]): Shortage[] {
  const demand = new Map<string, Shortage>();
  for (const slot of slots) {
    for (const option of slot.options) {
      const entry = demand.get(option.rarityId) ??
        { rarityName: option.rarityName, needed: 0, available: option.templateCount };
      entry.needed += slot.itemCount;
      demand.set(option.rarityId, entry);
    }
  }
  return [...demand.values()].filter((entry) => entry.needed > entry.available);
}
