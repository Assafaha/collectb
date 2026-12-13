import { Component } from '@angular/core';
import { ICellRendererAngularComp } from 'ag-grid-angular';
import { ICellRendererParams } from 'ag-grid-community';

export interface ViewDetailsCellRendererParams extends ICellRendererParams {
  onView: (userId: string) => void;
}

/** AG Grid cell renderer for the Users table's "Details" column - opens the per-user roles and
 *  permissions dialog (see Users#openDetail). Always rendered (unlike RevokeCellRenderer): every
 *  row, including a brand-less/role-less user, is still a real platform_user worth inspecting. */
@Component({
  selector: 'app-view-details-cell-renderer',
  template: `<button type="button" class="details-btn" (click)="view()">Details</button>`,
  styles: [
    `
      .details-btn {
        background: transparent;
        color: var(--cb-info-text);
        border: 1px solid color-mix(in srgb, var(--cb-info-text) 33%, transparent);
        border-radius: 6px;
        padding: 0.25rem 0.65rem;
        font-size: 0.8rem;
        font-weight: 600;
        cursor: pointer;
        transition: background 0.12s ease, border-color 0.12s ease;
      }
      .details-btn:hover {
        background: var(--cb-info-soft);
        border-color: var(--cb-info-text);
      }
    `,
  ],
})
export class ViewDetailsCellRenderer implements ICellRendererAngularComp {
  private params!: ViewDetailsCellRendererParams;

  agInit(params: ViewDetailsCellRendererParams): void {
    this.params = params;
  }

  refresh(): boolean {
    return false;
  }

  view(): void {
    this.params.onView(this.params.data.userId);
  }
}
