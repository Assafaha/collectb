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
