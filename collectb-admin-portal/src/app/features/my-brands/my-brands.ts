import { Component, OnInit, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { AgGridAngular } from 'ag-grid-angular';
import { AllCommunityModule, ColDef, ModuleRegistry } from 'ag-grid-community';
import { BrandPortalApiService } from '../../core/api.service';
import { MyBrandAccess } from '../../core/models';
import { defaultColDef, licenseStatusCellRenderer } from '../../core/grid-defaults';
import { registerAgGridTheme } from '../../core/ag-grid-theme';

ModuleRegistry.registerModules([AllCommunityModule]);
registerAgGridTheme();

/** One grid row: a brand with every role the user holds on it. */
export type MyBrandRow = Omit<MyBrandAccess, 'myRoleName'> & { myRoleNames: string[] };

/** "My Brands" landing screen: lists every brand the logged-in user holds a BRAND-scoped role
 *  on (via GET /api/v1/me/brands), and lets them drill into one to manage its users. */
@Component({
  selector: 'app-my-brands',
  imports: [AgGridAngular],
  templateUrl: './my-brands.html',
  styleUrl: './my-brands.scss',
})
export class MyBrands implements OnInit {
  private readonly api = inject(BrandPortalApiService);
  private readonly router = inject(Router);

  readonly rowData = signal<MyBrandRow[]>([]);
  readonly loading = signal(true);

  readonly defaultColDef = defaultColDef;
  readonly columnDefs: ColDef<MyBrandRow>[] = [
    { field: 'brandCode', headerName: 'Code', flex: 1 },
    { field: 'name', headerName: 'Name', flex: 2 },
    { field: 'licenseStatus', headerName: 'License status', flex: 1, cellRenderer: licenseStatusCellRenderer },
    {
      field: 'myRoleNames',
      headerName: 'My roles',
      flex: 2,
      valueFormatter: (p) => p.value?.join(', ') ?? '',
      tooltipValueGetter: (p) => p.data?.myRoleNames.join(', '),
    },
    { field: 'createdAt', headerName: 'Created at', flex: 1 },
  ];

  ngOnInit(): void {
    this.api.getMyBrands().subscribe({
      next: (brands) => {
        this.rowData.set(groupByBrand(brands));
        this.loading.set(false);
      },
      error: () => this.loading.set(false),
    });
  }

  onRowClicked(brandId: string | undefined): void {
    if (!brandId) {
      return;
    }
    this.router.navigate(['/brands', brandId]);
  }
}

/** The API returns one entry per role grant, so a brand with two roles arrives twice. */
function groupByBrand(grants: MyBrandAccess[]): MyBrandRow[] {
  const rows = new Map<string, MyBrandRow>();
  for (const { myRoleName, ...brand } of grants) {
    const row = rows.get(brand.brandId) ?? { ...brand, myRoleNames: [] };
    row.myRoleNames = [...new Set([...row.myRoleNames, myRoleName])].sort();
    rows.set(brand.brandId, row);
  }
  return [...rows.values()];
}
