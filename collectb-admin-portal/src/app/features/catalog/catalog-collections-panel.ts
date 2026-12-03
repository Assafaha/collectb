import { Component, computed, effect, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AgGridAngular } from 'ag-grid-angular';
import {
  AllCommunityModule,
  ColDef,
  GridApi,
  GridReadyEvent,
  ModuleRegistry,
  RowClickedEvent,
  RowClassParams,
} from 'ag-grid-community';
import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { SelectModule } from 'primeng/select';
import { registerAgGridDarkTheme } from '../../core/ag-grid-theme';
import { defaultColDef } from '../../core/grid-defaults';
import { CatalogCollection } from '../../core/models';
import { collectionActions } from './catalog-actions';
import { RowActionsCell, lifecycleStatusRenderer } from './catalog-grid-cells';
import { CatalogStore } from './catalog-store';

ModuleRegistry.registerModules([AllCommunityModule]);
registerAgGridDarkTheme();

export const STATUS_FILTER_OPTIONS = [
  { label: 'All statuses', value: null },
  { label: 'Draft', value: 'DRAFT' },
  { label: 'Ready for review', value: 'READY_FOR_REVIEW' },
  { label: 'Changes requested', value: 'CHANGES_REQUESTED' },
  { label: 'Approved', value: 'APPROVED' },
  { label: 'Published', value: 'PUBLISHED' },
  { label: 'Retired', value: 'RETIRED' },
];

export const formatDateTime = (params: { value?: string | null }): string =>
  params.value ? new Date(params.value).toLocaleString() : '';

/** The brand's collections as a searchable, sortable grid; selecting a row shows its templates. */
@Component({
  selector: 'app-collections-panel',
  imports: [AgGridAngular, FormsModule, ButtonModule, InputTextModule, SelectModule],
  templateUrl: './catalog-collections-panel.html',
  styleUrl: './catalog-panels.scss',
})
export class CollectionsPanel {
  readonly store = inject(CatalogStore);
  readonly search = signal('');
  readonly status = signal<string | null>(null);
  readonly statusOptions = STATUS_FILTER_OPTIONS;
  readonly defaultColDef = defaultColDef;
  private gridApi: GridApi<CatalogCollection> | null = null;

  readonly visible = computed(() => {
    const term = this.search().trim().toLowerCase();
    const status = this.status();
    return this.store.collections().filter(
      (collection) =>
        (!status || collection.releaseStatus === status) &&
        (!term || collection.name.toLowerCase().includes(term) || collection.collectionCode.toLowerCase().includes(term)),
    );
  });

  readonly columnDefs: ColDef<CatalogCollection>[] = [
    { field: 'collectionCode', headerName: 'Code', flex: 1, minWidth: 120 },
    { field: 'name', headerName: 'Name', flex: 2, minWidth: 160 },
    { field: 'releaseStatus', headerName: 'Status', width: 170, cellRenderer: lifecycleStatusRenderer },
    { field: 'updatedAt', headerName: 'Updated', width: 180, valueFormatter: formatDateTime },
    { field: 'reviewComment', headerName: 'Last review comment', flex: 2, minWidth: 160 },
    {
      colId: 'actions',
      // the whole row is the value, so a reloaded row object re-renders the buttons
      valueGetter: (params) => params.data,
      headerName: 'Actions',
      width: 240,
      sortable: false,
      filter: false,
      resizable: false,
      pinned: 'right',
      cellRenderer: RowActionsCell,
      cellRendererParams: { actionsFor: (collection: CatalogCollection) => collectionActions(this.store, collection) },
    },
  ];

  readonly getRowId = (params: { data: CatalogCollection }): string => params.data.collectionId;

  readonly rowClass = (params: RowClassParams<CatalogCollection>): string | undefined =>
    params.data?.collectionId === this.store.selectedCollection()?.collectionId ? 'catalog-row-selected' : undefined;

  constructor() {
    // permissions load asynchronously, and the selection changes outside the grid: redraw so both show up
    effect(() => {
      this.store.currentUser.me();
      this.store.brand();
      this.gridApi?.refreshCells({ columns: ['actions'], force: true });
    });
    effect(() => {
      this.store.selectedCollection();
      this.gridApi?.redrawRows();
    });
  }

  onGridReady(event: GridReadyEvent<CatalogCollection>): void {
    this.gridApi = event.api;
  }

  /** A row click selects the collection, which shows its templates below; details are in the row's menu. */
  onRowClicked(event: RowClickedEvent<CatalogCollection>): void {
    this.store.selectCollection(event.data ?? null);
  }
}
