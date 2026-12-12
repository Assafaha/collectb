import { HttpErrorResponse } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Observable, forkJoin, map, of, switchMap, tap } from 'rxjs';
import { BrandPortalApiService } from '../../core/api.service';
import { CurrentUserService } from '../../core/current-user.service';
import { Brand, CatalogCollection, CatalogTemplate, Pack, PackRequest, PackSummary } from '../../core/models';

export interface PoolTemplate {
  templateId: string;
  label: string;
  collectionName: string;
  /** Template and collection are both published: the only templates a pack may draw from. */
  published: boolean;
}

export type PackFormState = { item: Pack | null };

const EDITABLE = ['DRAFT', 'CHANGES_REQUESTED'];

/**
 * State and operations of one brand's packs page, shared by the list and its dialogs. The allowed actions follow the
 * same permission and state rules as the API, which stays the authority.
 */
@Injectable()
export class PackStore {
  private readonly api = inject(BrandPortalApiService);
  readonly currentUser = inject(CurrentUserService);

  brandId = '';
  readonly brand = signal<Brand | null>(null);
  readonly packs = signal<PackSummary[]>([]);
  readonly templates = signal<PoolTemplate[]>([]);
  readonly templatesLoaded = signal(false);
  readonly templatesFailed = signal(false);
  readonly loading = signal(true);
  readonly saving = signal(false);
  readonly errorMessage = signal<string | null>(null);
  readonly successMessage = signal<string | null>(null);
  /** The pack shown in the details dialog, exactly as last read: review and publish send its version. */
  readonly detail = signal<Pack | null>(null);
  readonly form = signal<PackFormState | null>(null);

  readonly publishedIds = computed(
    () => new Set(this.templates().filter((t) => t.published).map((t) => t.templateId)),
  );

  private detailRequest = 0;

