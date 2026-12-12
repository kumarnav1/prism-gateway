import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { TeamApiService } from '../../core/api/team-api.service';
import { KeyView } from '../../core/models';
import { errorMessage } from '../../core/notify.service';
import { BudgetBarComponent } from '../../shared/budget-bar.component';
import { AgoPipe, LocalTimePipe, UsdPipe } from '../../shared/pipes';

@Component({
  selector: 'p-team-limits',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, BudgetBarComponent, UsdPipe, LocalTimePipe, AgoPipe],
  template: `
    <div class="page">
      <div class="page-header">
        <div>
          <h1>My Limits</h1>
          <p>Read-only settings attached to your team's key.</p>
        </div>
      </div>

      <div class="note"><mat-icon>support_agent</mat-icon><span>These limits are managed centrally. <strong>Contact your platform admin to change them.</strong> Changes take effect within about 30 seconds.</span></div>

      @if (error()) { <div class="error-banner"><mat-icon>error</mat-icon><span>{{ error() }}</span></div> }

      @if (me(); as m) {
        <div class="grid-2">
          <div class="card">
            <h2><mat-icon>speed</mat-icon> Rate limit</h2>
            <div class="big mono">{{ m.rpm_limit }}<span class="unit">requests / minute</span></div>
            <p class="muted small">Exceeding it returns HTTP 429 <span class="mono">rate_limit_exceeded</span> with a <span class="mono">Retry-After</span> header.</p>
          </div>
          <div class="card">
            <h2><mat-icon>payments</mat-icon> Monthly budget</h2>
            <div class="big mono">{{ m.monthly_budget_usd | usd }}<span class="unit">per UTC month</span></div>
            <p-budget-bar [spend]="m.month_spend_usd" [budget]="m.monthly_budget_usd" />
          </div>
          <div class="card">
            <h2><mat-icon>hub</mat-icon> Model allowlist</h2>
            <div class="row wrap">@for (a of m.model_allowlist; track a) { <span class="chip violet mono">{{ a }}</span> }</div>
            <p class="muted small">Other models return HTTP 403 <span class="mono">model_not_allowed</span>.</p>
          </div>
          <div class="card">
            <h2><mat-icon>bolt</mat-icon> Semantic cache</h2>
            <dl>
              <dt>Enabled</dt><dd><span class="chip" [class.green]="m.cache_enabled">{{ m.cache_enabled ? 'on' : 'off' }}</span></dd>
              <dt>Similarity threshold</dt><dd class="mono">{{ m.cache_threshold }}</dd>
              <dt>Entry TTL</dt><dd class="mono">{{ ttl(m.cache_ttl_seconds) }}</dd>
            </dl>
          </div>
        </div>
        <div class="card">
          <h2><mat-icon>badge</mat-icon> Key</h2>
          <dl>
            <dt>Team</dt><dd>{{ m.team }}</dd>
            <dt>Key hint</dt><dd class="mono">{{ m.key_hint }}</dd>
            <dt>Key id</dt><dd class="mono">{{ m.id }}</dd>
            <dt>Status</dt><dd><span class="chip" [class.green]="m.status === 'active'" [class.red]="m.status !== 'active'">{{ m.status }}</span></dd>
            <dt>Description</dt><dd>{{ m.description ?? '—' }}</dd>
            <dt>Created</dt><dd>{{ m.created_at | localTime }} <span class="muted">({{ m.created_at | ago }})</span></dd>
            <dt>Last rotated</dt><dd>{{ m.rotated_at ? (m.rotated_at | localTime) : 'never' }}</dd>
          </dl>
        </div>
      } @else if (!error()) {
        <div class="grid-2">@for (i of [1, 2, 3, 4]; track i) { <div class="card"><div class="skeleton" style="height: 90px"></div></div> }</div>
      }
    </div>
  `,
  styles: `
    h2 { display: flex; align-items: center; gap: 8px; }
    h2 mat-icon { font-size: 18px; width: 18px; height: 18px; color: var(--p-accent); }
    .big { font-size: 28px; font-weight: 600; margin-bottom: 10px; display: flex; align-items: baseline; gap: 8px; }
    .unit { font-family: Inter, sans-serif; font-size: 13px; color: var(--p-muted); font-weight: 400; }
    .note { display: flex; gap: 10px; align-items: center; padding: 12px 16px; border-radius: 12px; background: var(--p-violet-bg); font-size: 13.5px; }
    .note mat-icon { color: var(--p-accent); }
    dl { display: grid; grid-template-columns: 170px 1fr; gap: 8px 12px; margin: 0; font-size: 13.5px; }
    dt { color: var(--p-muted); }
    dd { margin: 0; word-break: break-all; }
  `,
})
export class TeamLimitsComponent {
  readonly me = signal<KeyView | null>(null);
  readonly error = signal<string | null>(null);

  constructor() {
    inject(TeamApiService).me().subscribe({
      next: (m) => this.me.set(m),
      error: (e) => this.error.set(`Could not load your key: ${errorMessage(e)}`),
    });
  }

  ttl(s: number): string {
    if (s % 86400 === 0) return `${s / 86400} day(s)`;
    if (s % 3600 === 0) return `${s / 3600} hour(s)`;
    return `${s} s`;
  }
}
