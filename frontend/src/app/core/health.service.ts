import { HttpClient } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { apiUrl } from './api-url';
import { Health } from './models';

export type GatewayHealth = 'unknown' | 'up' | 'down';

/** Polls GET /health (no auth) every 15 s while started. */
@Injectable({ providedIn: 'root' })
export class HealthService {
  private readonly http = inject(HttpClient);
  private timer: ReturnType<typeof setInterval> | null = null;
  private users = 0;

  readonly status = signal<GatewayHealth>('unknown');
  readonly lastChecked = signal<Date | null>(null);

  start(): void {
    if (this.users++ > 0) return;
    this.check();
    this.timer = setInterval(() => this.check(), 15_000);
  }

  stop(): void {
    if (--this.users > 0) return;
    this.users = 0;
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
  }

  check(): void {
    this.http.get<Health>(apiUrl('/health')).subscribe({
      next: (h) => {
        this.status.set(h?.status === 'ok' ? 'up' : 'down');
        this.lastChecked.set(new Date());
      },
      error: () => {
        this.status.set('down');
        this.lastChecked.set(new Date());
      },
    });
  }
}
