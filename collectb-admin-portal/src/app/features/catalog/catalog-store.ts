import { HttpErrorResponse } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { ConfirmationService } from 'primeng/api';
import { Observable, forkJoin, tap } from 'rxjs';
import { BrandPortalApiService } from '../../core/api.service';
import { CurrentUserService } from '../../core/current-user.service';
import {
  Brand,
  CatalogCollection,
  CatalogCollectionRequest,
  CatalogMediaAsset,
  CatalogTemplate,
  CatalogTemplateRequest,
  Rarity,
} from '../../core/models';
import { MediaThumbnailService } from './media-thumbnails';

export type LifecycleAction = 'submit-for-review' | 'withdraw-from-review' | 'publish' | 'retire';
export type ReviewDecision = 'APPROVE' | 'REQUEST_CHANGES';

export interface TemplateEntry {
  collection: CatalogCollection;
  template: CatalogTemplate;
}

export type CollectionDialog = { item: CatalogCollection | null };
export type TemplateDialog = { mode: 'create' | 'edit' | 'clone'; item: CatalogTemplate | null; collectionId: string };
export type ReviewTarget =
  | { kind: 'collection'; item: CatalogCollection; decision: ReviewDecision }
  | { kind: 'template'; item: CatalogTemplate; decision: ReviewDecision };

/**
 * Shared state and operations of one brand's catalog page (collections, templates, media), provided by the
 * Catalog component so every child component sees the same data. Mutations reload the lists afterwards.
 */
@Injectable()
export class CatalogStore {
  private readonly api = inject(BrandPortalApiService);
  private readonly confirmation = inject(ConfirmationService);
  readonly currentUser = inject(CurrentUserService);
  readonly thumbnails = inject(MediaThumbnailService);

  brandId = '';
  readonly brand = signal<Brand | null>(null);
  readonly collections = signal<CatalogCollection[]>([]);
  readonly selectedCollection = signal<CatalogCollection | null>(null);
  /** Templates of the selected collection. */
  readonly templates = signal<CatalogTemplate[]>([]);
  /** Templates of every collection (review queue and media usage). */
  readonly allTemplates = signal<TemplateEntry[]>([]);
  readonly mediaAssets = signal<CatalogMediaAsset[]>([]);
  /** The brand's rarity list, lowest first. */
  readonly rarities = signal<Rarity[]>([]);
  readonly loading = signal(true);
  readonly saving = signal(false);
  readonly errorMessage = signal<string | null>(null);
  readonly successMessage = signal<string | null>(null);

  readonly collectionDialog = signal<CollectionDialog | null>(null);
  readonly templateDialog = signal<TemplateDialog | null>(null);
  readonly reviewDialog = signal<ReviewTarget | null>(null);
  /** The collection whose full details are shown read-only. */
  readonly collectionDetails = signal<CatalogCollection | null>(null);
  /** The template whose full details are shown read-only. */
  readonly templateDetails = signal<CatalogTemplate | null>(null);
  readonly uploadDialogOpen = signal(false);
  private uploadCallback: ((asset: CatalogMediaAsset) => void) | null = null;

  /** How many templates use each media asset. */
  readonly mediaUsage = computed(() => {
    const usage = new Map<string, number>();
    for (const { template } of this.allTemplates()) {
      if (template.mediaAssetId) {
        usage.set(template.mediaAssetId, (usage.get(template.mediaAssetId) ?? 0) + 1);
      }
    }
    return usage;
  });

  init(brandId: string): void {
    this.brandId = brandId;
    this.thumbnails.brandId = brandId;
    this.currentUser.ensureLoaded().subscribe();
    this.api.getBrand(brandId).subscribe({
      next: (brand) => this.brand.set(brand),
      error: (error: HttpErrorResponse) => this.fail(error),
    });
    this.refresh();
    this.loadMediaAssets();
    this.api.getRarities(brandId).subscribe({
      next: (rarities) => this.rarities.set(rarities),
      error: (error: HttpErrorResponse) => this.fail(error),
    });
  }

  // ---- permissions ------------------------------------------------------------------------------------

  can(permission: string): boolean {
    return this.currentUser.me()?.permissions.includes(permission) ?? false;
  }

  hasStepUp(): boolean {
    return this.currentUser.me()?.catalogMfaRequired === false || this.currentUser.hasRecentStepUp();
  }

