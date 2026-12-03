import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { CatalogCollection } from '../../core/models';
import { CatalogStore, TemplateEntry } from './catalog-store';
import { CollectionDetailsDialog } from './collection-details-dialog';

const published: CatalogCollection = {
  collectionId: 'c1', brandId: 'b', collectionCode: 'CELEBRATIONS-25', name: 'Celebrations: 25th Anniversary',
  description: 'Development sample collection for manual testing.', releaseStatus: 'PUBLISHED',
  releaseStartAt: '2026-01-01T00:00:00Z', releaseEndAt: null, createdByUserId: 'u', updatedByUserId: null,
  reviewedByUserId: 'r', reviewedAt: '2026-12-03T10:00:00Z', reviewComment: 'Approved', createdAt: '2026-12-03T09:00:00Z',
  updatedAt: '2026-12-03T10:00:00Z',
};

describe('CollectionDetailsDialog', () => {
  it('shows every field of a published collection and how many templates it has', async () => {
    const store = {
      collectionDetails: signal<CatalogCollection | null>(published),
      allTemplates: signal<TemplateEntry[]>([
        { collection: published, template: {} as never }, { collection: { ...published, collectionId: 'other' }, template: {} as never },
      ]),
    };
    TestBed.configureTestingModule({ providers: [{ provide: CatalogStore, useValue: store }] });
    const fixture = TestBed.createComponent(CollectionDetailsDialog);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    const text = document.body.textContent ?? '';
    for (const expected of ['CELEBRATIONS-25', 'PUBLISHED', 'Development sample collection', 'Approved']) {
      expect(text).toContain(expected);
    }
    expect(fixture.componentInstance.templateCount()).toBe(1);

    fixture.componentInstance.close();
    expect(store.collectionDetails()).toBeNull();
  });
});
