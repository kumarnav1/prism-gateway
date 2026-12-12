import { Routes } from '@angular/router';
import { loginGuard, roleGuard } from './core/guards';

export const routes: Routes = [
  {
    path: 'login',
    title: 'Sign in · Prism',
    canMatch: [loginGuard],
    loadComponent: () => import('./features/login/login.component').then((m) => m.LoginComponent),
  },
  {
    path: 'team',
    canMatch: [roleGuard('team')],
    loadComponent: () => import('./layout/shell.component').then((m) => m.ShellComponent),
    loadChildren: () => import('./features/team/team.routes').then((m) => m.TEAM_ROUTES),
  },
  {
    path: 'admin',
    canMatch: [roleGuard('admin')],
    loadComponent: () => import('./layout/shell.component').then((m) => m.ShellComponent),
    loadChildren: () => import('./features/admin/admin.routes').then((m) => m.ADMIN_ROUTES),
  },
  { path: '', pathMatch: 'full', redirectTo: 'login' },
  { path: '**', redirectTo: 'login' },
];
