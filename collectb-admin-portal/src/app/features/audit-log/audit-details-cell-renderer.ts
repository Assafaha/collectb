import { Component } from '@angular/core';
import { ICellRendererAngularComp } from 'ag-grid-angular';
import { ICellRendererParams } from 'ag-grid-community';
import { AuditEntry } from '../../core/audit-api.service';

export interface AuditDetailsCellRendererParams extends ICellRendererParams<AuditEntry> {
  onOpen: (entry: AuditEntry) => void;
}

/** AG Grid cell renderer for the audit log's "Details" button. */
@Component({
  selector: 'app-audit-details-cell-renderer',
  template: `<button type="button" (click)="open()">Details</button>`,
  styles: [
    `
      button {
        border-radius: 6px;
        padding: 0.25rem 0.65rem;
        font-size: 0.8rem;
        font-weight: 600;
        cursor: pointer;
        background: transparent;
        color: var(--cb-info-text);
        border: 1px solid color-mix(in srgb, var(--cb-info-text) 33%, transparent);
      }
      button:hover {
        background: var(--cb-info-soft);
        border-color: var(--cb-info-text);
      }
    `,
  ],
})
export class AuditDetailsCellRenderer implements ICellRendererAngularComp {
  private params!: AuditDetailsCellRendererParams;

  agInit(params: AuditDetailsCellRendererParams): void {
    this.params = params;
  }

  refresh(): boolean {
    return false;
  }

  open(): void {
    this.params.onOpen(this.params.data!);
  }
}
