import { Component, computed, effect, inject } from '@angular/core';
import { AgGridAngular } from 'ag-grid-angular';
import { ColDef, GridApi, GridReadyEvent } from 'ag-grid-community';
import { defaultColDef } from '../../core/grid-defaults';
import { RowAction, collectionActions, queueActions, templateActions } from './catalog-actions';
import { formatDateTime } from './catalog-collections-panel';
import { RowActionsCell, lifecycleStatusRenderer } from './catalog-grid-cells';
import { CatalogStore } from './catalog-store';

interface QueueRow {
  id: string;
  actions: RowAction[];
  kind: 'Collection' | 'Template';
  code: string;
  name: string;
  context: string;
  status: string;
  updatedAt: string;
}

const WAITING = ['READY_FOR_REVIEW', 'APPROVED'];

/** Everything waiting for a decision: submitted items to review and approved items to publish. */
@Component({
  selector: 'app-review-queue',
  imports: [AgGridAngular],
  templateUrl: './review-queue.html',
  styleUrl: './catalog-panels.scss',
})
export class ReviewQueue {
  readonly store = inject(CatalogStore);
  readonly defaultColDef = defaultColDef;
  private gridApi: GridApi<QueueRow> | null = null;

  readonly rows = computed<QueueRow[]>(() => {
    this.store.currentUser.me();
    const collections: QueueRow[] = this.store
      .collections()
      .filter((collection) => WAITING.includes(collection.releaseStatus))
      .map((collection) => ({
        id: `c-${collection.collectionId}`,
        actions: queueActions(collectionActions(this.store, collection)),
        kind: 'Collection',
        code: collection.collectionCode,
        name: collection.name,
        context: '',
        status: collection.releaseStatus,
        updatedAt: collection.updatedAt,
      }));
    const templates: QueueRow[] = this.store
      .allTemplates()
      .filter(({ template }) => WAITING.includes(template.publishStatus))
      .map(({ collection, template }) => ({
        id: `t-${template.templateId}`,
        actions: queueActions(templateActions(this.store, template)),
        kind: 'Template',
        code: template.templateCode,
        name: template.displayName,
        context: collection.name,
        status: template.publishStatus,
        updatedAt: template.updatedAt,
      }));
    // an item nobody here can act on (for example waiting for a publisher) is not this user's to handle
    return [...collections, ...templates].filter((row) => row.actions.length > 0);
  });

  readonly getRowId = (params: { data: QueueRow }): string => params.data.id;

  readonly columnDefs: ColDef<QueueRow>[] = [
    { field: 'kind', headerName: 'Kind', width: 120 },
    { field: 'code', headerName: 'Code', flex: 1, minWidth: 130 },
    { field: 'name', headerName: 'Name', flex: 2, minWidth: 160 },
    { field: 'context', headerName: 'Collection', flex: 1, minWidth: 140 },
    { field: 'status', headerName: 'Status', width: 170, cellRenderer: lifecycleStatusRenderer },
    { field: 'updatedAt', headerName: 'Updated', width: 180, valueFormatter: formatDateTime, sort: 'desc' },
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
      cellRendererParams: { actionsFor: (row: QueueRow) => row.actions },
    },
  ];

  constructor() {
    effect(() => {
      this.store.currentUser.me();
      this.rows();
      this.gridApi?.refreshCells({ columns: ['actions'], force: true });
    });
  }

  onGridReady(event: GridReadyEvent<QueueRow>): void {
    this.gridApi = event.api;
  }

}
