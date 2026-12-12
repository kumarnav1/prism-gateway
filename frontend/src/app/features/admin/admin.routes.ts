import { Routes } from '@angular/router';

export const ADMIN_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'overview' },
  { path: 'overview', title: 'Overview · Prism', loadComponent: () => import('./overview.component').then((m) => m.AdminOverviewComponent) },
  { path: 'requests', title: 'Requests · Prism', loadComponent: () => import('./requests.component').then((m) => m.AdminRequestsComponent) },
  { path: 'cache', title: 'Cache · Prism', loadComponent: () => import('./cache.component').then((m) => m.AdminCacheComponent) },
  { path: 'keys', title: 'Keys · Prism', loadComponent: () => import('./keys/keys.component').then((m) => m.AdminKeysComponent) },
  { path: 'providers', title: 'Providers & Chaos · Prism', loadComponent: () => import('./providers.component').then((m) => m.AdminProvidersComponent) },
  { path: 'routing', title: 'Routing · Prism', loadComponent: () => import('./routing.component').then((m) => m.AdminRoutingComponent) },
  { path: 'playground', title: 'Playground · Prism', loadComponent: () => import('./playground-page.component').then((m) => m.AdminPlaygroundComponent) },
];
