import { TestBed } from '@angular/core/testing';
import { BrandPortalApiService } from './api.service';
import { CurrentUserService } from './current-user.service';
import { Me } from './models';

describe('Users screen access', () => {
  let service: CurrentUserService;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [{ provide: BrandPortalApiService, useValue: {} }] });
    service = TestBed.inject(CurrentUserService);
  });

  it('is not offered to a Brand Admin, who uses the brand Team access tab', () => {
    service.me.set({ roles: ['BRAND_ADMIN'], permissions: [] } as unknown as Me);
    expect(service.canManageUsers()).toBe(false);
  });

  it('is offered to a platform admin', () => {
    service.me.set({ roles: [], permissions: ['PLATFORM_IDENTITY:MANAGE'] } as unknown as Me);
    expect(service.canManageUsers()).toBe(true);
  });
});

describe('Audit log access', () => {
  it.each([
    ['a platform-wide role with the permission', true, ['AUDIT_EVENT:READ'], true],
    ['a brand role with the permission', false, ['AUDIT_EVENT:READ'], false],
    ['a platform-wide role without the permission', true, ['PLATFORM_IDENTITY:MANAGE'], false],
  ])('%s', (_who, platformWide, permissions, allowed) => {
    TestBed.configureTestingModule({ providers: [{ provide: BrandPortalApiService, useValue: {} }] });
    const service = TestBed.inject(CurrentUserService);
    service.me.set({ roles: [], permissions, platformWide } as unknown as Me);
    expect(service.canReadAuditLog()).toBe(allowed);
  });
});
