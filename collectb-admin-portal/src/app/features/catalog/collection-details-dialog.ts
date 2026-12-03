import { DatePipe } from '@angular/common';
import { Component, computed, inject } from '@angular/core';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { CatalogStore } from './catalog-store';

/** Every field of one collection, read-only, so published or approved collections can be inspected too. */
@Component({
  selector: 'app-collection-details-dialog',
  imports: [DatePipe, ButtonModule, DialogModule],
  templateUrl: './collection-details-dialog.html',
  styleUrl: './catalog-forms.scss',
})
export class CollectionDetailsDialog {
  readonly store = inject(CatalogStore);
  readonly collection = computed(() => this.store.collectionDetails());
  readonly templateCount = computed(() => {
    const id = this.collection()?.collectionId;
    return this.store.allTemplates().filter(({ collection }) => collection.collectionId === id).length;
  });

  close(): void {
    this.store.collectionDetails.set(null);
  }
}
