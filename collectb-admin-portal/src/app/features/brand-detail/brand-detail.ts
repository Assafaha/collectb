import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { AgGridAngular } from 'ag-grid-angular';
import { AllCommunityModule, ColDef, ModuleRegistry } from 'ag-grid-community';
import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { SelectModule } from 'primeng/select';
import { Observable } from 'rxjs';
import { MessageModule } from 'primeng/message';
import { DialogModule } from 'primeng/dialog';
import { BrandPortalApiService } from '../../core/api.service';
import { BrandUserRow, groupBrandUsers } from '../../core/brand-user-rows';
import { EditAccessCellRenderer } from './edit-access-cell-renderer';
import { defaultColDef } from '../../core/grid-defaults';
import { registerAgGridTheme } from '../../core/ag-grid-theme';
import { AdminStepUpNotice } from '../../core/admin-step-up-notice';
import { CurrentUserService } from '../../core/current-user.service';
import { ISSUER_ROLE, SELF_ISSUER_NOTE } from '../../core/self-grant';

ModuleRegistry.registerModules([AllCommunityModule]);
registerAgGridTheme();

/** Team access tab of a brand: the "users with access" table. Access is added
 *  for someone new from the table's "Add access" button; a listed user's roles
 *  are added and revoked from the "Edit roles" button on their row.
 *  Only reachable/actionable for a caller who is the brand's own BRAND_ADMIN (or a platform
 *  admin) - the backend re-validates every action regardless of what this UI shows. */
@Component({
  selector: 'app-brand-detail',
  imports: [
    AdminStepUpNotice,
    AgGridAngular,
    FormsModule,
    ButtonModule,
    InputTextModule,
    SelectModule,
    MessageModule,
    DialogModule,
  ],
  templateUrl: './brand-detail.html',
  styleUrl: './brand-detail.scss',
})
export class BrandDetail implements OnInit {
  private readonly api = inject(BrandPortalApiService);
  private readonly route = inject(ActivatedRoute);
  private readonly currentUser = inject(CurrentUserService);

  private brandId = '';

  readonly users = signal<BrandUserRow[]>([]);
  readonly assignableRoles = signal<string[]>([]);
  readonly loading = signal(true);
  readonly successMessage = signal<string | null>(null);
  readonly errorMessage = signal<string | null>(null);

  readonly dialogVisible = signal(false);
  /** The user whose access is being edited; null when adding access for someone new. */
  private readonly editingUserId = signal<string | null>(null);
  readonly editingUser = computed(() => this.users().find((user) => user.userId === this.editingUserId()) ?? null);
  private readonly email = signal('');
  private readonly grantingSelf = computed(() => {
    const me = this.currentUser.me();
    const user = this.editingUser();
    if (!me) {
      return false;
    }
    return user ? user.userId === me.userId : this.email().trim().toLowerCase() === me.email.toLowerCase();
  });
  private readonly rolesNotHeld = computed(() => {
    const held = this.editingUser()?.assignments.map((assignment) => assignment.roleName) ?? [];
    return this.assignableRoles().filter((role) => !held.includes(role));
  });
  readonly roleOptions = computed(() =>
    this.rolesNotHeld().filter((role) => !(this.grantingSelf() && role === ISSUER_ROLE)),
  );
  /** Why a role is missing from the picker, when it was left out. */
  readonly selfGrantNote = computed(() =>
    this.grantingSelf() && this.rolesNotHeld().includes(ISSUER_ROLE) ? SELF_ISSUER_NOTE : null,
  );
  readonly confirmingRevokeId = signal<string | null>(null);
  readonly saving = signal(false);
  readonly dialogSuccessMessage = signal<string | null>(null);
  readonly dialogErrorMessage = signal<string | null>(null);
  /** Counts dialog openings, so a late answer never lands in a dialog opened after its request. */
  private opening = 0;

  get grantEmail(): string {
    return this.email();
  }
  set grantEmail(value: string) {
    this.email.set(value);
    if (this.grantRoleName && !this.roleOptions().includes(this.grantRoleName)) {
      this.grantRoleName = null;
    }
  }
  grantRoleName: string | null = null;

