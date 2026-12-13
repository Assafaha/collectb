import { Component } from '@angular/core';
import { ICellRendererAngularComp } from 'ag-grid-angular';
import { ICellRendererParams } from 'ag-grid-community';
import { BrandUserRow } from '../../core/brand-user-rows';
import { BrandUser } from '../../core/models';

interface BrandRoleActionsParams extends ICellRendererParams<BrandUserRow> {
  onRevoke: (roleAssignmentId: string) => void;
}

@Component({
  selector: 'app-brand-role-actions-cell-renderer',
  template: `
    @for (assignment of assignments; track assignment.roleAssignmentId) {
      <button type="button" (click)="revoke(assignment.roleAssignmentId)">
        Revoke {{ assignment.roleName }}
      </button>
    }
  `,
  styles: [`
    :host { display: flex; flex-wrap: wrap; gap: 0.35rem; padding: 0.25rem 0; }
    button {
      background: transparent; color: var(--cb-danger-text); border: 1px solid color-mix(in srgb, var(--cb-danger-text) 33%, transparent);
      border-radius: 6px; padding: 0.25rem 0.65rem; cursor: pointer;
    }
    button:hover { background: var(--cb-danger-soft); border-color: var(--cb-danger); }
  `],
})
export class BrandRoleActionsCellRenderer implements ICellRendererAngularComp {
  assignments: BrandUser[] = [];
  private params!: BrandRoleActionsParams;

  agInit(params: BrandRoleActionsParams): void {
    this.params = params;
    this.assignments = params.data?.assignments ?? [];
  }

  refresh(params: BrandRoleActionsParams): boolean {
    this.agInit(params);
    return true;
  }

  revoke(roleAssignmentId: string): void {
    this.params.onRevoke(roleAssignmentId);
  }
}