  canEditBrand(): boolean {
    return this.brand()?.licenseStatus === 'ACTIVE';
  }

  /** True if the signed-in user created or last edited this item and so may not review it (also enforced by the API). */
  isOwnContent(item: { createdByUserId: string; updatedByUserId: string | null }): boolean {
    const userId = this.currentUser.me()?.userId;
    return !!userId && (item.createdByUserId === userId || item.updatedByUserId === userId);
  }

  canReview(permission: string): boolean {
    return this.can(permission) && this.hasStepUp();
  }

  // ---- loading ----------------------------------------------------------------------------------------

  private refreshCounter = 0;

  /** Reloads collections (keeping the selection), and the templates of every collection (also the selected one's). */
  refresh(selectId?: string): void {
    this.loading.set(true);
    const token = ++this.refreshCounter;
    this.api.getCollections(this.brandId).subscribe({
      next: (collections) => {
        if (token !== this.refreshCounter) {
          return; // a newer refresh has started; its answer is the one to show
        }
        this.collections.set(collections);
        this.loading.set(false);
        const id = selectId ?? this.selectedCollection()?.collectionId;
        const selected = id ? collections.find((collection) => collection.collectionId === id) : undefined;
        this.selectedCollection.set(selected ?? null);
        if (!selected) {
          this.templates.set([]);
        }
        this.loadAllTemplates(collections, token);
      },
      error: (error: HttpErrorResponse) => {
        this.loading.set(false);
        this.fail(error);
      },
    });
  }

  selectCollection(collection: CatalogCollection | null): void {
    this.selectedCollection.set(collection);
    // never show the previous collection's templates under the new heading while the request is in flight
    this.templates.set([]);
    if (collection) {
      this.loadTemplates(collection.collectionId);
    } else {
      this.templates.set([]);
    }
  }

  loadMediaAssets(): void {
    this.api.getMediaAssets(this.brandId).subscribe({
      next: (assets) => this.mediaAssets.set(assets),
      error: (error: HttpErrorResponse) => this.fail(error),
    });
  }

  private loadTemplates(collectionId: string): void {
    this.api.getTemplates(this.brandId, collectionId).subscribe({
      next: (templates) => {
        if (this.selectedCollection()?.collectionId === collectionId) {
          this.templates.set(templates);
        }
      },
      error: (error: HttpErrorResponse) => this.fail(error),
    });
  }

  private loadAllTemplates(collections: CatalogCollection[], token: number): void {
    if (collections.length === 0) {
      this.allTemplates.set([]);
      return;
    }
    forkJoin(collections.map((collection) => this.api.getTemplates(this.brandId, collection.collectionId))).subscribe({
      next: (lists) => {
        if (token !== this.refreshCounter) {
          return;
        }
        this.allTemplates.set(
          lists.flatMap((templates, index) => templates.map((template) => ({ collection: collections[index], template }))),
        );
        const selectedId = this.selectedCollection()?.collectionId;
        const index = collections.findIndex((collection) => collection.collectionId === selectedId);
        if (index >= 0) {
          this.templates.set(lists[index]);
        }
      },
      error: (error: HttpErrorResponse) => this.fail(error),
    });
  }

  // ---- collections ------------------------------------------------------------------------------------

  saveCollection(editingId: string | null, request: CatalogCollectionRequest): Observable<CatalogCollection> {
    this.clearMessages();
    this.saving.set(true);
    const operation = editingId
      ? this.api.updateCollection(this.brandId, editingId, request)
      : this.api.createCollection(this.brandId, request);
    return operation.pipe(
      tap({
        next: (saved) => {
          this.saving.set(false);
          this.successMessage.set(editingId ? 'Collection updated.' : 'Collection created.');
          this.refresh(saved.collectionId);
        },
        error: (error: HttpErrorResponse) => this.fail(error),
      }),
    );
  }

  collectionAction(collection: CatalogCollection, action: LifecycleAction): void {
    this.run(this.api.collectionAction(this.brandId, collection.collectionId, action),
      `Collection ${action.replaceAll('-', ' ')} completed.`);
  }

  reviewCollection(collection: CatalogCollection, decision: ReviewDecision, comment: string | null): void {
    this.run(this.api.reviewCollection(this.brandId, collection.collectionId, decision, comment),
      decision === 'APPROVE' ? 'Collection approved.' : 'Changes requested for collection.');
  }

