import { Component } from '@angular/core';
import { ICellRendererAngularComp } from 'ag-grid-angular';
import { ICellRendererParams } from 'ag-grid-community';
import { BrandUserRow } from '../../core/brand-user-rows';

interface EditAccessParams extends ICellRendererParams<BrandUserRow> {
  onEdit: (userId: string) => void;
}

@Component({
  selector: 'app-edit-access-cell-renderer',
  template: `<button type="button" (click)="edit()">Edit roles</button>`,
  styles: [`
    button {
      background: transparent; color: inherit; cursor: pointer; border-radius: 6px; padding: 0.25rem 0.65rem;
      border: 1px solid color-mix(in srgb, currentColor 33%, transparent);
    }
    button:hover { background: color-mix(in srgb, currentColor 8%, transparent); border-color: currentColor; }
  `],
})
export class EditAccessCellRenderer implements ICellRendererAngularComp {
  private params!: EditAccessParams;

  agInit(params: EditAccessParams): void {
    this.params = params;
  }

  refresh(params: EditAccessParams): boolean {
    this.params = params;
    return true;
  }

  edit(): void {
    this.params.onEdit(this.params.data!.userId);
  }
}
