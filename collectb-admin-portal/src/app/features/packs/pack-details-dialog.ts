import { DatePipe } from '@angular/common';
import { Component, computed, effect, inject, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ConfirmationService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { TextareaModule } from 'primeng/textarea';
import { Pack } from '../../core/models';
import { slotAvailability } from './pack-availability';
import { formatPrice } from './pack-money';
import { PackStore } from './pack-store';

/** Everything in a pack, whether each slot can be filled, and the lifecycle steps the signed-in user may take. */
@Component({
  selector: 'app-pack-details-dialog',
  imports: [DatePipe, FormsModule, ButtonModule, DialogModule, TextareaModule],
  templateUrl: './pack-details-dialog.html',
  styleUrl: '../catalog/catalog-forms.scss',
})
export class PackDetailsDialog {
  readonly store = inject(PackStore);
  private readonly confirmation = inject(ConfirmationService);
  readonly formatPrice = formatPrice;
  comment = '';
  private shown = '';

  constructor() {
    // a comment belongs to the content it was written about
    effect(() => {
      const pack = this.store.detail();
      untracked(() => {
        const key = pack ? `${pack.packDefinitionId}:${pack.version}` : '';
        if (key !== this.shown) {
          this.shown = key;
          this.comment = '';
        }
      });
    });
  }

  readonly slots = computed(() => {
    const published = this.store.publishedIds();
    const names = new Map(this.store.templates().map((t) => [t.templateId, t.label]));
    return (this.store.detail()?.slots ?? []).map((slot) => ({
      rarity: slot.rarity,
      availability: slotAvailability(slot, published),
      templates: slot.templateIds.map((id) => ({ id, name: names.get(id) ?? id, published: published.has(id) })),
    }));
  });

  readonly fillable = computed(() => this.slots().every((slot) => slot.availability.fillable));

  review(pack: Pack, decision: 'APPROVE' | 'REQUEST_CHANGES'): void {
    const comment = this.comment.trim() || null;
    if (decision === 'REQUEST_CHANGES' && !comment) {
      return;
    }
    this.store.review(pack, decision, comment);
  }

  confirmRetire(pack: Pack): void {
    this.confirm('Retire pack', `Retire "${pack.name}"? A retired pack cannot be published again.`, 'Retire',
      () => this.store.retire(pack));
  }

  confirmDelete(pack: Pack): void {
    this.confirm('Delete pack', `Delete draft pack "${pack.name}"? This cannot be undone.`, 'Delete',
      () => this.store.delete(pack));
  }

  private confirm(header: string, message: string, acceptLabel: string, accept: () => void): void {
    this.confirmation.confirm({
      header,
      message,
      icon: 'pi pi-exclamation-triangle',
      acceptLabel,
      rejectLabel: 'Cancel',
      acceptButtonProps: { severity: 'danger' },
      rejectButtonProps: { severity: 'secondary', outlined: true },
      accept,
    });
  }
}