  deleteCollection(collection: CatalogCollection): void {
    this.run(this.api.deleteCollection(this.brandId, collection.collectionId), 'Collection deleted.');
  }

  // ---- templates --------------------------------------------------------------------------------------

  saveTemplate(dialog: TemplateDialog, request: CatalogTemplateRequest): Observable<CatalogTemplate> {
    this.clearMessages();
    this.saving.set(true);
    let operation: Observable<CatalogTemplate>;
    if (dialog.mode === 'clone' && dialog.item) {
      operation = this.api.cloneTemplate(this.brandId, dialog.collectionId, dialog.item.templateId,
        request.templateCode, request.displayName);
    } else if (dialog.mode === 'edit' && dialog.item) {
      operation = this.api.updateTemplate(this.brandId, dialog.collectionId, dialog.item.templateId, request);
    } else {
      operation = this.api.createTemplate(this.brandId, dialog.collectionId, request);
    }
    return operation.pipe(
      tap({
        next: () => {
          this.saving.set(false);
          const done = dialog.mode === 'clone' ? 'cloned' : dialog.mode === 'edit' ? 'updated' : 'created';
          this.successMessage.set(`Template ${done}.`);
          this.refresh();
        },
        error: (error: HttpErrorResponse) => this.fail(error),
      }),
    );
  }

  templateAction(template: CatalogTemplate, action: LifecycleAction): void {
    this.run(this.api.templateAction(this.brandId, template.collectionId, template.templateId, action),
      `Template ${action.replaceAll('-', ' ')} completed.`);
  }

  reviewTemplate(template: CatalogTemplate, decision: ReviewDecision, comment: string | null): void {
    this.run(this.api.reviewTemplate(this.brandId, template.collectionId, template.templateId, decision, comment),
      decision === 'APPROVE' ? 'Template approved.' : 'Changes requested for template.');
  }

  deleteTemplate(template: CatalogTemplate): void {
    this.run(this.api.deleteTemplate(this.brandId, template.collectionId, template.templateId), 'Template deleted.');
  }

  // ---- dialogs ----------------------------------------------------------------------------------------

  openCollectionForm(item: CatalogCollection | null = null): void {
    this.clearMessages();
    this.collectionDialog.set({ item });
  }

  openTemplateForm(mode: TemplateDialog['mode'], item: CatalogTemplate | null = null): void {
    const collectionId = item?.collectionId ?? this.selectedCollection()?.collectionId;
    if (!collectionId) {
      return;
    }
    this.clearMessages();
    this.templateDialog.set({ mode, item, collectionId });
  }

  openReview(target: ReviewTarget): void {
    this.clearMessages();
    this.reviewDialog.set(target);
  }

  /** `onUploaded` runs with the registered asset, so the template form can select what was just uploaded. */
  openUpload(onUploaded?: (asset: CatalogMediaAsset) => void): void {
    this.clearMessages();
    this.uploadCallback = onUploaded ?? null;
    this.uploadDialogOpen.set(true);
  }

  uploadFinished(asset: CatalogMediaAsset): void {
    this.successMessage.set('Media uploaded and registered.');
    this.loadMediaAssets();
    const callback = this.uploadCallback;
    this.uploadCallback = null;
    callback?.(asset);
  }

  confirmDelete(kind: 'collection' | 'template', name: string, run: () => void): void {
    this.confirmation.confirm({
      header: `Delete ${kind}`,
      message: `Delete draft ${kind} "${name}"? This cannot be undone.`,
      icon: 'pi pi-exclamation-triangle',
      acceptLabel: 'Delete',
      rejectLabel: 'Cancel',
      acceptButtonProps: { severity: 'danger' },
      rejectButtonProps: { severity: 'secondary', outlined: true },
      accept: run,
    });
  }

  // ---- messages ---------------------------------------------------------------------------------------

  fail(error: HttpErrorResponse): void {
    this.saving.set(false);
    this.successMessage.set(null);
    this.errorMessage.set(
      typeof error.error === 'string' && error.error ? error.error : error.message || 'The catalog request failed.',
    );
  }

  clearMessages(): void {
    this.errorMessage.set(null);
    this.successMessage.set(null);
  }

  private run(operation: Observable<unknown>, success: string): void {
    this.clearMessages();
    operation.subscribe({
      next: () => {
        this.successMessage.set(success);
        this.refresh();
      },
      error: (error: HttpErrorResponse) => this.fail(error),
    });
  }
}
