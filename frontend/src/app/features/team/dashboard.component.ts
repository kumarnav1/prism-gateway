import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { forkJoin } from 'rxjs';
import { TeamApiService } from '../../core/api/team-api.service';
import { KeyView, UsageSummary } from '../../core/models';
import { errorMessage } from '../../core/notify.service';
import { autoRefresh } from '../../core/refresh.service';
import { BudgetBarComponent } from '../../shared/budget-bar.component';
import { formatInt, formatPercent, formatUsd } from '../../shared/format';
import { KpiTileComponent } from '../../shared/kpi-tile.component';
import { LocalTimePipe } from '../../shared/pipes';

@Component({
  selector: 'p-team-dashboard',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, MatButtonModule, MatIconModule, KpiTileComponent, BudgetBarComponent, LocalTimePipe],
  template: `
    <div class="page">
      <div class="page-header">
        <div>
          <h1>Welcome, <span class="gradient-text">{{ me()?.team ?? '…' }}</span></h1>
          <p>Usage for the current month (UTC){{ usage() ? ': ' : '' }}{{ usage()?.from | localTime }}{{ usage() ? ' → ' : '' }}{{ usage()?.to | localTime }}</p>
        </div>
        <div class="row">
          <a mat-stroked-button routerLink="/team/activity"><mat-icon>receipt_long</mat-icon> Activity</a>
          <a mat-flat-button class="btn-prism" routerLink="/team/playground"><mat-icon>terminal</mat-icon> Playground</a>
        </div>
      </div>

      @if (error()) { <div class="error-banner"><mat-icon>error</mat-icon><span>{{ error() }}</span></div> }

      <div class="card budget">
        <div class="row">
          <h2 class="grow">Monthly budget</h2>
          @if (me(); as m) { <span class="chip" [class.green]="m.status === 'active'" [class.red]="m.status !== 'active'">{{ m.status }}</span> }
        </div>
        @if (me(); as m) {
          <p-budget-bar [spend]="usage()?.month_spend_usd ?? m.month_spend_usd" [budget]="usage()?.monthly_budget_usd ?? m.monthly_budget_usd" />
          @if (budgetRatio() >= 1) {
            <p class="warn red small"><mat-icon>block</mat-icon> Budget exhausted — requests are rejected with <span class="mono">budget_exceeded</span> (HTTP 402).</p>
          } @else if (budgetRatio() >= 0.8) {
            <p class="warn amber small"><mat-icon>warning</mat-icon> Over 80% of this month's budget is used.</p>
          }
        } @else {
          <div class="skeleton" style="height: 40px"></div>
        }
      </div>

      <div class="kpi-grid">
        <p-kpi-tile label="Requests" icon="swap_vert" [value]="int(usage()?.requests)" [loading]="!usage()" sub="served (ok + cache hits)" accent />
        <p-kpi-tile label="Spend" icon="payments" [value]="usd(usage()?.cost_usd)" [loading]="!usage()" mono />
        <p-kpi-tile label="Tokens in" icon="input" [value]="int(usage()?.prompt_tokens)" [loading]="!usage()" sub="prompt tokens" />
        <p-kpi-tile label="Tokens out" icon="output" [value]="int(usage()?.completion_tokens)" [loading]="!usage()" sub="completion tokens" />
        <p-kpi-tile label="Cache hit rate" icon="bolt" [value]="pct(usage()?.cache_hit_rate)" [loading]="!usage()" tone="blue"
          [sub]="usage() ? int(usage()!.cache_hits) + ' hits · ' + int(usage()!.tokens_saved) + ' tokens saved' : null" />
        <p-kpi-tile label="Rejections" icon="block" [value]="int(usage()?.rejected)" [loading]="!usage()" [tone]="(usage()?.rejected ?? 0) > 0 ? 'amber' : null" sub="4xx (limits, budget, allowlist)" />
        <p-kpi-tile label="Errors" icon="error" [value]="int(usage()?.errors)" [loading]="!usage()" [tone]="(usage()?.errors ?? 0) > 0 ? 'red' : null" sub="upstream / stream failures" />
      </div>

      @if (me(); as m) {
        <div class="card">
          <h2>Your key</h2>
          <div class="facts">
            <div><span class="muted small">Key</span><div class="mono">{{ m.key_hint }}</div></div>
            <div><span class="muted small">Rate limit</span><div class="mono">{{ m.rpm_limit }} req/min</div></div>
            <div><span class="muted small">Models</span><div class="row wrap gap6">@for (a of m.model_allowlist; track a) { <span class="chip violet mono">{{ a }}</span> }</div></div>
            <div><span class="muted small">Semantic cache</span><div>{{ m.cache_enabled ? 'on · threshold ' + m.cache_threshold : 'off' }}</div></div>
          </div>
        </div>
      }
    </div>
  `,
  styles: `
    .budget { display: flex; flex-direction: column; gap: 12px; }
    .budget h2 { margin: 0; }
    .warn { display: flex; align-items: center; gap: 6px; margin: 0; }
    .warn mat-icon { font-size: 18px; width: 18px; height: 18px; }
    .warn.red { color: var(--p-red); }
    .warn.amber { color: var(--p-amber); }
    .facts { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 18px; }
    .facts > div > div { margin-top: 4px; }
    .gap6 { gap: 6px; }
  `,
})
export class TeamDashboardComponent {
  private readonly api = inject(TeamApiService);
  readonly me = signal<KeyView | null>(null);
  readonly usage = signal<UsageSummary | null>(null);
  readonly error = signal<string | null>(null);

  readonly budgetRatio = computed(() => {
    const u = this.usage() ?? this.me();
    if (!u) return 0;
    if (u.monthly_budget_usd <= 0) return u.month_spend_usd > 0 ? 1 : 0;
    return u.month_spend_usd / u.monthly_budget_usd;
  });

  readonly int = formatInt;
  readonly usd = (v: number | undefined) => formatUsd(v);
  readonly pct = (v: number | undefined) => formatPercent(v);

  constructor() {
    this.load();
    autoRefresh(() => this.load(), 15000);
  }

  load(): void {
    forkJoin({ me: this.api.me(), usage: this.api.usage() }).subscribe({
      next: ({ me, usage }) => {
        this.me.set(me);
        this.usage.set(usage);
        this.error.set(null);
      },
      error: (e) => this.error.set(`Could not load usage: ${errorMessage(e)}`),
    });
  }
}
