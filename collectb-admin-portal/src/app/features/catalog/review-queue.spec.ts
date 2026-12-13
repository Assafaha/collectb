import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { CatalogCollection, CatalogTemplate } from '../../core/models';
import { CatalogStore, TemplateEntry } from './catalog-store';
import { ReviewQueue } from './review-queue';

const collection = (id: string, status: string): CatalogCollection => ({
  collectionId: id, brandId: 'b', collectionCode: id, name: id, description: null, releaseStatus: status,
  releaseStartAt: null, releaseEndAt: null, createdByUserId: 'author', updatedByUserId: null, reviewedByUserId: null,
  reviewedAt: null, reviewComment: null, createdAt: '', updatedAt: '',
});

const template = (id: string, status: string): CatalogTemplate => ({
  templateId: id, collectionId: 'c1', mediaAssetId: null, templateCode: id, displayName: id, rarityId: null, rarity: null,
  editionSize: 1, metadataSchemaVersion: '1.0', metadataUri: 'https://x', metadataHash: null, traits: null,
  publishStatus: status, createdByUserId: 'author', updatedByUserId: null, reviewedByUserId: null, reviewedAt: null,
  reviewComment: null, createdAt: '', updatedAt: '',
});

describe('ReviewQueue', () => {
  function queue(permissions: string[]) {
    const collections = signal([
      collection('c-ready', 'READY_FOR_REVIEW'), collection('c-approved', 'APPROVED'), collection('c-draft', 'DRAFT'),
    ]);
    const allTemplates = signal<TemplateEntry[]>([
      { collection: collection('c1', 'PUBLISHED'), template: template('t-ready', 'READY_FOR_REVIEW') },
      { collection: collection('c1', 'PUBLISHED'), template: template('t-published', 'PUBLISHED') },
    ]);
    const store = {
      collections, allTemplates,
      currentUser: { me: () => ({ userId: 'reviewer' }) },
      can: (permission: string) => permissions.includes(permission),
      canEditBrand: () => true,
      hasStepUp: () => true,
      isOwnContent: (item: { createdByUserId: string }) => item.createdByUserId === 'reviewer',
    };
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({ providers: [{ provide: CatalogStore, useValue: store }] });
    return TestBed.createComponent(ReviewQueue).componentInstance;
  }

  it('lists only the items this user can review or publish', () => {
    const component = queue(['COLLECTION:APPROVE', 'TEMPLATE:APPROVE', 'COLLECTION:PUBLISH']);

    expect(component.rows().map((row) => row.id)).toEqual(['c-c-ready', 'c-c-approved', 't-t-ready']);
  });

  it('leaves out approved items for someone who cannot publish them, and everything for someone who can do neither', () => {
    expect(queue(['COLLECTION:APPROVE']).rows().map((row) => row.id)).toEqual(['c-c-ready']);
    expect(queue(['COLLECTION:CREATE']).rows()).toEqual([]);
  });

  it('offers only the review and publish steps, not edit, clone or delete', () => {
    const rows = queue(['COLLECTION:APPROVE', 'COLLECTION:PUBLISH', 'COLLECTION:UPDATE', 'COLLECTION:DELETE']).rows();

    expect(rows.flatMap((row) => row.actions.map((action) => action.label))).toEqual(['Review…', 'Publish']);
  });
});
