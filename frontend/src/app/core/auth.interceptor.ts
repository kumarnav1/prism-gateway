import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';
import { apiPath } from './api-url';
import { AuthService, SKIP_AUTH } from './auth.service';

/**
 * Adds the credential header that matches the session role:
 *  - team  -> `Authorization: Bearer <virtual key>` on /v1/**
 *  - admin -> `X-Admin-Token: <token>` on /admin/**
 * A 401 from an authenticated call ends the session and returns to /login.
 */
export const authInterceptor: HttpInterceptorFn = (req, next) => {
  if (req.context.get(SKIP_AUTH)) return next(req);

  const auth = inject(AuthService);
  const session = auth.session();
  const path = apiPath(req.url);
  if (!session || path === null) return next(req);

  let authed = req;
  if (session.role === 'team' && path.startsWith('/v1/')) {
    authed = req.clone({ setHeaders: { Authorization: `Bearer ${session.credential}` } });
  } else if (session.role === 'admin' && path.startsWith('/admin/')) {
    authed = req.clone({ setHeaders: { 'X-Admin-Token': session.credential } });
  } else {
    return next(req);
  }

  return next(authed).pipe(
    catchError((err: unknown) => {
      if (err instanceof HttpErrorResponse && err.status === 401) {
        auth.logout(session.role === 'admin' ? 'admin_expired' : 'key_rejected');
      }
      return throwError(() => err);
    }),
  );
};
