import { Component, computed, signal } from '@angular/core';
import { ICellRendererAngularComp } from 'ag-grid-angular';
import { ICellRendererParams } from 'ag-grid-community';
import { MenuItem } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { MenuModule } from 'primeng/menu';
import { MediaThumb } from './media-thumb';
import { MediaThumbnailService } from './media-thumbnails';
import { RowAction } from './catalog-actions';

const STATUS_BADGE_CLASS: Record<string, string> = {
  DRAFT: 'cb-badge-neutral',
  READY_FOR_REVIEW: 'cb-badge-warning',
  CHANGES_REQUESTED: 'cb-badge-danger',
  APPROVED: 'cb-badge-neutral',
  PUBLISHED: 'cb-badge-success',
  RETIRED: 'cb-badge-neutral',
};

/** Renders a lifecycle status as a coloured pill; the label has the underscores removed. */
export function lifecycleStatusRenderer(params: { value?: string }): string {
  const status = params.value ?? '';
  const badgeClass = STATUS_BADGE_CLASS[status] ?? 'cb-badge-neutral';
  return `<span class="cb-badge ${badgeClass}">${status.replaceAll('_', ' ')}</span>`;
}

interface RowActionsParams<T> extends ICellRendererParams<T> {
  actionsFor: (row: T) => RowAction[];
}

/** The row's main action as a button and the remaining actions in an overflow menu. */
@Component({
  selector: 'app-row-actions-cell',
  imports: [ButtonModule, MenuModule],
  template: `
    @if (primary(); as main) {
      <p-button size="small" [label]="main.label" [icon]="main.icon ?? ''" [severity]="main.severity ?? null"
        [disabled]="!!main.disabled" [attr.title]="main.hint ?? null" (onClick)="$event.stopPropagation(); main.run()" />
    }
    @if (items().length > 0) {
      <p-button size="small" icon="pi pi-ellipsis-v" severity="secondary" [text]="true" aria-label="More actions"
        (onClick)="$event.stopPropagation(); menu.toggle($event)" />
      <p-menu #menu [model]="items()" [popup]="true" appendTo="body" />
    }
  `,
  styles: [`:host { display: inline-flex; align-items: center; gap: 0.25rem; height: 100%; }`],
})
export class RowActionsCell implements ICellRendererAngularComp {
  private readonly actions = signal<RowAction[]>([]);
  readonly primary = computed(() => this.actions().find((action) => !action.disabled) ?? this.actions()[0] ?? null);
  readonly items = computed<MenuItem[]>(() =>
    this.actions()
      .filter((action) => action !== this.primary())
      .map((action) => ({
        label: action.label,
        icon: action.icon,
        disabled: action.disabled,
        title: action.hint,
        command: () => action.run(),
      })),
  );

  agInit(params: RowActionsParams<unknown>): void {
    this.actions.set(params.data ? params.actionsFor(params.data) : []);
  }

  refresh(params: RowActionsParams<unknown>): boolean {
    this.agInit(params);
    return true;
  }
}

interface ThumbnailParams extends ICellRendererParams {
  thumbs: MediaThumbnailService;
  assetIdOf: (row: unknown) => string | null;
  contentTypeOf: (assetId: string | null) => string | null;
}

@Component({
  selector: 'app-thumbnail-cell',
  imports: [MediaThumb],
  template: `<app-media-thumb [assetId]="assetId()" [thumbs]="thumbs" [contentType]="contentType()" />`,
  styles: [`:host { display: inline-flex; align-items: center; height: 100%; --thumb-size: 34px; }`],
})
export class ThumbnailCell implements ICellRendererAngularComp {
  thumbs!: MediaThumbnailService;
  readonly assetId = signal<string | null>(null);
  readonly contentType = signal<string | null>(null);

  agInit(params: ThumbnailParams): void {
    this.thumbs = params.thumbs;
    const id = params.data ? params.assetIdOf(params.data) : null;
    this.assetId.set(id);
    this.contentType.set(params.contentTypeOf(id));
  }

  refresh(params: ThumbnailParams): boolean {
    this.agInit(params);
    return true;
  }
}
