import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { filter, switchMap } from 'rxjs';
import { AdminApiService } from '../../core/api/admin-api.service';
import { CacheStats } from '../../core/models';
import { NotifyService, errorMessage } from '../../core/notify.service';
import { autoRefresh } from '../../core/refresh.service';
import { confirmDialog } from '../../shared/confirm-dialog.component';
import { EmptyStateComponent } from '../../shared/empty-state.component';
import { formatInt, formatPercent } from '../../shared/format';
import { KpiTileComponent } from '../../shared/kpi-tile.component';
import { AgoPipe, IntPipe, LocalTimePipe, PercentPipe } from '../../shared/pipes';

@Component({
  selector: 'p-admin-cache',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatIconModule, MatTooltipModule, KpiTileComponent, EmptyStateComponent, IntPipe, PercentPipe, AgoPipe, LocalTimePipe],
  template: `
    <div class="page">
      <div class="page-header">
        <div>
          <h1>Semantic cache</h1>
          <p>Hit rate is cache hits over lookups (served requests where the cache was consulted).</p>
        </div>
        <button mat-stroked-button class="danger" (click)="flush(null)" [disabled]="busy()"><mat-icon>delete_sweep</mat-icon> Flush all</button>
      </div>

      @if (error()) { <div class="error-banner"><mat-icon>error</mat-icon><span>{{ error() }}</span></div> }

      <div class="hero-grid">
        <div class="card hero">
          <span class="muted small">Overall hit rate</span>
          @if (stats(); as s) {
            <div class="big gradient-text">{{ pct(s.overall.hit_rate) }}</div>
            <div class="track"><div class="fill" [style.width.%]="s.overall.hit_rate * 100"></div></div>
            <span class="muted small">{{ int(s.overall.hits) }} hits of {{ int(s.overall.lookups) }} lookups</span>
          } @else { <div class="skeleton" style="height: 64px; width: 60%"></div> }
        </div>
        <div class="kpis">
          <p-kpi-tile label="Hits" icon="bolt" [value]="int(stats()?.overall?.hits)" [loading]="!stats()" tone="blue" />
          <p-kpi-tile label="Lookups" icon="search" [value]="int(stats()?.overall?.lookups)" [loading]="!stats()" />
          <p-kpi-tile label="Entries" icon="database" [value]="int(stats()?.overall?.entries)" [loading]="!stats()" />
          <p-kpi-tile label="Tokens saved" icon="savings" [value]="int(stats()?.overall?.tokens_saved)" [loading]="!stats()" tone="green" />
        </div>
      </div>

      <div class="card flush">
        <div class="card-head"><h2>Per team</h2></div>
        @if (stats(); as s) {
          @if (s.per_key.length) {
            <div class="table-wrap">
              <table class="p-table">
                <thead><tr><th>Team</th><th>Cache</th><th class="right">Threshold</th><th class="right">Hits</th><th class="right">Lookups</th><th class="right">Hit rate</th><th class="right">Entries</th><th class="right">Tokens saved</th><th></th></tr></thead>
                <tbody>
                  @for (k of s.per_key; track k.key_id) {
                    <tr>
                      <td><span class="chip outline">{{ k.team }}</span> <span class="mono small muted">{{ k.key_hint }}</span></td>
                      <td><span class="chip" [class.green]="k.cache_enabled">{{ k.cache_enabled ? 'on' : 'off' }}</span></td>
                      <td class="right mono">{{ k.cache_threshold }}</td>
                      <td class="right mono">{{ k.hits | int }}</td>
                      <td class="right mono">{{ k.lookups | int }}</td>
                      <td class="right mono">{{ k.hit_rate | pct }}</td>
                      <td class="right mono">{{ k.entries | int }}</td>
                      <td class="right mono">{{ k.tokens_saved | int }}</td>
                      <td class="right"><button mat-button (click)="flush(k.team)" [disabled]="busy() || k.entries === 0" matTooltip="Delete this team's cache entries"><mat-icon>delete</mat-icon> Flush</button></td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          } @else { <p-empty icon="bolt" title="No teams" /> }
        } @else { <div class="stack" style="padding: 16px 20px">@for (i of [1, 2, 3]; track i) { <div class="skeleton" style="height: 28px"></div> }</div> }
      </div>

      <div class="card flush">
        <div class="card-head"><h2>Top entries</h2><span class="muted small">most reused cached completions</span></div>
        @if (stats(); as s) {
          @if (s.top_entries.length) {
            <div class="table-wrap">
              <table class="p-table">
                <thead><tr><th>Prompt</th><th>Team</th><th>Model</th><th class="right">Hits</th><th>Created</th><th>Last hit</th><th>Expires</th></tr></thead>
                <tbody>
                  @for (e of s.top_entries; track e.id) {
                    <tr>
                      <td class="prompt">{{ e.prompt_text }}</td>
                      <td><span class="chip outline">{{ e.team }}</span></td>
                      <td class="mono">{{ e.model }}</td>
                      <td class="right mono"><span class="chip blue">{{ e.hit_count }}</span></td>
                      <td class="nowrap" [title]="e.created_at | localTime">{{ e.created_at | ago }}</td>
                      <td class="nowrap" [title]="e.last_hit_at | localTime">{{ e.last_hit_at ? (e.last_hit_at | ago) : '—' }}</td>
                      <td class="nowrap" [title]="e.expires_at | localTime">{{ e.expires_at | ago }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          } @else {
            <p-empty icon="bolt" title="Cache is empty" text="Send the same question twice (or a paraphrase) from the Playground with a cache-enabled key." />
          }
        }
      </div>
    </div>
  `,
  styles: `
    .hero-grid { display: grid; grid-template-columns: minmax(260px, 1fr) 2fr; gap: 14px; }
    @media (max-width: 900px) { .hero-grid { grid-template-columns: 1fr; } }
    .hero { display: flex; flex-direction: column; gap: 10px; justify-content: center; }
    .big { font-size: 56px; font-weight: 700; letter-spacing: -0.04em; line-height: 1; }
    .track { height: 8px; border-radius: 999px; background: var(--p-surface-2); overflow: hidden; }
    .fill { height: 100%; background: var(--p-gradient); border-radius: 999px; transition: width .4s; }
    .kpis { display: grid; grid-template-columns: repeat(auto-fill, minmax(170px, 1fr)); gap: 14px; }
    .prompt { max-width: 460px; }
    .danger { color: var(--p-red); }
  `,
})
export class AdminCacheComponent {
  private readonly api = inject(AdminApiService);
  private readonly dialog = inject(MatDialog);
  private readonly notify = inject(NotifyService);
  readonly stats = signal<CacheStats | null>(null);
  readonly error = signal<string | null>(null);
  readonly busy = signal(false);
  readonly int = (v: number | undefined) => formatInt(v);
  readonly pct = (v: number | undefined) => formatPercent(v);

