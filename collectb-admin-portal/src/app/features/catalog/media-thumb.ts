import { Component, input } from '@angular/core';
import { MediaThumbnailService } from './media-thumbnails';

/** A small preview of a media asset, with a placeholder icon while loading or when none can be shown. */
@Component({
  selector: 'app-media-thumb',
  template: `
    @let url = isImage() ? thumbs()?.urlFor(assetId()) : null;
    @if (url) {
      @if (zoomable()) {
        <img class="zoomable" [src]="url" [alt]="alt()" loading="lazy" title="Click to view full size" (click)="$event.stopPropagation(); zoom(url)" />
      } @else {
        <img [src]="url" [alt]="alt()" loading="lazy" />
      }
    } @else if (url === undefined) {
      <span class="thumb-placeholder pi pi-spin pi-spinner" aria-hidden="true"></span>
    } @else {
      <span class="thumb-placeholder pi" [class.pi-image]="isImage()" [class.pi-file]="!isImage()" aria-hidden="true"></span>
    }
  `,
  styles: [`
    :host { display: inline-flex; align-items: center; justify-content: center; width: var(--thumb-size, 40px); height: var(--thumb-size, 40px);
      border-radius: 6px; overflow: hidden; background: var(--cb-surface); border: 1px solid var(--cb-border); vertical-align: middle; }
    img { width: 100%; height: 100%; object-fit: cover; }
    img.zoomable { cursor: zoom-in; }
    .thumb-placeholder { color: var(--cb-text-faint); }
  `],
})
export class MediaThumb {
  readonly assetId = input<string | null>(null);
  readonly thumbs = input<MediaThumbnailService | null>(null);
  readonly contentType = input<string | null>(null);
  readonly alt = input('');
  /** Clicking the image opens it in the large view. */
  readonly zoomable = input(false);

  zoom(url: string): void {
    this.thumbs()?.preview.set({ url, name: this.alt() || 'Image' });
  }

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
