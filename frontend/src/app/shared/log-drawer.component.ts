import { ChangeDetectionStrategy, Component, HostListener, computed, input, output } from '@angular/core';
import { KeyValuePipe } from '@angular/common';
import { Clipboard } from '@angular/cdk/clipboard';
import { inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { LogEntry } from '../core/models';
import { AgoPipe, IntPipe, LocalTimePipe, MsPipe, UsdPipe } from './pipes';
import { StatusChipComponent } from './status-chip.component';

/** Slide-in panel with every field of a LogEntry. */
@Component({
  selector: 'p-log-drawer',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, MatButtonModule, MatTooltipModule, KeyValuePipe, StatusChipComponent, UsdPipe, IntPipe, MsPipe, AgoPipe, LocalTimePipe],
  template: `
    <div class="backdrop" [class.open]="!!entry()" (click)="closed.emit()"></div>
    <aside class="drawer" [class.open]="!!entry()" role="dialog" aria-label="Request details">
      @if (entry(); as e) {
        <header>
          <div class="grow">
            <div class="row"><p-status-chip [status]="e.status" />
              @if (e.fallback) { <span class="chip amber">fallback</span> }
              @if (e.stream) { <span class="chip">stream</span> }
              <span class="chip outline mono">HTTP {{ e.http_status }}</span>
            </div>
            <div class="rid mono" (click)="copy(e.request_id)" matTooltip="Copy request id">{{ e.request_id }} <mat-icon>content_copy</mat-icon></div>
          </div>
          <button mat-icon-button (click)="closed.emit()" aria-label="Close"><mat-icon>close</mat-icon></button>
        </header>

        <div class="body">
          @if (e.prompt_preview) {
            <section>
              <h4>Prompt preview</h4>
              <pre class="code">{{ e.prompt_preview }}</pre>
            </section>
          }

          <section>
            <h4>Request</h4>
            <dl>
              <dt>Time</dt><dd>{{ e.created_at | localTime }} <span class="muted">({{ e.created_at | ago }})</span></dd>
              <dt>Team</dt><dd>{{ e.team }} <span class="mono muted">{{ e.key_hint }}</span></dd>
              <dt>Requested model</dt><dd class="mono">{{ e.requested_model }}</dd>
              <dt>Route tier</dt><dd class="mono">{{ e.route_tier ?? '—' }}</dd>
              <dt>Resolved</dt><dd class="mono">{{ e.resolved_provider ?? '—' }} / {{ e.resolved_model ?? '—' }}</dd>
              <dt>Error type</dt><dd class="mono">{{ e.error_type ?? '—' }}</dd>
            </dl>
          </section>

          <section>
            <h4>Usage &amp; latency</h4>
            <dl>
              <dt>Prompt tokens</dt><dd class="mono">{{ e.prompt_tokens | int }}</dd>
              <dt>Completion tokens</dt><dd class="mono">{{ e.completion_tokens | int }}</dd>
              <dt>Tokens saved</dt><dd class="mono">{{ e.tokens_saved | int }}</dd>
              <dt>Cost</dt><dd class="mono">{{ e.cost_usd | usd: 8 }}</dd>
              <dt>Latency</dt><dd class="mono">{{ e.latency_ms | ms }}</dd>
              <dt>Upstream latency</dt><dd class="mono">{{ e.upstream_latency_ms | ms }}</dd>
              <dt>Gateway overhead</dt><dd class="mono">{{ overhead() }}</dd>
              <dt>Retries</dt><dd class="mono">{{ e.retries }}</dd>
            </dl>
          </section>

          <section>
            <h4>Semantic cache</h4>
            <dl>
              <dt>Cache</dt><dd>
                @if (e.cache === 'hit') { <span class="chip blue">hit</span> } @else { <span class="chip">{{ e.cache ?? '—' }}</span> }
              </dd>
              <dt>Similarity</dt><dd class="mono">{{ e.cache_similarity !== null ? e.cache_similarity.toFixed(4) : '—' }}</dd>
              <dt>Bypass reason</dt><dd class="mono">{{ e.cache_bypass_reason ?? '—' }}</dd>
            </dl>
          </section>

          <section>
            <h4>Route reason</h4>
            @if (e.route_reason; as r) {
              <div class="route card-lite">
                <div class="row wrap">
                  <span class="chip violet">{{ r.tier }}</span>
                  <span class="mono small">score {{ r.score.toFixed(2) }}</span>
                  <span class="mono small muted">layer {{ r.layer }}</span>
                </div>
                @if (r.signals.length) {
                  <div class="row wrap sig">@for (s of r.signals; track s) { <span class="chip outline mono">{{ s }}</span> }</div>
                }
                @if (r.knn) {
                  <div class="row wrap sig"><span class="muted small">kNN votes:</span>
                    @for (kv of r.knn | keyvalue; track kv.key) { <span class="chip mono">{{ kv.key }}: {{ kv.value }}</span> }
                  </div>
                }
                <p class="reason">{{ r.reason }}</p>
              </div>
            } @else {
              <p class="muted small">No routing decision (model was not <span class="mono">auto</span>).</p>
            }
          </section>

          <section>
            <h4>Attempts</h4>
            @if (e.attempts?.length) {
              <ol class="attempts">
                @for (a of e.attempts; track $index) {
                  <li [class.okay]="a.status >= 200 && a.status < 300">
                    <div class="row">
                      <span class="dot" [class.green]="a.status >= 200 && a.status < 300" [class.red]="a.status >= 400 || a.status === 0"></span>
                      <span class="mono">{{ a.provider }}/{{ a.model }}</span>
                      <span class="grow"></span>
                      <span class="chip mono" [class.green]="a.status >= 200 && a.status < 300" [class.red]="a.status >= 400 || a.status === 0">{{ a.status }}</span>
                      <span class="mono small muted">{{ a.latency_ms | ms }}</span>
                    </div>
                    @if (a.error) { <div class="err mono">{{ a.error }}</div> }
                  </li>
                }
              </ol>
            } @else {
              <p class="muted small">No upstream attempts (cache hit or rejected before routing).</p>
            }
          </section>
        </div>
      }
    </aside>
  `,
  styles: `
    .backdrop { position: fixed; inset: 0; background: rgba(0,0,0,0.35); opacity: 0; pointer-events: none; transition: opacity .2s; z-index: 900; }
    .backdrop.open { opacity: 1; pointer-events: auto; }
    .drawer {
      position: fixed; top: 0; right: 0; bottom: 0; width: min(520px, 100vw); z-index: 901;
      background: var(--p-surface); border-left: 1px solid var(--p-border);
      transform: translateX(100%); transition: transform .25s cubic-bezier(.2,.8,.2,1);
      display: flex; flex-direction: column; box-shadow: -20px 0 40px rgba(0,0,0,0.25);
    }
    .drawer.open { transform: translateX(0); }
    header { display: flex; align-items: flex-start; gap: 8px; padding: 18px 18px 14px 22px; border-bottom: 1px solid var(--p-border); }
    .rid { margin-top: 10px; font-size: 12px; color: var(--p-muted); cursor: pointer; display: inline-flex; align-items: center; gap: 4px; word-break: break-all; }
    .rid mat-icon { font-size: 14px; width: 14px; height: 14px; }
    .body { overflow-y: auto; padding: 8px 22px 32px; }
    section { padding: 14px 0; border-bottom: 1px solid var(--p-border); }
    section:last-child { border-bottom: none; }
    h4 { margin: 0 0 10px; font-size: 12px; text-transform: uppercase; letter-spacing: .06em; color: var(--p-muted); font-weight: 600; }
    dl { display: grid; grid-template-columns: 150px 1fr; gap: 7px 12px; margin: 0; font-size: 13px; }
    dt { color: var(--p-muted); }
    dd { margin: 0; word-break: break-word; }
    .card-lite { border: 1px solid var(--p-border); border-radius: 10px; padding: 12px; background: var(--p-surface-2); }
    .sig { margin-top: 8px; gap: 6px; }
    .reason { margin: 10px 0 0; font-size: 13px; line-height: 1.5; }
    .attempts { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 8px; }
    .attempts li { border: 1px solid var(--p-border); border-radius: 10px; padding: 10px 12px; font-size: 13px; }
    .attempts .row { gap: 8px; }
    .err { margin-top: 6px; color: var(--p-red); font-size: 12px; }
  `,
})
export class LogDrawerComponent {
  private readonly clipboard = inject(Clipboard);
  readonly entry = input<LogEntry | null>(null);
  readonly closed = output<void>();

  readonly overhead = computed(() => {
    const e = this.entry();
    if (!e || e.upstream_latency_ms === null || e.upstream_latency_ms === undefined) return '—';
    return `${Math.max(0, Math.round(e.latency_ms - e.upstream_latency_ms))} ms`;
  });

  @HostListener('document:keydown.escape')
  onEsc(): void {
    if (this.entry()) this.closed.emit();
  }

  copy(text: string): void {
    this.clipboard.copy(text);
  }
}
