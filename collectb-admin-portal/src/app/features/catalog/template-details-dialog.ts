import { DatePipe } from '@angular/common';
import { Component, computed, inject } from '@angular/core';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { CatalogStore } from './catalog-store';
import { MediaThumb, mediaFileName } from './media-thumb';

/** Every field of one template, read-only, so published or approved templates can be inspected too. */
@Component({
  selector: 'app-template-details-dialog',
  imports: [DatePipe, ButtonModule, DialogModule, MediaThumb],
  templateUrl: './template-details-dialog.html',
  styleUrl: './catalog-forms.scss',
})
export class TemplateDetailsDialog {
  readonly store = inject(CatalogStore);
  readonly mediaFileName = mediaFileName;

  readonly template = computed(() => this.store.templateDetails());
  readonly collection = computed(() => {
    const template = this.template();
    return template ? this.store.collections().find((c) => c.collectionId === template.collectionId) ?? null : null;
  });
  readonly asset = computed(() => {
    const id = this.template()?.mediaAssetId;
    return id ? this.store.mediaAssets().find((a) => a.mediaAssetId === id) ?? null : null;
  });
  readonly traits = computed(() => Object.entries(this.template()?.traits ?? {}));

  close(): void {
    this.store.templateDetails.set(null);
  }
}
