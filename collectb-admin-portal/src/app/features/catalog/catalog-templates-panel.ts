import { Component, computed, effect, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AgGridAngular } from 'ag-grid-angular';
import { ColDef, GridApi, GridReadyEvent, RowClickedEvent } from 'ag-grid-community';
import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { SelectModule } from 'primeng/select';
import { defaultColDef } from '../../core/grid-defaults';
import { CatalogTemplate } from '../../core/models';
import { templateActions } from './catalog-actions';
import { formatDateTime, STATUS_FILTER_OPTIONS } from './catalog-collections-panel';
import { mediaFileName } from './media-thumb';
import { RowActionsCell, ThumbnailCell, lifecycleStatusRenderer } from './catalog-grid-cells';
import { CatalogStore } from './catalog-store';

/** The selected collection's templates as a searchable, sortable grid. */
@Component({
  selector: 'app-templates-panel',
  imports: [AgGridAngular, FormsModule, ButtonModule, InputTextModule, SelectModule],
  templateUrl: './catalog-templates-panel.html',
  styleUrl: './catalog-panels.scss',
})
export class TemplatesPanel {
  readonly store = inject(CatalogStore);
  readonly search = signal('');
  readonly status = signal<string | null>(null);
  readonly statusOptions = STATUS_FILTER_OPTIONS;
  readonly defaultColDef = defaultColDef;
  private gridApi: GridApi<CatalogTemplate> | null = null;

  readonly visible = computed(() => {
    const term = this.search().trim().toLowerCase();
    const status = this.status();
    return this.store.templates().filter(
      (template) =>
        (!status || template.publishStatus === status) &&
        (!term || template.displayName.toLowerCase().includes(term) || template.templateCode.toLowerCase().includes(term)),
    );
  });

  readonly getRowId = (params: { data: CatalogTemplate }): string => params.data.templateId;

  readonly columnDefs: ColDef<CatalogTemplate>[] = [
    {
      colId: 'media',
      valueGetter: (params) => params.data?.mediaAssetId ?? null,
      headerName: '',
      width: 70,
      sortable: false,
      filter: false,
      resizable: false,
      cellRenderer: ThumbnailCell,
      cellRendererParams: {
        thumbs: this.store.thumbnails,
        assetIdOf: (template: CatalogTemplate) => template.mediaAssetId,
        nameOf: (assetId: string | null) => {
          const asset = this.store.mediaAssets().find((a) => a.mediaAssetId === assetId);
          return asset ? mediaFileName(asset.storageUri) : '';
        },
        contentTypeOf: (assetId: string | null) =>
          this.store.mediaAssets().find((asset) => asset.mediaAssetId === assetId)?.contentType ?? null,
      },
    },
    { field: 'templateCode', headerName: 'Code', flex: 1, minWidth: 130 },
    { field: 'displayName', headerName: 'Name', flex: 2, minWidth: 160 },
    { field: 'rarity', headerName: 'Rarity', width: 130 },
    { field: 'editionSize', headerName: 'Edition', width: 110, type: 'numericColumn' },
    { field: 'publishStatus', headerName: 'Status', width: 170, cellRenderer: lifecycleStatusRenderer },
    { field: 'updatedAt', headerName: 'Updated', width: 180, valueFormatter: formatDateTime },
    { field: 'reviewComment', headerName: 'Last review comment', flex: 2, minWidth: 160 },
    {
      colId: 'actions',
      valueGetter: (params) => params.data,
      headerName: 'Actions',
      width: 240,
      sortable: false,
      filter: false,
      resizable: false,
      pinned: 'right',
      cellRenderer: RowActionsCell,
      cellRendererParams: { actionsFor: (template: CatalogTemplate) => templateActions(this.store, template) },
    },
  ];

  constructor() {
    effect(() => {
      this.store.currentUser.me();
      this.store.brand();
      this.store.mediaAssets();
      this.gridApi?.refreshCells({ force: true });
    });
  }

  onGridReady(event: GridReadyEvent<CatalogTemplate>): void {
    this.gridApi = event.api;
  }

  /** Clicking a row (not one of its buttons) shows every field of the template. */
  onRowClicked(event: RowClickedEvent<CatalogTemplate>): void {
    if (event.data) {
      this.store.templateDetails.set(event.data);
    }
  }
}
