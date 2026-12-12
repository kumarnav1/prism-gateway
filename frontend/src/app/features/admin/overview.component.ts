import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { ChartConfiguration } from 'chart.js';
import { BaseChartDirective, provideCharts, withDefaultRegisterables } from 'ng2-charts';
import { AdminApiService } from '../../core/api/admin-api.service';
import { Overview, UsageSummary } from '../../core/models';
import { errorMessage } from '../../core/notify.service';
import { autoRefresh } from '../../core/refresh.service';
import { ThemeService } from '../../core/theme.service';
import { BudgetBarComponent } from '../../shared/budget-bar.component';
import { EmptyStateComponent } from '../../shared/empty-state.component';
import { formatInt, formatMs, formatPercent, formatUsd } from '../../shared/format';
import { KpiTileComponent } from '../../shared/kpi-tile.component';
import { IntPipe, PercentPipe, UsdPipe } from '../../shared/pipes';

type MixedChart = ChartConfiguration<'bar' | 'line', number[], string>;

@Component({
  selector: 'p-admin-overview',
  providers: [provideCharts(withDefaultRegisterables())],
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, MatButtonModule, MatTooltipModule, BaseChartDirective, KpiTileComponent, BudgetBarComponent, EmptyStateComponent, UsdPipe, IntPipe, PercentPipe],
  template: `
    <div class="page">
      <div class="page-header">
        <div>
          <h1>Overview</h1>
          <p>Gateway traffic for the last 24 hours{{ ov() ? ' (' + ov()!.bucket + 'ly buckets)' : '' }}. Team usage is for the current UTC month.</p>
        </div>
        <button mat-stroked-button (click)="load()"><mat-icon>refresh</mat-icon> Refresh</button>
      </div>

      @if (error()) { <div class="error-banner"><mat-icon>error</mat-icon><span>{{ error() }}</span></div> }

      <div class="kpi-grid">
        <p-kpi-tile label="Requests" icon="swap_vert" [value]="int(ov()?.requests)" [loading]="!ov()" sub="served (ok + cache hits)" accent />
        <p-kpi-tile label="Spend" icon="payments" [value]="usd(ov()?.cost_usd)" [loading]="!ov()" mono />
        <p-kpi-tile label="Cache hit rate" icon="bolt" [value]="pct(ov()?.cache_hit_rate)" [loading]="!ov()" tone="blue" [sub]="ov() ? int(ov()!.cache_hits) + ' hits' : null" />
        <p-kpi-tile label="Fallbacks" icon="alt_route" [value]="int(ov()?.fallbacks)" [loading]="!ov()" [sub]="rateOf(ov()?.fallbacks) + ' fallback rate'" [tone]="(ov()?.fallbacks ?? 0) > 0 ? 'amber' : null" />
        <p-kpi-tile label="Rejected" icon="block" [value]="int(ov()?.rejected)" [loading]="!ov()" sub="4xx at the gateway" [tone]="(ov()?.rejected ?? 0) > 0 ? 'amber' : null" />
        <p-kpi-tile label="Errors" icon="error" [value]="int(ov()?.errors)" [loading]="!ov()" [sub]="rateOf(ov()?.errors) + ' error rate'" [tone]="(ov()?.errors ?? 0) > 0 ? 'red' : null" />
        <p-kpi-tile label="Avg latency" icon="timer" [value]="ms(ov()?.avg_latency_ms)" [loading]="!ov()" [sub]="ov() ? 'p95 ' + ms(ov()!.p95_latency_ms) : null" mono />
        <p-kpi-tile label="Avg gateway overhead" icon="speed" [value]="ms(ov()?.avg_overhead_ms)" [loading]="!ov()" sub="latency minus upstream" mono />
      </div>

      <div class="card">
        <div class="row"><h2 class="grow">Traffic &amp; cost</h2></div>
        @if (ov(); as o) {
          @if (o.series.length) {
            <div class="chart"><canvas baseChart [type]="'bar'" [data]="chart().data" [options]="chart().options"></canvas></div>
          } @else {
            <p-empty icon="monitoring" title="No traffic in this window" text="Send some requests from the Playground." />
          }
        } @else {
          <div class="skeleton" style="height: 280px"></div>
        }
      </div>

      <div class="card flush">
        <div class="card-head"><h2>Usage by team</h2><span class="muted small">current month</span></div>
        @if (usage(); as rows) {
          @if (rows.length) {
            <div class="table-wrap">
              <table class="p-table">
                <thead><tr>
                  <th>Team</th><th>Spend vs budget</th><th class="right">Requests</th><th class="right">Tokens in / out</th>
                  <th class="right">Cost (window)</th><th class="right">Cache hit rate</th><th class="right">Rejected</th><th class="right">Errors</th>
                </tr></thead>
                <tbody>
                  @for (u of rows; track u.key_id) {
                    <tr>
                      <td><span class="chip outline">{{ u.team }}</span><div class="mono small muted hint">{{ u.key_hint }}</div></td>
                      <td class="bar"><p-budget-bar [spend]="u.month_spend_usd" [budget]="u.monthly_budget_usd" compact /></td>
                      <td class="right mono">{{ u.requests | int }}</td>
                      <td class="right mono nowrap">{{ u.prompt_tokens | int }} / {{ u.completion_tokens | int }}</td>
                      <td class="right mono">{{ u.cost_usd | usd }}</td>
                      <td class="right mono">{{ u.cache_hit_rate | pct }}</td>
                      <td class="right mono" [class.amber]="u.rejected > 0">{{ u.rejected | int }}</td>
                      <td class="right mono" [class.red]="u.errors > 0">{{ u.errors | int }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          } @else {
            <p-empty icon="group" title="No teams yet" text="Create a team on the Keys page." />
          }
        } @else {
          <div class="stack" style="padding: 16px 20px">@for (i of [1, 2, 3]; track i) { <div class="skeleton" style="height: 30px"></div> }</div>
        }
      </div>
    </div>
  `,
  styles: `
    .chart { position: relative; height: 300px; }
    .bar { min-width: 200px; }
    .hint { margin-top: 3px; }
    td.amber { color: var(--p-amber); }
    td.red { color: var(--p-red); }
  `,
})
export class AdminOverviewComponent {
  private readonly api = inject(AdminApiService);
  private readonly theme = inject(ThemeService);

