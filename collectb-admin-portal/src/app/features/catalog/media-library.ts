import { Component, effect, inject } from '@angular/core';
import { AgGridAngular } from 'ag-grid-angular';
import { ColDef, GridApi, GridReadyEvent } from 'ag-grid-community';
import { ButtonModule } from 'primeng/button';
import { defaultColDef } from '../../core/grid-defaults';
import { CatalogMediaAsset } from '../../core/models';
import { formatDateTime } from './catalog-collections-panel';
import { ThumbnailCell } from './catalog-grid-cells';
import { CatalogStore } from './catalog-store';
import { mediaFileName } from './media-thumb';

const formatSize = (params: { value?: number | null }): string => {
  const bytes = params.value;
  if (bytes == null) {
    return '';
  }
  return bytes >= 1048576 ? `${(bytes / 1048576).toFixed(2)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`;
};

/** The brand's registered media assets with a preview, and the entry point to upload new ones. */
@Component({
  selector: 'app-media-library',
  imports: [AgGridAngular, ButtonModule],
  templateUrl: './media-library.html',
  styleUrl: './catalog-panels.scss',
})
export class MediaLibrary {
  readonly store = inject(CatalogStore);
  readonly defaultColDef = defaultColDef;
  private gridApi: GridApi<CatalogMediaAsset> | null = null;

  readonly getRowId = (params: { data: CatalogMediaAsset }): string => params.data.mediaAssetId;

  readonly columnDefs: ColDef<CatalogMediaAsset>[] = [
    {
      colId: 'preview',
      headerName: '',
      width: 80,
      sortable: false,
      filter: false,
      resizable: false,
      cellRenderer: ThumbnailCell,
      cellRendererParams: {
        thumbs: this.store.thumbnails,
        assetIdOf: (asset: CatalogMediaAsset) => asset.mediaAssetId,
        nameOf: (assetId: string | null) => {
          const asset = this.store.mediaAssets().find((a) => a.mediaAssetId === assetId);
          return asset ? mediaFileName(asset.storageUri) : '';
        },
        contentTypeOf: (assetId: string | null) =>
          this.store.mediaAssets().find((asset) => asset.mediaAssetId === assetId)?.contentType ?? null,
      },
    },
    {
      headerName: 'File',
      flex: 2,
      minWidth: 200,
      valueGetter: (params) => (params.data ? mediaFileName(params.data.storageUri) : ''),
    },
    { field: 'assetType', headerName: 'Type', width: 130 },
    { field: 'contentType', headerName: 'Content type', width: 160 },
    { field: 'fileSizeBytes', headerName: 'Size', width: 110, type: 'numericColumn', valueFormatter: formatSize },
    {
      headerName: 'Used by',
      width: 120,
      type: 'numericColumn',
      valueGetter: (params) => (params.data ? (this.store.mediaUsage().get(params.data.mediaAssetId) ?? 0) : 0),
      valueFormatter: (params) => `${params.value} template${params.value === 1 ? '' : 's'}`,
    },
    { field: 'createdAt', headerName: 'Uploaded', width: 180, valueFormatter: formatDateTime },
  ];

  constructor() {
    effect(() => {
      this.store.mediaUsage();
      this.store.mediaAssets();
      this.gridApi?.refreshCells({ force: true });
    });
  }

  onGridReady(event: GridReadyEvent<CatalogMediaAsset>): void {
    this.gridApi = event.api;
  }
}