  constructor() {
    this.load();
    autoRefresh(() => this.load(), 10000);
  }

  load(): void {
    this.api.cacheStats().subscribe({
      next: (s) => {
        this.stats.set(s);
        this.error.set(null);
      },
      error: (e) => this.error.set(`Could not load cache stats: ${errorMessage(e)}`),
    });
  }

  flush(team: string | null): void {
    confirmDialog(this.dialog, {
      title: team ? `Flush cache for "${team}"?` : 'Flush the entire cache?',
      message: team
        ? `All cached completions of team ${team} will be deleted. Their next requests will be cache misses.`
        : 'All cached completions of every team will be deleted. This cannot be undone.',
      confirmText: 'Flush',
      danger: true,
      icon: 'delete_sweep',
    })
      .pipe(
        filter(Boolean),
        switchMap(() => {
          this.busy.set(true);
          return this.api.flushCache(team);
        }),
      )
      .subscribe({
        next: (r) => {
          this.busy.set(false);
          this.notify.ok(`Deleted ${r.deleted} cache entr${r.deleted === 1 ? 'y' : 'ies'}${team ? ` for ${team}` : ''}.`);
          this.load();
        },
        error: (e) => {
          this.busy.set(false);
          this.notify.apiError('Flush failed', e);
        },
      });
  }
}
