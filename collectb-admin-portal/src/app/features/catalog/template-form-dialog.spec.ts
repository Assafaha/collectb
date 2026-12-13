import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { CatalogMediaAsset, CatalogTemplate } from '../../core/models';
import { CatalogStore, TemplateDialog } from './catalog-store';
import { TemplateFormDialog } from './template-form-dialog';

const existing: CatalogTemplate = {
  templateId: 't1', collectionId: 'c1', mediaAssetId: 'm1', templateCode: 'CHARIZARD', displayName: 'Charizard',
  rarityId: 'r1', rarity: 'Holo Rare', editionSize: 1000, metadataSchemaVersion: '1.0', metadataUri: 'https://x/meta.json',
  metadataHash: null, traits: { Type: 'Fire' }, publishStatus: 'DRAFT', createdByUserId: 'u', updatedByUserId: null,
  reviewedByUserId: null, reviewedAt: null, reviewComment: null, createdAt: '', updatedAt: '',
};

const asset = { mediaAssetId: 'm1', storageUri: 's3://b/brands/x/media/u/card.png', contentType: 'image/png' } as CatalogMediaAsset;

function setup() {
  const store = {
    templateDialog: signal<TemplateDialog | null>(null),
    mediaAssets: signal<CatalogMediaAsset[]>([asset]),
    rarities: signal([{ rarityId: 'r1', name: 'Holo Rare', sortOrder: 1 }]),
    thumbnails: { urlFor: () => null },
    saving: signal(false),
    errorMessage: signal<string | null>(null),
    can: () => true,
    canEditBrand: () => true,
    clearMessages: vi.fn(),
    saveTemplate: vi.fn(() => of(existing)),
    openUpload: vi.fn(),
  };
  TestBed.configureTestingModule({ providers: [{ provide: CatalogStore, useValue: store }] });
  const fixture = TestBed.createComponent(TemplateFormDialog);
  const open = async (dialog: TemplateDialog) => {
    store.templateDialog.set(dialog);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  };
  const form = () => document.querySelector<HTMLFormElement>('.catalog-form')!;
  const submit = async () => {
    form().dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    fixture.detectChanges();
    await fixture.whenStable();
  };
  return { store, fixture, component: fixture.componentInstance, open, form, submit };
}

describe('TemplateFormDialog', () => {
  it('marks missing required fields after submit and sends nothing', async () => {
    const { store, open, form, submit } = setup();
    await open({ mode: 'create', item: null, collectionId: 'c1' });
    const code = form().querySelector<HTMLInputElement>('[name="templateCode"]')!;
    expect(code.getAttribute('aria-invalid')).toBe('false');

    await submit();

    expect(code.getAttribute('aria-invalid')).toBe('true');
    expect(form().querySelectorAll('.catalog-field-error')).toHaveLength(3);
    expect(store.saveTemplate).not.toHaveBeenCalled();
  });

  it('clears the errors when the dialog is opened again', async () => {
    const { store, open, form, submit } = setup();
    await open({ mode: 'create', item: null, collectionId: 'c1' });
    await submit();
    expect(form().querySelectorAll('.catalog-field-error').length).toBeGreaterThan(0);

    store.templateDialog.set(null);
    await open({ mode: 'create', item: null, collectionId: 'c1' });

    expect(form().querySelectorAll('.catalog-field-error')).toHaveLength(0);
  });

  it('edits an existing template and sends its traits as a map', async () => {
    const { store, component, open, submit } = setup();
    await open({ mode: 'edit', item: existing, collectionId: 'c1' });
    expect(component.traits).toEqual([{ key: 'Type', value: 'Fire' }]);
    component.addTrait();
    component.traits[1] = { key: 'Stage', value: 'Stage 2' };
    component.traits.push({ key: '  ', value: '' });

    await submit();

    expect(store.saveTemplate).toHaveBeenCalledOnce();
    const [dialog, request] = (store.saveTemplate.mock.calls as unknown as [TemplateDialog, Record<string, unknown>][])[0];
    expect(dialog.mode).toBe('edit');
    expect(request).toMatchObject({
      templateCode: 'CHARIZARD', rarityId: 'r1', editionSize: 1000, mediaAssetId: 'm1', traits: { Type: 'Fire', Stage: 'Stage 2' },
    });
    expect(store.templateDialog()).toBeNull();
  });

  it('refuses a trait without a name or with a repeated name', async () => {
    const { store, component, open, submit } = setup();
    await open({ mode: 'edit', item: existing, collectionId: 'c1' });
    component.traits = [{ key: '', value: 'orphan' }];
    await submit();
    expect(component.traitError()).toBe('Every trait needs a name.');

    component.traits = [{ key: 'A', value: '1' }, { key: 'A', value: '2' }];
    await submit();
    expect(component.traitError()).toContain('more than once');
    expect(store.saveTemplate).not.toHaveBeenCalled();
  });

  it('sends no traits at all when every row is empty', async () => {
    const { store, component, open, submit } = setup();
    await open({ mode: 'edit', item: existing, collectionId: 'c1' });
    component.traits = [{ key: '', value: '' }];

    await submit();

    const request = (store.saveTemplate.mock.calls as unknown as [TemplateDialog, Record<string, unknown>][])[0][1];
    expect(request['traits']).toBeNull();
  });

  it('clones with only a new code and name, prefilled from the original', async () => {
    const { store, component, open, form, submit } = setup();
    await open({ mode: 'clone', item: existing, collectionId: 'c1' });

    expect(component.form.templateCode).toBe('CHARIZARD-COPY');
    expect(component.form.displayName).toBe('Charizard Copy');
    expect(form().querySelector('[name="editionSize"]')).toBeNull();
    await submit();

    expect(store.saveTemplate).toHaveBeenCalledOnce();
    expect((store.saveTemplate.mock.calls as unknown as [TemplateDialog][])[0][0].mode).toBe('clone');
  });

  it('picks media from the library and selects a file that was just uploaded', async () => {
    const { store, component, open } = setup();
    await open({ mode: 'create', item: null, collectionId: 'c1' });

    component.selectMedia('m1');
    expect(component.form.mediaAssetId).toBe('m1');
    component.selectMedia('');
    expect(component.form.mediaAssetId).toBe('');

    component.uploadNew();
    const onUploaded = (store.openUpload.mock.calls as unknown as [(a: CatalogMediaAsset) => void][])[0][0];
    onUploaded({ mediaAssetId: 'new-asset' } as CatalogMediaAsset);
    expect(component.form.mediaAssetId).toBe('new-asset');
  });
});
