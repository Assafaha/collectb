import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { CatalogMediaAsset, CatalogTemplate } from '../../core/models';
import { CatalogStore } from './catalog-store';
import { TemplateDetailsDialog } from './template-details-dialog';

const published: CatalogTemplate = {
  templateId: 't1', collectionId: 'c1', mediaAssetId: 'm1', templateCode: 'CHARIZARD-004', displayName: 'Charizard (4/102)',
  rarityId: 'r1', rarity: 'Holo Rare', editionSize: 1000,
  traits: { Type: 'Fire', HP: '120' }, publishStatus: 'PUBLISHED', createdByUserId: 'u', updatedByUserId: null,
  reviewedByUserId: 'r', reviewedAt: '2026-12-03T10:00:00Z', reviewComment: 'Looks good', createdAt: '2026-12-03T09:00:00Z',
  updatedAt: '2026-12-03T10:00:00Z',
};

describe('TemplateDetailsDialog', () => {
  it('shows every field of a published template, and none of the metadata fields brands no longer enter', async () => {
    const store = {
      templateDetails: signal<CatalogTemplate | null>(published),
      collections: signal([{ collectionId: 'c1', name: 'Celebrations: 25th Anniversary' }]),
      mediaAssets: signal([{ mediaAssetId: 'm1', storageUri: 's3://b/brands/x/media/u/cel25c-004.png', contentType: 'image/png' } as CatalogMediaAsset]),
      thumbnails: { urlFor: () => null },
    };
    TestBed.configureTestingModule({ providers: [{ provide: CatalogStore, useValue: store }] });
    const fixture = TestBed.createComponent(TemplateDetailsDialog);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    const text = document.body.textContent ?? '';
    for (const expected of ['CHARIZARD-004', 'PUBLISHED', 'Celebrations: 25th Anniversary', 'Holo Rare', '1000',
      'cel25c-004.png', 'Type:', 'Fire', 'HP:', '120', 'Looks good']) {
      expect(text).toContain(expected);
    }
    for (const gone of ['Metadata URI', 'Metadata hash', 'Metadata schema version']) {
      expect(text).not.toContain(gone);
    }

    fixture.componentInstance.close();
    expect(store.templateDetails()).toBeNull();
  });
});