  readonly ov = signal<Overview | null>(null);
  readonly usage = signal<UsageSummary[] | null>(null);
  readonly error = signal<string | null>(null);

  readonly int = formatInt;
  readonly ms = formatMs;
  readonly usd = (v: number | undefined) => formatUsd(v);
  readonly pct = (v: number | undefined) => formatPercent(v);
  rateOf(n: number | undefined): string {
    const o = this.ov();
    if (!o || n === undefined) return '—';
    const total = o.requests + o.rejected + o.errors;
    return formatPercent(total ? n / total : 0);
  }

  readonly chart = computed<MixedChart>(() => {
    const o = this.ov();
    const dark = this.theme.mode() === 'dark';
    const grid = dark ? 'rgba(255,255,255,0.06)' : 'rgba(0,0,0,0.06)';
    const tick = dark ? '#8b8b94' : '#71717a';
    const series = o?.series ?? [];
    const labels = series.map((p) => {
      const d = new Date(p.bucket);
      return o?.bucket === 'day'
        ? d.toLocaleDateString(undefined, { month: 'short', day: 'numeric' })
        : d.toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' });
    });
    return {
      type: 'bar',
      data: {
        labels,
        datasets: [
          { type: 'bar', label: 'Requests', data: series.map((p) => p.requests), backgroundColor: 'rgba(139, 92, 246, 0.75)', borderRadius: 4, yAxisID: 'y', order: 2 },
          { type: 'bar', label: 'Cache hits', data: series.map((p) => p.cache_hits), backgroundColor: 'rgba(59, 130, 246, 0.75)', borderRadius: 4, yAxisID: 'y', order: 2 },
          { type: 'bar', label: 'Rejected', data: series.map((p) => p.rejected), backgroundColor: 'rgba(251, 191, 36, 0.7)', borderRadius: 4, yAxisID: 'y', order: 2, hidden: true },
          {
            type: 'line', label: 'Cost (USD)', data: series.map((p) => p.cost_usd), borderColor: dark ? '#e879f9' : '#c026d3',
            backgroundColor: 'transparent', pointRadius: 2, tension: 0.3, yAxisID: 'cost', order: 1,
          },
        ],
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        interaction: { mode: 'index', intersect: false },
        plugins: {
          legend: { labels: { color: tick, usePointStyle: true, boxWidth: 8 } },
          tooltip: {
            callbacks: {
              label: (ctx) => (ctx.dataset.yAxisID === 'cost' ? `Cost: ${formatUsd(Number(ctx.parsed.y), 6)}` : `${ctx.dataset.label}: ${ctx.parsed.y}`),
            },
          },
        },
        scales: {
          x: { grid: { color: grid }, ticks: { color: tick } },
          y: { beginAtZero: true, grid: { color: grid }, ticks: { color: tick, precision: 0 }, title: { display: true, text: 'requests', color: tick } },
          cost: {
            position: 'right', beginAtZero: true, grid: { drawOnChartArea: false },
            ticks: { color: tick, callback: (v) => formatUsd(Number(v), 3) }, title: { display: true, text: 'cost', color: tick },
          },
        },
      },
    };
  });

  constructor() {
    this.load();
    autoRefresh(() => this.load(), 10000);
  }

  load(): void {
    this.api.overview().subscribe({
      next: (o) => {
        this.ov.set(o);
        this.error.set(null);
      },
      error: (e) => this.error.set(`Could not load overview: ${errorMessage(e)}`),
    });
    this.api.usageAll().subscribe({
      next: (r) => this.usage.set([...r.items].sort((a, b) => b.month_spend_usd - a.month_spend_usd)),
      error: (e) => this.error.set(`Could not load team usage: ${errorMessage(e)}`),
    });
  }
}
