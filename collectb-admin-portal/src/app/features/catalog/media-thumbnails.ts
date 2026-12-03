import { Injectable, inject, signal } from '@angular/core';
import { BrandPortalApiService } from '../../core/api.service';

/** How long a "no viewing URL available" answer is remembered before asking again. */
const NO_URL_TTL_MS = 5 * 60 * 1000;
/** A URL is replaced this long before it expires, so a visible image never uses an expired one. */
const EXPIRY_MARGIN_MS = 30 * 1000;

/**
 * Short-lived viewing URLs for media thumbnails, fetched lazily per asset and cached until shortly before they
 * expire. {@code urlFor} is safe to call from a template: it reads a signal and starts at most one request per asset.
 */
@Injectable()
export class MediaThumbnailService {
  private readonly api = inject(BrandPortalApiService);
  private readonly urls = signal<Record<string, string | null>>({});
  private readonly validUntil = new Map<string, number>();
  private readonly pending = new Set<string>();
  brandId = '';
  /** The image currently shown in the large view, if any. */
  readonly preview = signal<{ url: string; name: string } | null>(null);

  /** The URL to show, `undefined` while it is being fetched, `null` if the storage cannot provide one. */
  urlFor(assetId: string | null | undefined): string | null | undefined {
    if (!assetId || !this.brandId) {
      return null;
    }
    const known = this.urls()[assetId];
    const expired = (this.validUntil.get(assetId) ?? 0) <= Date.now();
    if ((known === undefined || expired) && !this.pending.has(assetId)) {
      this.load(assetId);
    }
    return known;
  }

  /** Forgets everything, for example after the brand changes. */
  clear(): void {
    this.urls.set({});
    this.validUntil.clear();
    this.pending.clear();
  }

  private load(assetId: string): void {
    this.pending.add(assetId);
    const brandId = this.brandId;
    this.api.getMediaContentUrl(brandId, assetId).subscribe({
      next: (content) => {
        this.pending.delete(assetId);
        if (brandId !== this.brandId) {
          return;
        }
        this.validUntil.set(assetId, Date.parse(content.expiresAt) - EXPIRY_MARGIN_MS);
        this.urls.update((urls) => ({ ...urls, [assetId]: content.url }));
      },
      error: () => {
        // 501 (storage without viewing support), 404 or a transient failure: back off for a while, and keep showing
        // a URL we already have (it may still work) rather than replacing a good image with the placeholder
        this.pending.delete(assetId);
        this.validUntil.set(assetId, Date.now() + NO_URL_TTL_MS);
        this.urls.update((urls) => (urls[assetId] ? urls : { ...urls, [assetId]: null }));
      },
    });
  }
}
