import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { AdminApiService } from '../../core/api/admin-api.service';
import { ChaosRequest, ProviderView } from '../../core/models';
import { NotifyService, errorMessage } from '../../core/notify.service';
import { autoRefresh } from '../../core/refresh.service';
import { EmptyStateComponent } from '../../shared/empty-state.component';
import { MsPipe, PercentPipe } from '../../shared/pipes';

interface ChaosPreset {
  id: string;
  label: string;
  icon: string;
  body: ChaosRequest;
  tone: 'red' | 'amber' | 'green';
}

const PRESETS: ChaosPreset[] = [
  { id: 'down', label: 'Down', icon: 'power_off', body: { mode: 'down' }, tone: 'red' },
  { id: 'slow', label: 'Slow 3s', icon: 'hourglass_top', body: { mode: 'ok', latency_ms: 3000 }, tone: 'amber' },
  { id: 'flaky', label: 'Flaky 30%', icon: 'casino', body: { fail_rate: 0.3 }, tone: 'amber' },
  { id: 'rl', label: 'Rate-limited', icon: 'speed', body: { mode: 'rate_limited' }, tone: 'amber' },
  { id: 'restore', label: 'Restore', icon: 'healing', body: { mode: 'ok', latency_ms: 0, fail_rate: 0 }, tone: 'green' },
];

@Component({
  selector: 'p-admin-providers',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatIconModule, MatTooltipModule, EmptyStateComponent, PercentPipe, MsPipe],
  template: `
    <div class="page">
      <div class="page-header">
        <div>
          <h1>Providers &amp; chaos</h1>
          <p>Inject failures into the mock providers and watch Prism fail over. Stats cover upstream attempts in the last 60 s; refreshes every 3 s.</p>
        </div>
      </div>
      @if (error()) { <div class="error-banner"><mat-icon>error</mat-icon><span>{{ error() }}</span></div> }

      @if (providers(); as list) {
        @if (list.length) {
          <div class="grid-2">
            @for (p of list; track p.name) {
              <div class="card prov" [class.down]="p.chaos?.mode === 'down'">
                <div class="row head">
                  <span class="dot {{ health(p).tone }}" [class.pulse]="health(p).tone === 'red'"></span>
                  <h2 class="name mono">{{ p.name }}</h2>
                  <span class="chip {{ health(p).tone }}">{{ health(p).label }}</span>
                  <span class="grow"></span>
                  @if (!p.enabled) { <span class="chip">disabled</span> }
                </div>
                <div class="mono small muted url">{{ p.base_url }} · timeout {{ p.timeout_ms }} ms</div>
                <div class="row wrap models">@for (m of p.models; track m) { <span class="chip outline mono">{{ m }}</span> }</div>

                <div class="stats">
                  <div><span class="muted small">Success rate</span><div class="v mono">{{ p.stats.attempts ? (p.stats.success_rate | pct: 0) : '—' }}</div></div>
                  <div><span class="muted small">Attempts</span><div class="v mono">{{ p.stats.attempts }}</div></div>
                  <div><span class="muted small">Failures</span><div class="v mono" [class.red]="p.stats.failures > 0">{{ p.stats.failures }}</div></div>
                  <div><span class="muted small">Avg latency</span><div class="v mono">{{ p.stats.attempts ? (p.stats.avg_latency_ms | ms) : '—' }}</div></div>
                </div>

                <div class="chaos">
                  <div class="row small">
                    <span class="muted">Chaos:</span>
                    @if (p.chaos; as c) {
                      <span class="chip mono" [class.green]="c.mode === 'ok'" [class.red]="c.mode === 'down'" [class.amber]="c.mode === 'rate_limited'">mode {{ c.mode }}</span>
                      <span class="chip mono" [class.amber]="c.latency_ms > 0">+{{ c.latency_ms }} ms</span>
                      <span class="chip mono" [class.amber]="c.fail_rate > 0">fail {{ c.fail_rate | pct: 0 }}</span>
                    } @else {
                      <span class="chip">unreachable</span>
                    }
                  </div>
                  <div class="row wrap buttons">
                    @for (b of presets; track b.id) {
                      <button mat-stroked-button class="preset {{ b.tone }}" (click)="apply(p, b)"
                        [disabled]="!p.chaos_supported || !p.chaos || busy() === p.name + b.id"
                        [matTooltip]="!p.chaos_supported ? 'Chaos not supported by this provider' : json(b.body)">
                        <mat-icon>{{ b.icon }}</mat-icon> {{ b.label }}
                      </button>
                    }
                  </div>
                </div>
              </div>
            }
          </div>
        } @else {
          <div class="card"><p-empty icon="dns" title="No providers configured" /></div>
        }
      } @else if (!error()) {
        <div class="grid-2">@for (i of [1, 2]; track i) { <div class="card"><div class="skeleton" style="height: 240px"></div></div> }</div>
      }
    </div>
  `,
  styles: `
    .prov { display: flex; flex-direction: column; gap: 14px; transition: border-color .2s; }
    .prov.down { border-color: color-mix(in srgb, var(--p-red) 45%, transparent); }
    .head { gap: 10px; }
    .name { margin: 0; font-size: 18px; }
    .url { word-break: break-all; margin-top: -8px; }
    .models { gap: 6px; }
    .stats { display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px; padding: 14px; border-radius: 12px; background: var(--p-surface-2); }
    .stats .v { font-size: 18px; font-weight: 600; margin-top: 4px; }
    .v.red { color: var(--p-red); }
    .chaos { display: flex; flex-direction: column; gap: 10px; }
    .chaos .row { gap: 6px; }
    .buttons { gap: 8px; }
    .preset.red:not(:disabled) { color: var(--p-red); }
    .preset.amber:not(:disabled) { color: var(--p-amber); }
    .preset.green:not(:disabled) { color: var(--p-green); }
    @media (max-width: 520px) { .stats { grid-template-columns: repeat(2, 1fr); } }
  `,
})
export class AdminProvidersComponent {
  private readonly api = inject(AdminApiService);
  private readonly notify = inject(NotifyService);
  readonly presets = PRESETS;
  readonly providers = signal<ProviderView[] | null>(null);
  readonly error = signal<string | null>(null);
  readonly busy = signal<string | null>(null);

