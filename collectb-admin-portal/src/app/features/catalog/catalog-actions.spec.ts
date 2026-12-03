import { CatalogCollection, CatalogTemplate } from '../../core/models';
import { collectionActions, templateActions } from './catalog-actions';
import { CatalogStore } from './catalog-store';

const collection = (status: string): CatalogCollection => ({
  collectionId: 'c1', brandId: 'brand', collectionCode: 'TEST', name: 'Test', description: null,
  releaseStatus: status, releaseStartAt: null, releaseEndAt: null,
  createdByUserId: 'author', updatedByUserId: 'editor', reviewedByUserId: null,
  reviewedAt: null, reviewComment: null, createdAt: '', updatedAt: '',
});

const template = (status: string): CatalogTemplate => ({
  templateId: 't1', collectionId: 'c1', mediaAssetId: null, templateCode: 'T', displayName: 'Template', rarity: null,
  editionSize: 10, metadataSchemaVersion: '1.0', metadataUri: 'https://x', metadataHash: null, traits: null,
  publishStatus: status, createdByUserId: 'author', updatedByUserId: 'editor', reviewedByUserId: null,
  reviewedAt: null, reviewComment: null, createdAt: '', updatedAt: '',
});

interface Options {
  userId?: string;
  permissions?: string[] | 'all';
  stepUp?: boolean;
  brandActive?: boolean;
}

function fakeStore(options: Options = {}) {
  const { userId = 'reviewer', permissions = 'all', stepUp = true, brandActive = true } = options;
  const store = {
    can: (permission: string) => permissions === 'all' || permissions.includes(permission),
    canEditBrand: () => brandActive,
    hasStepUp: () => stepUp,
    isOwnContent: (item: { createdByUserId: string; updatedByUserId: string | null }) =>
      item.createdByUserId === userId || item.updatedByUserId === userId,
    openCollectionForm: vi.fn(),
    openTemplateForm: vi.fn(),
    openReview: vi.fn(),
    templateDetails: { set: vi.fn() },
    confirmDelete: vi.fn(),
    collectionAction: vi.fn(),
    templateAction: vi.fn(),
    deleteCollection: vi.fn(),
    deleteTemplate: vi.fn(),
  };
  return store;
}

const labels = (actions: { label: string }[]) => actions.map((action) => action.label);

describe('collection row actions', () => {
  it('offers edit, submit and delete for a draft, in that order', () => {
    const store = fakeStore();
    expect(labels(collectionActions(store as unknown as CatalogStore, collection('DRAFT'))))
      .toEqual(['Edit', 'Submit for review', 'Delete']);
  });

  it('offers nothing to someone without permissions or on an inactive brand', () => {
    expect(collectionActions(fakeStore({ permissions: [] }) as unknown as CatalogStore, collection('DRAFT'))).toEqual([]);
    expect(labels(collectionActions(fakeStore({ brandActive: false }) as unknown as CatalogStore, collection('DRAFT'))))
      .toEqual(['Delete']);
  });

  it('never deletes without confirming first, and only drafts can be deleted', () => {
    const store = fakeStore();
    const del = collectionActions(store as unknown as CatalogStore, collection('DRAFT')).find((a) => a.label === 'Delete')!;
    del.run();
    expect(store.confirmDelete).toHaveBeenCalledOnce();
    expect(store.deleteCollection).not.toHaveBeenCalled();
    expect(labels(collectionActions(store as unknown as CatalogStore, collection('CHANGES_REQUESTED')))).not.toContain('Delete');
  });

  it('blocks the review for the creator and the last editor and explains why', () => {
    for (const userId of ['author', 'editor']) {
      const review = collectionActions(fakeStore({ userId }) as unknown as CatalogStore, collection('READY_FOR_REVIEW'))
        .find((a) => a.label === 'Review…')!;
      expect(review.disabled).toBe(true);
      expect(review.hint).toContain('someone else must review it');
    }
  });

  it('lets an independent reviewer with recent MFA review, and asks for MFA otherwise', () => {
    const ok = collectionActions(fakeStore() as unknown as CatalogStore, collection('READY_FOR_REVIEW')).find((a) => a.label === 'Review…')!;
    expect(ok.disabled).toBe(false);
    const noMfa = collectionActions(fakeStore({ stepUp: false }) as unknown as CatalogStore, collection('READY_FOR_REVIEW'))
      .find((a) => a.label === 'Review…')!;
    expect(noMfa.disabled).toBe(true);
    expect(noMfa.hint).toContain('MFA');
  });

  it('publishes approved and retires published collections only with recent MFA', () => {
    const store = fakeStore();
    collectionActions(store as unknown as CatalogStore, collection('APPROVED')).find((a) => a.label === 'Publish')!.run();
    expect(store.collectionAction).toHaveBeenCalledWith(expect.objectContaining({ collectionId: 'c1' }), 'publish');
    const retire = collectionActions(fakeStore({ stepUp: false }) as unknown as CatalogStore, collection('PUBLISHED'))
      .find((a) => a.label === 'Retire')!;
    expect(retire.disabled).toBe(true);
  });
});

describe('template row actions', () => {
  it('offers edit, submit, clone and delete for a draft', () => {
    expect(labels(templateActions(fakeStore() as unknown as CatalogStore, template('DRAFT'))))
      .toEqual(['Edit', 'Submit for review', 'Clone', 'View details', 'Delete']);
  });

  it('keeps clone available on published templates but not edit or delete', () => {
    expect(labels(templateActions(fakeStore() as unknown as CatalogStore, template('PUBLISHED'))))
      .toEqual(['Retire', 'Clone', 'View details']);
  });

  it('hides the review decision from the author and shows it to an independent reviewer', () => {
    const own = templateActions(fakeStore({ userId: 'author' }) as unknown as CatalogStore, template('READY_FOR_REVIEW'))
      .find((a) => a.label === 'Review…')!;
    expect(own.disabled).toBe(true);
    const independent = templateActions(fakeStore() as unknown as CatalogStore, template('READY_FOR_REVIEW'))
      .find((a) => a.label === 'Review…')!;
    expect(independent.disabled).toBe(false);
    independent.run();
  });

  it('lets everyone who can see the template open its details, whatever its state', () => {
    const store = fakeStore({ permissions: [] });
    const actions = templateActions(store as unknown as CatalogStore, template('PUBLISHED'));
    expect(labels(actions)).toEqual(['View details']);
    actions[0].run();
    expect(store.templateDetails.set).toHaveBeenCalledWith(expect.objectContaining({ templateId: 't1' }));
  });

  it('opens the review dialog for the template when the review action runs', () => {
    const store = fakeStore();
    templateActions(store as unknown as CatalogStore, template('READY_FOR_REVIEW')).find((a) => a.label === 'Review…')!.run();
    expect(store.openReview).toHaveBeenCalledWith(expect.objectContaining({ kind: 'template' }));
  });
});
