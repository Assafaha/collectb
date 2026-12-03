import { TestBed } from '@angular/core/testing';
import { MediaPreviewDialog } from './media-preview-dialog';
import { MediaThumbnailService } from './media-thumbnails';

describe('MediaPreviewDialog', () => {
  it('shows the chosen image at full size and closes', async () => {
    TestBed.configureTestingModule({ providers: [MediaThumbnailService] });
    const thumbs = TestBed.inject(MediaThumbnailService);
    const fixture = TestBed.createComponent(MediaPreviewDialog);
    thumbs.preview.set({ url: 'https://cdn.example/card.png', name: 'card.png' });
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    const img = document.querySelector<HTMLImageElement>('app-media-preview-dialog img, .preview-body img');
    expect(img?.getAttribute('src')).toBe('https://cdn.example/card.png');
    fixture.componentInstance.close();
    expect(thumbs.preview()).toBeNull();
  });
});