  constructor() {
    this.load();
    autoRefresh(() => this.load(), 3000);
  }

  load(): void {
    this.api.providers().subscribe({
      next: (r) => {
        this.providers.set(r.items);
        this.error.set(null);
      },
      error: (e) => this.error.set(`Could not load providers: ${errorMessage(e)}`),
    });
  }

  health(p: ProviderView): { tone: string; label: string } {
    if (p.chaos?.mode === 'down') return { tone: 'red', label: 'down (chaos)' };
    if (!p.stats.attempts) {
      if (p.chaos && (p.chaos.mode !== 'ok' || p.chaos.fail_rate > 0 || p.chaos.latency_ms > 0)) return { tone: 'amber', label: 'degraded · no traffic' };
      return { tone: 'grey', label: 'no traffic' };
    }
    const r = p.stats.success_rate;
    if (r >= 0.95) return { tone: 'green', label: 'healthy' };
    if (r >= 0.7) return { tone: 'amber', label: 'degraded' };
    return { tone: 'red', label: 'failing' };
  }

  apply(p: ProviderView, preset: ChaosPreset): void {
    this.busy.set(p.name + preset.id);
    this.api.setChaos(p.name, preset.body).subscribe({
      next: (c) => {
        this.busy.set(null);
        this.notify.ok(`${p.name}: ${preset.label} → mode ${c.mode}, latency ${c.latency_ms} ms, fail rate ${Math.round(c.fail_rate * 100)}%`);
        this.providers.update((list) => list?.map((x) => (x.name === p.name ? { ...x, chaos: c } : x)) ?? null);
        this.load();
      },
      error: (e) => {
        this.busy.set(null);
        this.notify.apiError(`Chaos on ${p.name} failed`, e);
      },
    });
  }

  json(b: ChaosRequest): string {
    return JSON.stringify(b);
  }
}
