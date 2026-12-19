import { Component, OnInit, inject } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { AgGridAngular } from 'ag-grid-angular';
import { ColDef, RowClickedEvent } from 'ag-grid-community';
import { ConfirmationService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { MessageModule } from 'primeng/message';
import { StepUpPrompt } from '../../core/step-up-prompt';
import { defaultColDef } from '../../core/grid-defaults';
import { PackSummary } from '../../core/models';
import { formatDateTime } from '../catalog/catalog-collections-panel';
import { lifecycleStatusRenderer } from '../catalog/catalog-grid-cells';
import { PackDetailsDialog } from './pack-details-dialog';
import { PackFormDialog } from './pack-form-dialog';
import { formatPrice } from './pack-money';
import { PackStore } from './pack-store';

/** A brand's pack definitions: the list, and the dialogs to build, review and publish them. */
@Component({
  selector: 'app-packs',
  imports: [
    AgGridAngular,
    ButtonModule,
    ConfirmDialogModule,
    MessageModule,
    StepUpPrompt,
    PackFormDialog,
    PackDetailsDialog,
  ],
  providers: [PackStore, ConfirmationService],
  templateUrl: './packs.html',
  styleUrl: '../catalog/catalog-panels.scss',
})
export class Packs implements OnInit {
  readonly store = inject(PackStore);
  private readonly route = inject(ActivatedRoute);
  readonly defaultColDef = defaultColDef;
  brandId = '';

  readonly getRowId = (params: { data: PackSummary }): string => params.data.packDefinitionId;

  readonly columnDefs: ColDef<PackSummary>[] = [
    { field: 'name', headerName: 'Name', flex: 2, minWidth: 180 },
    {
      field: 'priceMinor',
      headerName: 'Price',
      width: 140,
      type: 'numericColumn',
      valueFormatter: (params) => (params.data ? formatPrice(params.data.priceMinor, params.data.currency) : ''),
    },
    { field: 'status', headerName: 'Status', width: 190, cellRenderer: lifecycleStatusRenderer },
    { field: 'saleStartsAt', headerName: 'Sale starts', width: 180, valueFormatter: formatDateTime },
    { field: 'saleEndsAt', headerName: 'Sale ends', width: 180, valueFormatter: formatDateTime },
    { field: 'updatedAt', headerName: 'Updated', width: 180, valueFormatter: formatDateTime },
  ];

  ngOnInit(): void {
    this.brandId = this.route.snapshot.paramMap.get('brandId') ?? '';
    this.store.init(this.brandId);
  }

  onRowClicked(event: RowClickedEvent<PackSummary>): void {
    if (event.data) {
      this.store.openDetail(event.data.packDefinitionId);
    }
  }

  /** Keyboard users open a row with Enter. */
  onCellKeyDown(event: { event?: Event | null; data?: PackSummary }): void {
    if ((event.event as KeyboardEvent | undefined)?.key === 'Enter' && event.data) {
      this.store.openDetail(event.data.packDefinitionId);
    }
  }
}
