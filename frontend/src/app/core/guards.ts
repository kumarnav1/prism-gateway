import { inject } from '@angular/core';
import { CanMatchFn, Router } from '@angular/router';
import { Role } from './models';
import { AuthService } from './auth.service';

/** Allows the route only for the given role; otherwise redirects to the user's home or /login. */
export function roleGuard(role: Role): CanMatchFn {
  return () => {
    const auth = inject(AuthService);
    const router = inject(Router);
    const current = auth.role();
    if (current === role) return true;
    if (current === null) return router.createUrlTree(['/login']);
    return router.createUrlTree([auth.homeFor(current)]);
  };
}

/** Logged-in users skip the login page. */
export const loginGuard: CanMatchFn = () => {
  const auth = inject(AuthService);
  const role = auth.role();
  return role ? inject(Router).createUrlTree([auth.homeFor(role)]) : true;
};
