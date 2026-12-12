import { Routes } from '@angular/router';

export const TEAM_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'dashboard' },
  { path: 'dashboard', title: 'Dashboard · Prism', loadComponent: () => import('./dashboard.component').then((m) => m.TeamDashboardComponent) },
  { path: 'activity', title: 'Activity · Prism', loadComponent: () => import('./activity.component').then((m) => m.TeamActivityComponent) },
  { path: 'models', title: 'Models · Prism', loadComponent: () => import('./models.component').then((m) => m.TeamModelsComponent) },
  { path: 'playground', title: 'Playground · Prism', loadComponent: () => import('./playground-page.component').then((m) => m.TeamPlaygroundComponent) },
  { path: 'limits', title: 'My Limits · Prism', loadComponent: () => import('./limits.component').then((m) => m.TeamLimitsComponent) },
];
