import { HttpClient, HttpContext, HttpContextToken, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { apiUrl } from './api-url';
import { KeyView, Role, Session, WhoAmI } from './models';

/** Set on requests that carry their own credentials (login validation): the interceptor leaves them alone. */
export const SKIP_AUTH = new HttpContextToken<boolean>(() => false);

const STORAGE_KEY = 'prism-session';

export class LoginError extends Error {}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);

  private readonly _session = signal<Session | null>(readSession());
  readonly session = this._session.asReadonly();
  readonly role = computed<Role | null>(() => this._session()?.role ?? null);
  readonly isLoggedIn = computed(() => this._session() !== null);
  readonly team = computed(() => {
    const s = this._session();
    return s?.role === 'team' ? s.team : null;
  });
  readonly credential = computed(() => this._session()?.credential ?? null);

  /** Validate a virtual key with GET /v1/me and start a team session. */
  async loginTeam(virtualKey: string): Promise<KeyView> {
    const key = virtualKey.trim();
    try {
      const me = await firstValueFrom(
        this.http.get<KeyView>(apiUrl('/v1/me'), {
          headers: new HttpHeaders({ Authorization: `Bearer ${key}` }),
          context: new HttpContext().set(SKIP_AUTH, true),
        }),
      );
      this.store({ role: 'team', credential: key, team: me.team });
      return me;
    } catch (e) {
      throw new LoginError(describeLoginError(e, 'Invalid, unknown or disabled virtual key.'));
    }
  }

  /** Validate an admin token with GET /admin/whoami and start an admin session. */
  async loginAdmin(token: string): Promise<void> {
    const t = token.trim();
    try {
      const who = await firstValueFrom(
        this.http.get<WhoAmI>(apiUrl('/admin/whoami'), {
          headers: new HttpHeaders({ 'X-Admin-Token': t }),
          context: new HttpContext().set(SKIP_AUTH, true),
        }),
      );
      if (who.role !== 'admin') throw new LoginError('This token does not grant admin access.');
      this.store({ role: 'admin', credential: t });
    } catch (e) {
      if (e instanceof LoginError) throw e;
      throw new LoginError(describeLoginError(e, 'Wrong admin token.'));
    }
  }

  logout(reason?: string): void {
    sessionStorage.removeItem(STORAGE_KEY);
    this._session.set(null);
    void this.router.navigate(['/login'], { queryParams: reason ? { reason } : {} });
  }

  homeFor(role: Role | null): string {
    return role === 'admin' ? '/admin/overview' : role === 'team' ? '/team/dashboard' : '/login';
  }

  private store(s: Session): void {
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify(s));
    this._session.set(s);
  }
}

function readSession(): Session | null {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY);
    if (!raw) return null;
    const s = JSON.parse(raw) as Partial<Session> & { team?: string };
    if (s.role === 'admin' && typeof s.credential === 'string') return { role: 'admin', credential: s.credential };
    if (s.role === 'team' && typeof s.credential === 'string' && typeof s.team === 'string')
      return { role: 'team', credential: s.credential, team: s.team };
  } catch {
    /* ignore corrupt storage */
  }
  return null;
}

function describeLoginError(e: unknown, unauthorized: string): string {
  if (e instanceof HttpErrorResponse) {
    if (e.status === 0) return 'Cannot reach the Prism gateway. Is the backend running?';
    if (e.status === 401 || e.status === 403) return unauthorized;
    const msg = (e.error as { error?: { message?: string } } | null)?.error?.message;
    return msg ? `${msg} (HTTP ${e.status})` : `Unexpected response from the gateway (HTTP ${e.status}).`;
  }
  return 'Login failed.';
}
