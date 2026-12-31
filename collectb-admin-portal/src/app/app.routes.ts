import { Routes, provideRouter, withRouterConfig } from '@angular/router';
import { authGuard } from './core/auth.guard';
import { adminGuard } from './core/admin.guard';
import { usersGuard } from './core/users.guard';
import { auditLogGuard, rolePermissionsGuard, rolesGuard } from './core/roles.guard';

/** The router as the app runs it: brand sections are child routes that read their parent's brandId. */
export const provideAppRouter = (appRoutes: Routes) =>
  provideRouter(appRoutes, withRouterConfig({ paramsInheritanceStrategy: 'always' }));

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'my-brands' },
  {
    path: 'callback',
    loadComponent: () => import('./features/callback/callback').then((m) => m.Callback),
  },
  {
    path: 'my-brands',
    canActivate: [authGuard],
    loadComponent: () => import('./features/my-brands/my-brands').then((m) => m.MyBrands),
  },
  {
    path: 'help',
    canActivate: [authGuard],
    loadComponent: () => import('./features/help/help').then((m) => m.Help),
  },
  {
    path: 'help/:guideId',
    canActivate: [authGuard],
    loadComponent: () => import('./features/help/help').then((m) => m.Help),
  },
  {
    path: 'users',
    canActivate: [authGuard, usersGuard],
    loadComponent: () => import('./features/users/users').then((m) => m.Users),
  },
  {
    path: 'roles',
    canActivate: [authGuard, rolesGuard],
    loadComponent: () => import('./features/roles/roles').then((m) => m.Roles),
  },
  {
    path: 'role-permissions',
    canActivate: [authGuard, rolePermissionsGuard],
    loadComponent: () =>
      import('./features/role-permissions/role-permissions').then((m) => m.RolePermissions),
  },
  {
    path: 'permissions',
    canActivate: [authGuard, rolePermissionsGuard],
    loadComponent: () => import('./features/permissions/permissions').then((m) => m.Permissions),
  },
  {
    path: 'audit-log',
    canActivate: [authGuard, auditLogGuard],
    loadComponent: () => import('./features/audit-log/audit-log').then((m) => m.AuditLog),
  },
  {
    path: 'brands/:brandId',
    canActivate: [authGuard],
    loadComponent: () => import('./features/brand-shell/brand-shell').then((m) => m.BrandShell),
    children: [
      {
        path: '',
        loadComponent: () =>
          import('./features/brand-detail/brand-detail').then((m) => m.BrandDetail),
      },
      {
        path: 'catalog',
        loadComponent: () => import('./features/catalog/catalog').then((m) => m.Catalog),
      },
      {
        path: 'rarities',
        loadComponent: () => import('./features/rarities/rarities').then((m) => m.Rarities),
      },
      {
        path: 'packs',
        loadComponent: () => import('./features/packs/packs').then((m) => m.Packs),
      },
    ],
  },
  {
    path: 'admin/brands',
    canActivate: [authGuard, adminGuard],
    loadComponent: () =>
      import('./features/admin/admin-brands/admin-brands').then((m) => m.AdminBrands),
  },
  {
    path: 'admin/brands/:brandId',
    canActivate: [authGuard, adminGuard],
    loadComponent: () =>
      import('./features/admin/admin-brand-detail/admin-brand-detail').then((m) => m.AdminBrandDetail),
  },
];
