import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { MyBrands } from './my-brands';

describe('My Brands', () => {
  it('shows each brand once with all the roles held on it', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: Router, useValue: {} }],
    });
    const component = TestBed.runInInjectionContext(() => new MyBrands());
    const http = TestBed.inject(HttpTestingController);
    const brand = { brandId: 'a', brandCode: 'A', name: 'Alpha', licenseStatus: 'ACTIVE', createdAt: 'now' };
    const other = { ...brand, brandId: 'b', brandCode: 'B', name: 'Beta' };

    component.ngOnInit();
    http.expectOne('/api/v1/me/brands').flush([
      { ...brand, myRoleName: 'BRAND_EDITOR' },
      { ...other, myRoleName: 'BRAND_VIEWER' },
      { ...brand, myRoleName: 'BRAND_ADMIN' },
    ]);

    expect(component.rowData()).toEqual([
      { ...brand, myRoleNames: ['BRAND_ADMIN', 'BRAND_EDITOR'] },
      { ...other, myRoleNames: ['BRAND_VIEWER'] },
    ]);
    http.verify();
  });
});
