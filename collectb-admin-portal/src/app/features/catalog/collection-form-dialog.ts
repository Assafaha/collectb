import { Component, effect, inject, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { CatalogCollectionRequest } from '../../core/models';
import { CatalogStore } from './catalog-store';

/** Create or edit a collection in a dialog. */
@Component({
  selector: 'app-collection-form-dialog',
  imports: [FormsModule, ButtonModule, DialogModule, InputTextModule],
  templateUrl: './collection-form-dialog.html',
  styleUrl: './catalog-forms.scss',
})
export class CollectionFormDialog {
  readonly store = inject(CatalogStore);
  form = { collectionCode: '', name: '', description: '', releaseStartAt: '', releaseEndAt: '' };
  submitted = false;

  constructor() {
    effect(() => {
      const dialog = this.store.collectionDialog();
      untracked(() => {
        this.submitted = false;
        const item = dialog?.item;
        this.form = {
          collectionCode: item?.collectionCode ?? '',
          name: item?.name ?? '',
          description: item?.description ?? '',
          releaseStartAt: this.toLocalDateTime(item?.releaseStartAt ?? null),
          releaseEndAt: this.toLocalDateTime(item?.releaseEndAt ?? null),
        };
      });
    });
  }

  close(): void {
    this.store.collectionDialog.set(null);
  }

  invalid(value: string): boolean {
    return this.submitted && !value.trim();
  }

  save(): void {
    this.submitted = true;
    if (!this.form.collectionCode.trim() || !this.form.name.trim()) {
      return;
    }
    const request: CatalogCollectionRequest = {
      collectionCode: this.form.collectionCode,
      name: this.form.name,
      description: this.form.description || null,
      releaseStartAt: this.toInstant(this.form.releaseStartAt),
      releaseEndAt: this.toInstant(this.form.releaseEndAt),
    };
    this.store.saveCollection(this.store.collectionDialog()?.item?.collectionId ?? null, request).subscribe({
      next: () => this.close(),
      error: () => {
        // the store shows the error; keep the dialog open so the input is not lost
      },
    });
  }

  private toInstant(value: string): string | null {
    return value ? new Date(value).toISOString() : null;
  }

  private toLocalDateTime(value: string | null): string {
    if (!value) {
      return '';
    }
    const date = new Date(value);
    date.setMinutes(date.getMinutes() - date.getTimezoneOffset());
    return date.toISOString().slice(0, 16);
  }
}
