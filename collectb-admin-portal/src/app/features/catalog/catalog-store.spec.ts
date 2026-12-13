import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ConfirmationService } from 'primeng/api';
import { of } from 'rxjs';
import { CurrentUserService } from '../../core/current-user.service';
import { CatalogCollection, CatalogTemplate } from '../../core/models';
import { CatalogStore } from './catalog-store';
import { MediaThumbnailService } from './media-thumbnails';

const collection = (id: string, status = 'DRAFT'): CatalogCollection => ({
  collectionId: id, brandId: 'brand-1', collectionCode: id.toUpperCase(), name: `Collection ${id}`, description: null,
  releaseStatus: status, releaseStartAt: null, releaseEndAt: null, createdByUserId: 'u', updatedByUserId: null,
  reviewedByUserId: null, reviewedAt: null, reviewComment: null, createdAt: '', updatedAt: '',
});

const template = (id: string, collectionId: string, status = 'DRAFT'): CatalogTemplate => ({
  templateId: id, collectionId, mediaAssetId: null, templateCode: id, displayName: id, rarityId: null, rarity: null, editionSize: 1,
  metadataSchemaVersion: '1.0', metadataUri: 'https://x', metadataHash: null, traits: null, publishStatus: status,
  createdByUserId: 'u', updatedByUserId: null, reviewedByUserId: null, reviewedAt: null, reviewComment: null,
  createdAt: '', updatedAt: '',
});

describe('CatalogStore', () => {
  function setup() {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(), provideHttpClientTesting(), ConfirmationService, MediaThumbnailService, CatalogStore,
        { provide: CurrentUserService, useValue: { me: () => null, hasRecentStepUp: () => false, ensureLoaded: () => of(null) } },
      ],
    });
    const store = TestBed.inject(CatalogStore);
    store.brandId = 'brand-1';
    return { store, http: TestBed.inject(HttpTestingController) };
  }

  const answerTemplates = (http: HttpTestingController, byCollection: Record<string, CatalogTemplate[]>) =>
    Object.entries(byCollection).forEach(([id, templates]) =>
      http.expectOne(`/api/v1/brands/brand-1/collections/${id}/templates`).flush(templates));

  it('keeps the selection on refresh and fills the selected templates and the all-templates list in one go', () => {
    const { store, http } = setup();
    store.selectedCollection.set(collection('a'));

    store.refresh();
    http.expectOne('/api/v1/brands/brand-1/collections').flush([collection('a'), collection('b')]);
    answerTemplates(http, { a: [template('t1', 'a')], b: [template('t2', 'b', 'READY_FOR_REVIEW')] });

    expect(store.selectedCollection()?.collectionId).toBe('a');
    expect(store.templates().map((t) => t.templateId)).toEqual(['t1']);
    expect(store.allTemplates().map((entry) => entry.template.templateId)).toEqual(['t1', 't2']);
    expect(store.loading()).toBe(false);
    http.verify();
  });

  it('clears the selection when the selected collection no longer exists', () => {
    const { store, http } = setup();
    store.selectedCollection.set(collection('gone'));
    store.templates.set([template('t1', 'gone')]);

    store.refresh();
    http.expectOne('/api/v1/brands/brand-1/collections').flush([collection('a')]);
    answerTemplates(http, { a: [] });

    expect(store.selectedCollection()).toBeNull();
    expect(store.templates()).toEqual([]);
    http.verify();
  });

  it('does not show the previous collection\'s templates while the new ones load', () => {
    const { store, http } = setup();
    store.templates.set([template('t1', 'a')]);

    store.selectCollection(collection('b'));

    expect(store.templates()).toEqual([]);
    http.expectOne('/api/v1/brands/brand-1/collections/b/templates').flush([template('t2', 'b')]);
    expect(store.templates().map((t) => t.templateId)).toEqual(['t2']);
    http.verify();
  });

  it('ignores the answer of an older refresh when a newer one has started', () => {
    const { store, http } = setup();

    store.refresh();
    store.refresh();
    const [older, newer] = http.match('/api/v1/brands/brand-1/collections');
    newer.flush([collection('new')]);
    answerTemplates(http, { new: [] });
    older.flush([collection('old')]);

    expect(store.collections().map((c) => c.collectionId)).toEqual(['new']);
    http.expectNone('/api/v1/brands/brand-1/collections/old/templates');
    http.verify();
  });

  it('counts how many templates use each media asset', () => {
    const { store } = setup();
    store.allTemplates.set([
      { collection: collection('a'), template: { ...template('t1', 'a'), mediaAssetId: 'm1' } },
      { collection: collection('a'), template: { ...template('t2', 'a'), mediaAssetId: 'm1' } },
      { collection: collection('a'), template: template('t3', 'a') },
    ]);

    expect(store.mediaUsage().get('m1')).toBe(2);
    expect(store.mediaUsage().size).toBe(1);
  });

  it('calls back with the asset that was just uploaded and reloads the library', () => {
    const { store, http } = setup();
    const onUploaded = vi.fn();
    store.openUpload(onUploaded);
    expect(store.uploadDialogOpen()).toBe(true);

    store.uploadFinished({ mediaAssetId: 'm9' } as never);

    expect(onUploaded).toHaveBeenCalledWith({ mediaAssetId: 'm9' });
    http.expectOne('/api/v1/brands/brand-1/media-assets').flush([]);
    http.verify();
  });

  it('shows the server message and keeps nothing half-saved when a request fails', () => {
    const { store, http } = setup();

    store.deleteTemplate(template('t1', 'a'));
    http.expectOne('/api/v1/brands/brand-1/collections/a/templates/t1')
      .flush('Only draft templates can be deleted', { status: 409, statusText: 'Conflict' });

    expect(store.errorMessage()).toBe('Only draft templates can be deleted');
    expect(store.successMessage()).toBeNull();
    http.verify();
  });
});
