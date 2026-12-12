import { ChangeDetectionStrategy, Component, effect, inject, input, signal, untracked } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { MatTooltipModule } from '@angular/material/tooltip';
import { Observable } from 'rxjs';
import { LogEntry, LogPage } from '../core/models';
import { errorMessage } from '../core/notify.service';
import { RefreshService, autoRefresh } from '../core/refresh.service';
import { EmptyStateComponent } from './empty-state.component';
import { LogDrawerComponent } from './log-drawer.component';
import { LogTableComponent } from './log-table.component';
import { AgoPipe } from './pipes';

export type LogFetcher = (before: string | null, limit: number) => Observable<LogPage>;

const PAGE = 50;

/**
 * Request-log feed shared by team Activity and admin Requests:
 * newest-first table, auto-refresh every 5 s, "load more" via next_before, detail drawer.
 */
@Component({
  selector: 'p-log-feed',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatIconModule, MatSlideToggleModule, MatTooltipModule, MatProgressBarModule, LogTableComponent, LogDrawerComponent, EmptyStateComponent, AgoPipe],
  template: `
    <div class="card flush">
      <div class="card-head">
        <h2>{{ title() }}</h2>
        <span class="muted small">{{ items().length }} shown</span>
        <span class="grow"></span>
        @if (updatedAt()) { <span class="muted small">updated {{ updatedAt() | ago }}</span> }
        <mat-slide-toggle [checked]="refresh.enabled()" (change)="refresh.setEnabled($event.checked)">Auto-refresh 5s</mat-slide-toggle>
        <button mat-icon-button matTooltip="Refresh now" (click)="reload()"><mat-icon>refresh</mat-icon></button>
      </div>
      @if (loading()) { <mat-progress-bar mode="indeterminate" class="pb" /> }
      @if (error()) {
        <div class="pad"><div class="error-banner"><mat-icon>error</mat-icon><span>Could not load logs: {{ error() }}</span></div></div>
      }
      @if (items().length) {
        <p-log-table [entries]="items()" [showTeam]="showTeam()" [selectedId]="selected()?.request_id ?? null" (rowClick)="selected.set($event)" />
        <div class="foot">
          @if (nextBefore()) {
            <button mat-stroked-button (click)="loadMore()" [disabled]="loadingMore()">
              <mat-icon>expand_more</mat-icon> {{ loadingMore() ? 'Loading…' : 'Load more' }}
            </button>
          } @else {
            <span class="muted small">End of log</span>
          }
        </div>
      } @else if (initialLoad()) {
        <div class="pad stack">
          @for (i of [1, 2, 3, 4, 5, 6]; track i) { <div class="skeleton" style="height: 28px"></div> }
        </div>
      } @else if (!error()) {
        <p-empty icon="receipt_long" title="No requests yet" text="Send a request from the Playground or your app; it shows up here within 5 seconds." />
      }
    </div>
    <p-log-drawer [entry]="selected()" (closed)="selected.set(null)" />
  `,
  styles: `
    .pb { margin-top: -4px; }
    .pad { padding: 16px 20px; }
    .foot { display: flex; justify-content: center; padding: 14px; border-top: 1px solid var(--p-border); }
  `,
})
export class LogFeedComponent {
  readonly refresh = inject(RefreshService);

  readonly fetcher = input.required<LogFetcher>();
  readonly showTeam = input(false);
  readonly title = input('Recent requests');

  readonly items = signal<LogEntry[]>([]);
  readonly nextBefore = signal<string | null>(null);
  readonly loading = signal(false);
  readonly initialLoad = signal(true);
  readonly loadingMore = signal(false);
  readonly error = signal<string | null>(null);
  readonly selected = signal<LogEntry | null>(null);
  readonly updatedAt = signal<Date | null>(null);
  private generation = 0;
  /** true once the user paged past the first page. */
  private nextBeforeTouched = false;

  constructor() {
    // A new fetcher (e.g. changed filters) resets the feed.
    effect(() => {
      this.fetcher();
      untracked(() => this.reset());
    });
    autoRefresh(() => this.poll(), 5000);
  }

  reload(): void {
    this.reset();
  }

  private reset(): void {
    const gen = ++this.generation;
    this.nextBeforeTouched = false;
    this.loading.set(true);
    this.initialLoad.set(this.items().length === 0);
    this.fetcher()(null, PAGE).subscribe({
      next: (page) => {
        if (gen !== this.generation) return;
        this.items.set(page.items);
        this.nextBefore.set(page.next_before);
        this.finish();
      },
      error: (e) => {
        if (gen !== this.generation) return;
        this.items.set([]);
        this.error.set(errorMessage(e));
        this.loading.set(false);
        this.initialLoad.set(false);
      },
    });
  }

  /** Fetch the newest page and merge it on top, keeping any older pages already loaded. */
  private poll(): void {
    if (this.loading() || this.loadingMore()) return;
    const gen = this.generation;
    this.fetcher()(null, PAGE).subscribe({
      next: (page) => {
        if (gen !== this.generation) return;
        const current = this.items();
        if (!current.length || !this.nextBeforeTouched) {
          this.items.set(page.items);
          this.nextBefore.set(page.next_before);
        } else {
          const seen = new Set(page.items.map((i) => i.request_id));
          this.items.set([...page.items, ...current.filter((i) => !seen.has(i.request_id))]);
        }
        this.finish();
      },
      error: (e) => {
        if (gen === this.generation) this.error.set(errorMessage(e));
      },
    });
  }

  loadMore(): void {
    const before = this.nextBefore();
    if (!before) return;
    const gen = this.generation;
    this.loadingMore.set(true);
    this.fetcher()(before, PAGE).subscribe({
      next: (page) => {
        if (gen !== this.generation) return;
        const seen = new Set(this.items().map((i) => i.request_id));
        this.items.update((cur) => [...cur, ...page.items.filter((i) => !seen.has(i.request_id))]);
        this.nextBefore.set(page.next_before);
        this.nextBeforeTouched = true;
        this.loadingMore.set(false);
      },
      error: (e) => {
        this.loadingMore.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }

  private finish(): void {
    this.error.set(null);
    this.loading.set(false);
    this.initialLoad.set(false);
    this.updatedAt.set(new Date());
    // keep the open drawer in sync with refreshed data
    const sel = this.selected();
    if (sel) {
      const fresh = this.items().find((i) => i.request_id === sel.request_id);
      if (fresh && fresh !== sel) this.selected.set(fresh);
    }
  }
}
