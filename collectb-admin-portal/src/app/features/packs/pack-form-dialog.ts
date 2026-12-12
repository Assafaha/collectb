import { Component, effect, inject, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { MultiSelectModule } from 'primeng/multiselect';
import { PackRequest, PackSlot } from '../../core/models';
import { toMajor, toMinor } from './pack-money';
import { PackStore, PoolTemplate } from './pack-store';

interface SlotRow {
  rarity: string;
  itemCount: number;
  templateIds: string[];
}

/** Create or edit a pack: price, sale window and the slot rules with their template pools. */
@Component({
  selector: 'app-pack-form-dialog',
  imports: [FormsModule, ButtonModule, DialogModule, InputTextModule, MultiSelectModule],
  templateUrl: './pack-form-dialog.html',
  styleUrl: '../catalog/catalog-forms.scss',
})
export class PackFormDialog {
  readonly store = inject(PackStore);
  form = { name: '', price: '', currency: 'USD', saleStartsAt: '', saleEndsAt: '' };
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
        };
        this.slots = item
          ? item.slots.map((s) => ({ rarity: s.rarity ?? '', itemCount: s.itemCount, templateIds: [...s.templateIds] }))
          : [{ rarity: '', itemCount: 1, templateIds: [] }];
      });
    });
  }

  close(): void {
    this.store.form.set(null);
  }

  addSlot(): void {
    this.slots = [...this.slots, { rarity: '', itemCount: 1, templateIds: [] }];
  }

  removeSlot(index: number): void {
    this.slots = this.slots.filter((_, i) => i !== index);
  }

  /**
   * The templates a slot may pick, grouped by collection: published ones not used by another slot, plus whatever the
   * slot already holds, so a template that has since been retired can still be taken out.
   */
  options(slot: SlotRow): { label: string; items: PoolTemplate[] }[] {
    const taken = new Set(this.slots.filter((s) => s !== slot).flatMap((s) => s.templateIds));
    const chosen = new Set(slot.templateIds);
    const groups = new Map<string, PoolTemplate[]>();
    for (const template of this.store.templates()) {
      if (chosen.has(template.templateId) || (template.published && !taken.has(template.templateId))) {
        const items = groups.get(template.collectionName) ?? [];
        items.push(template.published ? template : { ...template, label: `${template.label} — not published` });
        groups.set(template.collectionName, items);
      }
    }
    return [...groups].map(([label, items]) => ({ label, items }));
  }

  /** Total cards in the pack as currently typed. */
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
    if (slot.templateIds.length < slot.itemCount) {
      return 'Pick at least as many templates as cards.';
    }
    const published = this.store.publishedIds();
    if (this.store.templatesLoaded() && slot.templateIds.some((id) => !published.has(id))) {
      return 'Remove the templates that are not published.';
    }
    return null;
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
      this.slots.length === 0 ||
      this.slots.some((slot) => this.slotError(slot))
    ) {
      return;
    }
    const slots: PackSlot[] = this.slots.map((s) => ({
      rarity: s.rarity.trim() || null,
      itemCount: s.itemCount,
      templateIds: s.templateIds,
    }));
    const request: PackRequest = {
      name: this.form.name.trim(),
      priceMinor,
      currency: this.form.currency,
      saleStartsAt: toInstant(this.form.saleStartsAt),
      saleEndsAt: toInstant(this.form.saleEndsAt),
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
