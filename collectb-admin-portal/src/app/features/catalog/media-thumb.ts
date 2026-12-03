import { Component, input } from '@angular/core';
import { MediaThumbnailService } from './media-thumbnails';

/** A small preview of a media asset, with a placeholder icon while loading or when none can be shown. */
@Component({
  selector: 'app-media-thumb',
  template: `
    @let url = isImage() ? thumbs()?.urlFor(assetId()) : null;
    @if (url) {
      <img [src]="url" [alt]="alt()" loading="lazy" />
    } @else if (url === undefined) {
      <span class="thumb-placeholder pi pi-spin pi-spinner" aria-hidden="true"></span>
    } @else {
      <span class="thumb-placeholder pi" [class.pi-image]="isImage()" [class.pi-file]="!isImage()" aria-hidden="true"></span>
    }
  `,
  styles: [`
    :host { display: inline-flex; align-items: center; justify-content: center; width: var(--thumb-size, 40px); height: var(--thumb-size, 40px);
      border-radius: 6px; overflow: hidden; background: #1b2136; border: 1px solid #2a3350; vertical-align: middle; }
    img { width: 100%; height: 100%; object-fit: cover; }
    .thumb-placeholder { color: #64748b; }
  `],
})
export class MediaThumb {
  readonly assetId = input<string | null>(null);
  readonly thumbs = input<MediaThumbnailService | null>(null);
  readonly contentType = input<string | null>(null);
  readonly alt = input('');

  isImage(): boolean {
    const type = this.contentType();
    return !type || type.startsWith('image/');
  }
}

/** A readable file name for a media asset: the last segment of its storage URI. */
export function mediaFileName(storageUri: string): string {
  const last = storageUri.split('/').filter(Boolean).pop() ?? storageUri;
  try {
    return decodeURIComponent(last);
  } catch {
    return last;
  }
}
