import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute } from '@angular/router';
import { CurrentUserService } from '../../core/current-user.service';
import { Me } from '../../core/models';
import { BrandDetail } from './brand-detail';

describe('Team access tab', () => {
  let component: BrandDetail;
  let http: HttpTestingController;
  const users = '/api/v1/brands/brand/users';
  const assignment = {
    roleAssignmentId: 'a1',
    userId: 'u1',
    userEmail: 'member@example.com',
    userDisplayName: 'Member',
    roleName: 'BRAND_VIEWER',
    assignedAt: '2026-12-01T00:00:00Z',
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => 'brand' } } } },
      ],
    });
    component = TestBed.runInInjectionContext(() => new BrandDetail());
    http = TestBed.inject(HttpTestingController);
    component.ngOnInit();
    http.expectOne(users).flush([assignment]);
    http.expectOne(`${users}/assignable-roles`).flush(['BRAND_ADMIN', 'BRAND_ISSUER', 'BRAND_VIEWER']);
    TestBed.inject(CurrentUserService).me.set({ userId: 'me', email: 'Me@example.com' } as Me);
  });

  afterEach(() => http.verify());

  it('offers a listed user only the roles they do not hold', () => {
    component.openDialog('u1');
    expect(component.editingUser()?.userEmail).toBe('member@example.com');
    expect(component.roleOptions()).toEqual(['BRAND_ADMIN', 'BRAND_ISSUER']);
    expect(component.selfGrantNote()).toBeNull();
  });

  it('does not offer the issuer role to yourself, and says why', () => {
    component.openDialog();
    component.grantEmail = 'new@example.com';
    component.grantRoleName = 'BRAND_ISSUER';
    component.grantEmail = ' me@example.com ';
    expect(component.roleOptions()).toEqual(['BRAND_ADMIN', 'BRAND_VIEWER']);
    expect(component.grantRoleName).toBeNull();
    expect(component.selfGrantNote()).toContain('BRAND_ISSUER');
  });

  it('keeps the edit dialog open after adding a role', () => {
    component.openDialog('u1');
    component.grantRoleName = 'BRAND_ADMIN';
    component.grant();
    const request = http.expectOne(users);
    expect(request.request.body).toEqual({ email: 'member@example.com', roleName: 'BRAND_ADMIN' });
    request.flush({});
    http.expectOne(users).flush([assignment, { ...assignment, roleAssignmentId: 'a2', roleName: 'BRAND_ADMIN' }]);
    expect(component.dialogVisible()).toBe(true);
    expect(component.roleOptions()).toEqual(['BRAND_ISSUER']);
  });

  it('closes the edit dialog once the last role is revoked', () => {
    component.openDialog('u1');
    component.revoke('a1');
    http.expectOne(`${users}/a1/revoke`).flush(null);
    http.expectOne(users).flush([]);
    expect(component.dialogVisible()).toBe(false);
    expect(component.successMessage()).toBe('Revoked BRAND_VIEWER from member@example.com');
  });

  it('closes the dialog after adding someone new', () => {
    component.openDialog();
    component.grantEmail = ' new@example.com ';
    component.grantRoleName = 'BRAND_VIEWER';
    component.grant();
    const request = http.expectOne(users);
    expect(request.request.body).toEqual({ email: 'new@example.com', roleName: 'BRAND_VIEWER' });
    request.flush({});
    http.expectOne(users).flush([assignment]);
    expect(component.dialogVisible()).toBe(false);
  });

  it('keeps the dialog open and shows why a grant failed', () => {
    component.openDialog();
    component.grantEmail = 'nobody@example.com';
    component.grantRoleName = 'BRAND_VIEWER';
    component.grant();
    http.expectOne(users).flush('No such user', { status: 404, statusText: 'Not Found' });
    expect(component.dialogVisible()).toBe(true);
    expect(component.dialogErrorMessage()).toBe('No such user');
  });

  it('keeps a late failure out of a dialog opened afterwards', () => {
    component.openDialog();
    component.grantEmail = 'nobody@example.com';
    component.grantRoleName = 'BRAND_VIEWER';
    component.grant();
    const late = http.expectOne(users);
    component.openDialog('u1');
    late.flush('No such user', { status: 404, statusText: 'Not Found' });
    expect(component.dialogErrorMessage()).toBeNull();
    expect(component.errorMessage()).toBe('No such user');
  });
});
