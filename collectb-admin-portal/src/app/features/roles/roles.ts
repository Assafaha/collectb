import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AgGridAngular } from 'ag-grid-angular';
import { AllCommunityModule, ColDef, ModuleRegistry } from 'ag-grid-community';
import { ButtonModule } from 'primeng/button';
import { CheckboxModule } from 'primeng/checkbox';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';
import { CurrentUserService } from '../../core/current-user.service';
import { RolesApiService } from '../../core/roles-api.service';
import { Role } from '../../core/models';
import { defaultColDef } from '../../core/grid-defaults';
import { registerAgGridTheme } from '../../core/ag-grid-theme';
import { AdminStepUpNotice } from '../../core/admin-step-up-notice';

ModuleRegistry.registerModules([AllCommunityModule]);
registerAgGridTheme();

/** Table of the role catalog, for PLATFORM_ADMIN and BRAND_EDITOR. Platform admins
 *  (PLATFORM_IDENTITY:MANAGE) can also add a new role; its permissions are then mapped on the
 *  Role permissions screen. */
@Component({
  selector: 'app-roles',
  imports: [AdminStepUpNotice, AgGridAngular, FormsModule, ButtonModule, CheckboxModule, DialogModule, InputTextModule, MessageModule],
  templateUrl: './roles.html',
})
export class Roles implements OnInit {
  private readonly api = inject(RolesApiService);
  private readonly currentUser = inject(CurrentUserService);

  readonly rows = signal<Role[]>([]);
  readonly loading = signal(true);
  readonly canAddRole = () => this.currentUser.canManageRolePermissions();

  readonly formVisible = signal(false);
  readonly formErrorMessage = signal<string | null>(null);
  formRoleName = '';
  formRoleType = '';
  formDescription = '';
  formPrivileged = false;

  readonly defaultColDef = defaultColDef;
  readonly columnDefs: ColDef<Role>[] = [
    { field: 'roleName', headerName: 'Role', flex: 1 },
    { field: 'roleType', headerName: 'Type', flex: 1 },
    { field: 'description', headerName: 'Description', flex: 3, valueFormatter: (p) => p.value ?? '—' },
    { field: 'privileged', headerName: 'Privileged', flex: 1, valueFormatter: (p) => (p.value ? 'Yes' : 'No') },
  ];

  ngOnInit(): void {
    this.reload();
  }

  private reload(): void {
    this.api.listRoles().subscribe({
      next: (rows) => {
        this.rows.set(rows);
        this.loading.set(false);
      },
      error: () => this.loading.set(false),
    });
  }

  openCreate(): void {
    this.formErrorMessage.set(null);
    this.formRoleName = '';
    this.formRoleType = '';
    this.formDescription = '';
    this.formPrivileged = false;
    this.formVisible.set(true);
  }

  closeForm(): void {
    this.formVisible.set(false);
  }

  save(): void {
    this.formErrorMessage.set(null);
    const roleName = this.formRoleName.trim().toUpperCase();
    const roleType = this.formRoleType.trim().toUpperCase();
    if (!roleName || !roleType) {
      this.formErrorMessage.set('Role name and role type are required');
      return;
    }
    this.api
      .createRole({
        roleName,
        roleType,
        description: this.formDescription.trim() || null,
        privileged: this.formPrivileged,
      })
      .subscribe({
        next: () => {
          this.formVisible.set(false);
          this.reload();
        },
        error: (err) => this.formErrorMessage.set(err.error ?? 'Failed to create role'),
      });
  }
}
