import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { ConfirmationService } from 'primeng/api';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { MessageModule } from 'primeng/message';
import { StepUpPrompt } from '../../core/step-up-prompt';
import { TabsModule } from 'primeng/tabs';
import { collectionActions, queueActions, templateActions } from './catalog-actions';
import { CatalogStore } from './catalog-store';
import { CollectionDetailsDialog } from './collection-details-dialog';
import { CollectionFormDialog } from './collection-form-dialog';
import { CollectionsPanel } from './catalog-collections-panel';
import { MediaLibrary } from './media-library';
import { MediaPreviewDialog } from './media-preview-dialog';
import { MediaThumbnailService } from './media-thumbnails';
import { MediaUploadDialog } from './media-upload-dialog';
import { ReviewDialog } from './review-dialog';
import { ReviewQueue } from './review-queue';
import { TemplateDetailsDialog } from './template-details-dialog';
import { TemplateFormDialog } from './template-form-dialog';
import { TemplatesPanel } from './catalog-templates-panel';

type CatalogTab = 'catalog' | 'media' | 'review';

/** A brand's catalog page: collections and templates, the media library and the review queue. */
@Component({
  selector: 'app-catalog',
  imports: [
    MessageModule,
    StepUpPrompt,
    TabsModule,
    ConfirmDialogModule,
    CollectionsPanel,
    TemplatesPanel,
    MediaLibrary,
    ReviewQueue,
    CollectionFormDialog,
    CollectionDetailsDialog,
    TemplateFormDialog,
    TemplateDetailsDialog,
    ReviewDialog,
    MediaUploadDialog,
    MediaPreviewDialog,
  ],
  providers: [MediaThumbnailService, CatalogStore, ConfirmationService],
  templateUrl: './catalog.html',
  styleUrl: './catalog.scss',
})
export class Catalog implements OnInit {
  readonly store = inject(CatalogStore);
  private readonly route = inject(ActivatedRoute);

  readonly tab = signal<CatalogTab>('catalog');
  brandId = '';

  /** Users who can approve or publish get the review queue. */
  readonly showReviewQueue = computed(() => {
    this.store.currentUser.me();
    return ['COLLECTION', 'TEMPLATE'].some(
      (resource) => this.store.can(`${resource}:APPROVE`) || this.store.can(`${resource}:PUBLISH`),
    );
  });

  /** Items this user can review or publish (the same rows as the review queue). */
  readonly waitingCount = computed(() => {
    this.store.currentUser.me();
    const waiting = ['READY_FOR_REVIEW', 'APPROVED'];
    return (
      this.store.collections().filter((c) => waiting.includes(c.releaseStatus) && queueActions(collectionActions(this.store, c)).length > 0).length +
      this.store.allTemplates().filter(({ template }) => waiting.includes(template.publishStatus) && queueActions(templateActions(this.store, template)).length > 0).length
    );
  });

  ngOnInit(): void {
    this.brandId = this.route.snapshot.paramMap.get('brandId') ?? '';
    this.store.init(this.brandId);
  }

  onTabChange(value: string | number | undefined): void {
    this.tab.set((value as CatalogTab) ?? 'catalog');
  }
}
