import { Component } from '@angular/core';
import { ICellRendererAngularComp } from 'ag-grid-angular';
import { ICellRendererParams } from 'ag-grid-community';
import { Permission } from '../../core/models';

export interface PermissionActionsCellRendererParams extends ICellRendererParams<Permission> {
  onEdit: (permission: Permission) => void;
  onDelete: (permission: Permission) => void;
}

/** AG Grid cell renderer for the Permissions table's "Edit"/"Delete" action column. */
@Component({
  selector: 'app-permission-actions-cell-renderer',
  template: `
    <button type="button" class="edit-btn" (click)="edit()">Edit</button>
    <button type="button" class="delete-btn" (click)="delete()">Delete</button>
  `,
  styles: [
    `
      button {
        border-radius: 6px;
        padding: 0.25rem 0.65rem;
        font-size: 0.8rem;
        font-weight: 600;
        cursor: pointer;
        transition: background 0.12s ease, border-color 0.12s ease;
        margin-right: 0.4rem;
      }
      .edit-btn {
        background: transparent;
        color: var(--cb-info-text);
        border: 1px solid color-mix(in srgb, var(--cb-info-text) 33%, transparent);
      }
      .edit-btn:hover {
        background: var(--cb-info-soft);
        border-color: var(--cb-info-text);
      }
      .delete-btn {
        background: transparent;
        color: var(--cb-danger-text);
        border: 1px solid color-mix(in srgb, var(--cb-danger-text) 33%, transparent);
      }
      .delete-btn:hover {
        background: var(--cb-danger-soft);
        border-color: var(--cb-danger);
      }
    `,
  ],
})
export class PermissionActionsCellRenderer implements ICellRendererAngularComp {
  private params!: PermissionActionsCellRendererParams;

  agInit(params: PermissionActionsCellRendererParams): void {
    this.params = params;
  }

  refresh(): boolean {
    return false;
  }

  edit(): void {
    this.params.onEdit(this.params.data!);
  }

  delete(): void {
    this.params.onDelete(this.params.data!);
  }
}
