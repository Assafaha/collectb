import { Component, computed, inject } from '@angular/core';
import { DialogModule } from 'primeng/dialog';
import { MediaThumbnailService } from './media-thumbnails';

/** Shows a media image at its original size, scaled down to fit the window when it is larger. */
@Component({
  selector: 'app-media-preview-dialog',
  imports: [DialogModule],
  template: `
    <p-dialog [header]="preview()?.name ?? 'Image'" [modal]="true" [dismissableMask]="true" [draggable]="false"
      [visible]="preview() !== null" (visibleChange)="$event || close()" [style]="{ maxWidth: '95vw', maxHeight: '95vh' }">
      @if (preview(); as p) {
        <div class="preview-body"><img [src]="p.url" [alt]="p.name" /></div>
      }
    </p-dialog>
  `,
  styles: [`
    .preview-body { text-align: center; }
    img { display: block; margin: 0 auto; max-width: 88vw; max-height: 78vh; width: auto; height: auto; object-fit: contain; }
  `],
})
export class MediaPreviewDialog {
  private readonly thumbs = inject(MediaThumbnailService);
  readonly preview = computed(() => this.thumbs.preview());

  close(): void {
    this.thumbs.preview.set(null);
  }
}
