import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { CatalogMediaAsset, CatalogTemplate } from '../../core/models';
import { CatalogStore } from './catalog-store';
import { TemplateDetailsDialog } from './template-details-dialog';

const published: CatalogTemplate = {
  templateId: 't1', collectionId: 'c1', mediaAssetId: 'm1', templateCode: 'CHARIZARD-004', displayName: 'Charizard (4/102)',
  rarityId: 'r1', rarity: 'Holo Rare', editionSize: 1000, metadataSchemaVersion: '1.0',
  metadataUri: 'https://example.com/dev-seed/charizard-cel25c-004.json', metadataHash: null,
  traits: { Type: 'Fire', HP: '120' }, publishStatus: 'PUBLISHED', createdByUserId: 'u', updatedByUserId: null,
  reviewedByUserId: 'r', reviewedAt: '2026-12-03T10:00:00Z', reviewComment: 'Looks good', createdAt: '2026-12-03T09:00:00Z',
  updatedAt: '2026-12-03T10:00:00Z',
};

describe('TemplateDetailsDialog', () => {
  it('shows every field of a published template, including the metadata URI that cannot be edited', async () => {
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
    for (const expected of ['CHARIZARD-004', 'PUBLISHED', 'Celebrations: 25th Anniversary', 'Holo Rare', '1000', '1.0',
      'https://example.com/dev-seed/charizard-cel25c-004.json', 'cel25c-004.png', 'Type:', 'Fire', 'HP:', '120', 'Looks good']) {
      expect(text).toContain(expected);
    }

    fixture.componentInstance.close();
    expect(store.templateDetails()).toBeNull();
  });
});