  init(brandId: string): void {
    this.brandId = brandId;
    this.currentUser.ensureLoaded().subscribe();
    this.api.getBrand(brandId).subscribe({
      next: (brand) => this.brand.set(brand),
      error: (error: HttpErrorResponse) => this.fail(error),
    });
    this.loadPacks();
    this.loadTemplates();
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

  isOwnContent(pack: Pack): boolean {
    const userId = this.currentUser.me()?.userId;
    return !!userId && (pack.createdByUserId === userId || pack.updatedByUserId === userId);
  }

  canCreate(): boolean {
    return this.can('PACK:CREATE') && this.canEditBrand();
  }

  canEdit(pack: Pack): boolean {
    return EDITABLE.includes(pack.status) && this.can('PACK:UPDATE') && this.canEditBrand();
  }

  canDelete(pack: Pack): boolean {
    return pack.status === 'DRAFT' && this.can('PACK:DELETE') && this.canEditBrand();
  }

  canSubmit(pack: Pack): boolean {
    return EDITABLE.includes(pack.status) && this.can('PACK:SUBMIT_FOR_REVIEW') && this.canEditBrand();
  }

  canWithdraw(pack: Pack): boolean {
    // also out of an approval that cannot be published (sale ended, template retired, stock gone)
    return ['READY_FOR_REVIEW', 'APPROVED'].includes(pack.status) && this.can('PACK:WITHDRAW_FROM_REVIEW');
  }

  canReview(pack: Pack): boolean {
    return pack.status === 'READY_FOR_REVIEW' && this.can('PACK:APPROVE') && !this.isOwnContent(pack) && this.hasStepUp();
  }

  canPublish(pack: Pack): boolean {
    return pack.status === 'APPROVED' && this.can('PACK:PUBLISH') && this.hasStepUp() && this.canEditBrand();
  }

  canRetire(pack: Pack): boolean {
    return pack.status === 'PUBLISHED' && this.can('PACK:RETIRE') && this.hasStepUp();
  }

  // ---- loading ----------------------------------------------------------------------------------------

  loadPacks(): void {
    this.api.getPacks(this.brandId).subscribe({
      next: (packs) => {
        this.packs.set(packs);
        this.loading.set(false);
      },
      error: (error: HttpErrorResponse) => {
        this.loading.set(false);
        this.fail(error);
      },
    });
  }

  /** Every template of the brand: the pools of the form, and the names in the details dialog. */
  loadTemplates(): void {
    this.templatesFailed.set(false);
    this.api
      .getCollections(this.brandId)
      .pipe(
        switchMap((collections) =>
          collections.length === 0
            ? of([] as PoolTemplate[])
            : forkJoin(collections.map((c) => this.api.getTemplates(this.brandId, c.collectionId))).pipe(
                map((lists) => toPool(collections, lists)),
              ),
        ),
      )
      .subscribe({
        next: (templates) => {
          this.templates.set(templates);
          this.templatesLoaded.set(true);
        },
        error: (error: HttpErrorResponse) => {
          this.templatesFailed.set(true);
          this.fail(error);
        },
      });
  }

  openDetail(packId: string): void {
    this.clearMessages();
    this.loadDetail(packId);
  }

  showDetail(pack: Pack): void {
    this.detailRequest++;
    this.detail.set(pack);
  }

  closeDetail(): void {
    this.detailRequest++;
    this.detail.set(null);
  }

  private loadDetail(packId: string): void {
    const token = ++this.detailRequest;
    this.api.getPack(this.brandId, packId).subscribe({
      next: (pack) => {
        if (token === this.detailRequest) {
          this.detail.set(pack);
        }
      },
      error: (error: HttpErrorResponse) => this.fail(error),
    });
  }

  // ---- changes ----------------------------------------------------------------------------------------

  openForm(item: Pack | null = null): void {
    this.clearMessages();
    this.closeDetail();
    this.loadTemplates();
    this.form.set({ item });
  }

  save(editing: Pack | null, request: PackRequest): Observable<Pack> {
    this.clearMessages();
    this.saving.set(true);
    const operation = editing
      ? this.api.updatePack(this.brandId, editing.packDefinitionId, { ...request, version: editing.version })
      : this.api.createPack(this.brandId, request);
    return operation.pipe(
      tap({
        next: () => {
          this.saving.set(false);
          this.successMessage.set(editing ? 'Pack updated.' : 'Pack created.');
          this.loadPacks();
        },
        error: (error: HttpErrorResponse) => {
          this.fail(error);
          if (editing && error.status === 409) {
            // the form keeps the version it was opened with, so retrying cannot succeed
            this.errorMessage.update((message) => `${message}. Close this form and open the pack again to continue.`);
          }
        },
      }),
    );
  }

  submit(pack: Pack): void {
    this.act(pack, this.api.packAction(this.brandId, pack.packDefinitionId, 'submit-for-review'), 'Pack submitted for review.');
  }

  withdraw(pack: Pack): void {
    this.act(pack, this.api.packAction(this.brandId, pack.packDefinitionId, 'withdraw-from-review'), 'Pack withdrawn from review.');
  }

  review(pack: Pack, decision: 'APPROVE' | 'REQUEST_CHANGES', comment: string | null): void {
    this.act(pack, this.api.reviewPack(this.brandId, pack.packDefinitionId, decision, comment, pack.version),
      decision === 'APPROVE' ? 'Pack approved.' : 'Changes requested for pack.');
  }

  publish(pack: Pack): void {
    this.act(pack, this.api.publishPack(this.brandId, pack.packDefinitionId, pack.version), 'Pack published.');
  }

  retire(pack: Pack): void {
    this.act(pack, this.api.packAction(this.brandId, pack.packDefinitionId, 'retire'), 'Pack retired.');
  }

  delete(pack: Pack): void {
    this.clearMessages();
    this.saving.set(true);
    this.api.deletePack(this.brandId, pack.packDefinitionId).subscribe({
      next: () => {
        this.saving.set(false);
        this.successMessage.set('Pack deleted.');
        this.closeDetail();
        this.loadPacks();
      },
      error: (error: HttpErrorResponse) => this.fail(error),
    });
  }

  /** Runs a lifecycle step. On refusal the pack is read again, so what is on screen is what the API has. */
  private act(pack: Pack, operation: Observable<Pack>, success: string): void {
    this.clearMessages();
    this.saving.set(true);
    const token = this.detailRequest;
    operation.subscribe({
      next: (updated) => {
        this.saving.set(false);
        this.successMessage.set(success);
        if (token === this.detailRequest) {
          this.detail.set(updated);
        }
        this.loadPacks();
      },
      error: (error: HttpErrorResponse) => {
        this.fail(error);
        if (token === this.detailRequest) {
          this.loadDetail(pack.packDefinitionId);
        }
        this.loadPacks();
        this.loadTemplates(); // a template retired meanwhile is a common reason for the refusal
      },
    });
  }

  // ---- messages ---------------------------------------------------------------------------------------

  fail(error: HttpErrorResponse): void {
    this.saving.set(false);
    this.successMessage.set(null);
    this.errorMessage.set(
      typeof error.error === 'string' && error.error ? error.error : error.message || 'The pack request failed.',
    );
  }

  clearMessages(): void {
    this.errorMessage.set(null);
    this.successMessage.set(null);
  }
}

function toPool(collections: CatalogCollection[], lists: CatalogTemplate[][]): PoolTemplate[] {
  return lists.flatMap((templates, index) =>
    templates.map((template) => ({
      templateId: template.templateId,
      label: `${template.displayName} (${template.templateCode})${template.rarity ? ' · ' + template.rarity : ''}`,
      collectionName: collections[index].name,
      published: template.publishStatus === 'PUBLISHED' && collections[index].releaseStatus === 'PUBLISHED',
    })),
  );
}
