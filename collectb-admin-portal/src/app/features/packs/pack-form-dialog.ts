import { Component, effect, inject, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { PackRequest } from '../../core/models';
import { toMajor, toMinor } from './pack-money';
import { PackStore } from './pack-store';

interface OptionRow {
  rarityId: string;
  /** As typed, in percent; up to two decimals. */
  percent: number | null;
}

interface SlotRow {
  itemCount: number;
  options: OptionRow[];
}

/** Create or edit a pack: its collection set, size, price, sale window and the odds of each slot. */
@Component({
  selector: 'app-pack-form-dialog',
  imports: [FormsModule, ButtonModule, DialogModule, InputTextModule],
  templateUrl: './pack-form-dialog.html',
  styleUrls: ['../catalog/catalog-forms.scss', './pack-form-dialog.scss'],
})
export class PackFormDialog {
  readonly store = inject(PackStore);
  form = { name: '', price: '', currency: 'USD', saleStartsAt: '', saleEndsAt: '', collectionId: '', cardCount: 1, maxPerCollector: null as number | null };
  slots: SlotRow[] = [];
  submitted = false;

  constructor() {
    effect(() => {
      const state = this.store.form();
      untracked(() => {
        const item = state?.item;
        this.submitted = false;
        this.form = {
          name: item?.name ?? '',
          price: item ? toMajor(item.priceMinor, item.currency) : '',
          currency: item?.currency ?? 'USD',
          saleStartsAt: toLocalDateTime(item?.saleStartsAt ?? null),
          saleEndsAt: toLocalDateTime(item?.saleEndsAt ?? null),
          collectionId: item?.collectionId ?? '',
          cardCount: item?.cardCount ?? 1,
          maxPerCollector: item?.maxPerCollector ?? null,
        };
        this.slots = item
          ? item.slots.map((s) => ({
              itemCount: s.itemCount,
              options: s.options.map((o) => ({ rarityId: o.rarityId, percent: o.weightBp / 100 })),
            }))
          : [newSlot()];
      });
    });
  }

  close(): void {
    this.store.form.set(null);
  }

  addSlot(): void {
    this.slots = [...this.slots, newSlot()];
  }

  removeSlot(index: number): void {
    this.slots = this.slots.filter((_, i) => i !== index);
  }

  addOption(slot: SlotRow): void {
    slot.options = [...slot.options, { rarityId: '', percent: null }];
  }

  removeOption(slot: SlotRow, index: number): void {
    slot.options = slot.options.filter((_, i) => i !== index);
    if (slot.options.length === 1) {
      slot.options[0].percent = 100;
    }
  }

  /** Published templates of this rarity in the chosen set. */
  available(rarityId: string): number {
    const set = this.store.sets().find((s) => s.collectionId === this.form.collectionId);
    return set?.counts[rarityId] ?? 0;
  }

  /** Total cards in the slots as currently typed. */
  packSize(): number {
    return this.slots.reduce((total, slot) => total + (Number(slot.itemCount) || 0), 0);
  }

  priceMinor(): number | null {
    return /^[A-Z]{3}$/.test(this.form.currency) ? toMinor(this.form.price, this.form.currency) : null;
  }

  slotError(slot: SlotRow): string | null {
    if (!Number.isInteger(slot.itemCount) || slot.itemCount < 1) {
      return 'Cards must be a whole number of at least 1.';
    }
    if (slot.options.some((o) => !o.rarityId)) {
      return 'Choose a rarity on every line.';
    }
    if (new Set(slot.options.map((o) => o.rarityId)).size < slot.options.length) {
      return 'A rarity can appear only once in a slot.';
    }
    const weights = slot.options.map((o) => toBasisPoints(o.percent));
    if (weights.some((w) => w === null)) {
      return 'Odds must be above 0 and have at most two decimals.';
    }
    if (weights.reduce<number>((total, w) => total + w!, 0) !== 10_000) {
      return 'The odds of a slot must add up to 100%.';
    }
    return null;
  }

  cardsError(): string | null {
    return this.packSize() === this.form.cardCount
      ? null
      : `The slots hold ${this.packSize()} cards, not ${this.form.cardCount}.`;
  }

  limitError(): string | null {
    const max = this.form.maxPerCollector;
    return max === null || (Number.isInteger(max) && max >= 1 && max <= 10_000)
      ? null
      : 'The limit must be a whole number from 1 to 10000.';
  }

  windowError(): string | null {
    const { saleStartsAt, saleEndsAt } = this.form;
    return saleStartsAt && saleEndsAt && new Date(saleEndsAt) <= new Date(saleStartsAt)
      ? 'The sale must end after it starts.'
      : null;
  }

  save(): void {
    this.submitted = true;
    const priceMinor = this.priceMinor();
    if (
      !this.form.name.trim() ||
      priceMinor === null ||
      priceMinor <= 0 ||
      this.windowError() ||
      this.limitError() ||
      !this.form.collectionId ||
      this.cardsError() ||
      this.slots.length === 0 ||
      this.slots.some((slot) => this.slotError(slot))
    ) {
      return;
    }
    const slots = this.slots.map((s) => ({
      itemCount: s.itemCount,
      options: s.options.map((o) => ({ rarityId: o.rarityId, weightBp: toBasisPoints(o.percent)! })),
    }));
    const request: PackRequest = {
      name: this.form.name.trim(),
      priceMinor,
      currency: this.form.currency,
      saleStartsAt: toInstant(this.form.saleStartsAt),
      saleEndsAt: toInstant(this.form.saleEndsAt),
      collectionId: this.form.collectionId,
      cardCount: this.form.cardCount,
      maxPerCollector: this.form.maxPerCollector,
      slots,
    };
    this.store.save(this.store.form()?.item ?? null, request).subscribe({
      next: (saved) => {
        this.close();
        this.store.showDetail(saved);
      },
      error: () => {
        // the store shows the error; keep the dialog open so the input is not lost
      },
    });
  }
}

function newSlot(): SlotRow {
  return { itemCount: 1, options: [{ rarityId: '', percent: 100 }] };
}

/** Null for anything that is not above zero, at most 100 and exact to two decimals. */
function toBasisPoints(percent: number | null): number | null {
  if (percent === null || !(percent > 0 && percent <= 100)) {
    return null;
  }
  const points = Math.round(percent * 100);
  return Math.abs(percent * 100 - points) < 1e-6 ? points : null;
}

function toInstant(value: string): string | null {
  return value ? new Date(value).toISOString() : null;
}

function toLocalDateTime(value: string | null): string {
  if (!value) {
    return '';
  }
  const date = new Date(value);
  date.setMinutes(date.getMinutes() - date.getTimezoneOffset());
  return date.toISOString().slice(0, 16);
}