  readonly columnDefs: ColDef<BrandUserRow>[] = [
    { field: 'userEmail', headerName: 'Email', flex: 2 },
    { field: 'userDisplayName', headerName: 'Display name', flex: 1 },
    { field: 'roleName', headerName: 'Roles', flex: 1 },
    { field: 'assignedAt', headerName: 'Assigned at', flex: 1 },
    {
      headerName: '',
      flex: 1,
      cellRenderer: EditAccessCellRenderer,
      cellRendererParams: {
        onEdit: (userId: string) => this.openDialog(userId),
      },
    },
  ];

  readonly defaultColDef = defaultColDef;

  ngOnInit(): void {
    this.brandId = this.route.snapshot.paramMap.get('brandId')!;
    this.reload();
    this.api.getAssignableRoles(this.brandId).subscribe({
      next: (roles) => this.assignableRoles.set(roles),
      error: () => {
        // Not every viewer can grant/manage roles; leaving the picker empty is enough feedback.
      },
    });
  }

  private reload(): void {
    this.loading.set(true);
    this.api.getBrandUsers(this.brandId).subscribe({
      next: (users) => {
        this.users.set(groupBrandUsers(users));
        this.loading.set(false);
        // Their last role was revoked: there is nothing left to edit.
        if (this.editingUserId() && !this.editingUser()) {
          this.dialogVisible.set(false);
          this.successMessage.set(this.dialogSuccessMessage());
        }
      },
      error: () => this.loading.set(false),
    });
  }

  openDialog(userId: string | null = null): void {
    this.opening++;
    this.successMessage.set(null);
    this.errorMessage.set(null);
    this.dialogSuccessMessage.set(null);
    this.dialogErrorMessage.set(null);
    this.confirmingRevokeId.set(null);
    this.saving.set(false);
    this.editingUserId.set(userId);
    this.grantEmail = this.editingUser()?.userEmail ?? '';
    this.grantRoleName = null;
    this.dialogVisible.set(true);
  }

  grant(): void {
    const email = this.grantEmail.trim();
    const roleName = this.grantRoleName;
    if (!email || !roleName) {
      this.dialogErrorMessage.set(email ? 'Select a role' : 'Enter the user email');
      return;
    }
    this.save(
      this.api.grantBrandUser(this.brandId, { email, roleName }),
      `Granted ${roleName} to ${email}`,
      'Failed to grant access',
    );
  }

  revoke(roleAssignmentId: string): void {
    const user = this.editingUser();
    const assignment = user?.assignments.find((held) => held.roleAssignmentId === roleAssignmentId);
    if (!user || !assignment) {
      return;
    }
    this.save(
      this.api.revokeBrandUser(this.brandId, roleAssignmentId),
      `Revoked ${assignment.roleName} from ${user.userEmail}`,
      'Failed to revoke access',
    );
  }

  /** Runs a grant or revoke. A new user's dialog closes on success; an edit stays open. */
  private save(request: Observable<unknown>, done: string, failed: string): void {
    const opening = this.opening;
    this.saving.set(true);
    this.dialogSuccessMessage.set(null);
    this.dialogErrorMessage.set(null);
    request.subscribe({
      next: () => {
        if (opening === this.opening) {
          this.saving.set(false);
          this.confirmingRevokeId.set(null);
          this.grantRoleName = null;
          if (this.editingUserId() && this.dialogVisible()) {
            this.dialogSuccessMessage.set(done);
          } else {
            this.dialogVisible.set(false);
            this.successMessage.set(done);
          }
        }
        this.reload();
      },
      error: (err) => {
        const message = typeof err.error === 'string' && err.error ? err.error : failed;
        if (opening === this.opening && this.dialogVisible()) {
          this.saving.set(false);
          this.dialogErrorMessage.set(message);
        } else {
          this.errorMessage.set(message);
        }
      },
    });
  }
}
