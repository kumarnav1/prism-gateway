import { KeyValuePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { MatTooltipModule } from '@angular/material/tooltip';
import { AdminApiService } from '../../core/api/admin-api.service';
import { RouteDecision, RouteEvalResult } from '../../core/models';
import { NotifyService, errorMessage } from '../../core/notify.service';
import { PercentPipe } from '../../shared/pipes';
import { SAMPLE_PROMPTS } from '../../shared/samples';

@Component({
  selector: 'p-admin-routing',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, KeyValuePipe, MatButtonModule, MatIconModule, MatFormFieldModule, MatInputModule, MatSelectModule, MatProgressBarModule, MatTooltipModule, PercentPipe],
  template: `
    <div class="page">
      <div class="page-header">
        <div>
          <h1>Routing</h1>
          <p>Evaluate the <span class="mono">auto</span> difficulty router on <span class="mono">data/routing_eval.jsonl</span> and classify single prompts.</p>
        </div>
        <button mat-flat-button class="btn-prism" (click)="runEval()" [disabled]="running()"><mat-icon>play_arrow</mat-icon> {{ running() ? 'Running…' : 'Run eval' }}</button>
      </div>

      @if (running()) { <mat-progress-bar mode="indeterminate" /> }
      @if (evalError()) { <div class="error-banner"><mat-icon>error</mat-icon><span>{{ evalError() }}</span></div> }

      @if (result(); as r) {
        <div class="grid-2">
          <div class="card score">
            <span class="muted small">Prism router accuracy</span>
            <div class="big gradient-text">{{ r.accuracy | pct: 0 }}</div>
            <span class="small">{{ r.correct }} / {{ r.total }} correct</span>
          </div>
          <div class="card score">
            <span class="muted small">Baseline accuracy</span>
            <div class="big base">{{ r.baseline_accuracy | pct: 0 }}</div>
            <span class="small">{{ r.baseline_correct }} / {{ r.total }} correct · <span class="muted">{{ r.baseline_method }}</span></span>
          </div>
        </div>
        <div class="card flush">
          <div class="card-head"><h2>Per case</h2>
            <span class="chip" [class.green]="r.accuracy > r.baseline_accuracy" [class.amber]="r.accuracy <= r.baseline_accuracy">
              {{ r.accuracy > r.baseline_accuracy ? '+' : '' }}{{ ((r.accuracy - r.baseline_accuracy) * 100).toFixed(0) }} pts vs baseline
            </span>
          </div>
          <div class="table-wrap">
            <table class="p-table">
              <thead><tr><th>Case</th><th>Prompt</th><th>Expected</th><th>Actual</th><th></th><th>Baseline</th><th class="right">Score</th><th>Reason</th></tr></thead>
              <tbody>
                @for (c of r.cases; track c.id) {
                  <tr [class.miss]="!c.correct">
                    <td class="mono small nowrap">{{ c.id }}</td>
                    <td class="prompt"><div>{{ c.prompt }}</div><div class="small muted">{{ c.note }}</div></td>
                    <td><span class="chip mono {{ tierClass(c.expected) }}">{{ c.expected }}</span></td>
                    <td><span class="chip mono {{ tierClass(c.actual) }}">{{ c.actual }}</span></td>
                    <td>@if (c.correct) { <mat-icon class="ok">check_circle</mat-icon> } @else { <mat-icon class="bad">cancel</mat-icon> }</td>
                    <td><span class="chip mono" [class.green]="c.baseline === c.expected" [class.red]="c.baseline !== c.expected">{{ c.baseline }}</span></td>
                    <td class="right mono">{{ c.score.toFixed(2) }}</td>
                    <td class="small reason">{{ c.reason }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        </div>
      } @else if (!running()) {
        <div class="card empty"><mat-icon>alt_route</mat-icon><h3>No eval run yet</h3><p>Click "Run eval" to score the router against the labelled set and the length-only baseline.</p></div>
      }

      <div class="card classify">
        <h2>Classify a prompt</h2>
        <div class="row wrap">
          <mat-form-field appearance="outline" class="pick" subscriptSizing="dynamic">
            <mat-label>Load an eval prompt</mat-label>
            <mat-select (selectionChange)="prompt.set($event.value)">
              @for (s of evalSamples; track s.id) { <mat-option [value]="s.messages[0].content"><span class="mono">{{ s.id }}</span> <span class="muted">{{ s.note }}</span></mat-option> }
            </mat-select>
          </mat-form-field>
        </div>
        <mat-form-field appearance="outline" class="full" subscriptSizing="dynamic">
          <mat-label>Prompt</mat-label>
          <textarea matInput rows="3" [ngModel]="prompt()" (ngModelChange)="prompt.set($event)" placeholder="Prove that there are infinitely many primes."></textarea>
        </mat-form-field>
        <div class="row">
          <span class="grow"></span>
          <button mat-flat-button class="btn-prism" (click)="classify()" [disabled]="classifying() || !prompt().trim()"><mat-icon>psychology</mat-icon> Classify</button>
        </div>
        @if (decision(); as d) {
          <div class="decision">
            <div class="row wrap">
              <span class="chip mono big-chip {{ tierClass(d.tier) }}">{{ d.tier }}</span>
              <span class="mono">score {{ d.score.toFixed(3) }}</span>
              <span class="mono muted">layer {{ d.layer }}</span>
            </div>
            @if (d.signals.length) { <div class="row wrap"><span class="muted small">signals</span>@for (s of d.signals; track s) { <span class="chip outline mono">{{ s }}</span> }</div> }
            @if (d.knn) { <div class="row wrap"><span class="muted small">kNN votes</span>@for (kv of d.knn | keyvalue; track kv.key) { <span class="chip mono">{{ kv.key }}: {{ kv.value }}</span> }</div> }
            <p class="reason-text">{{ d.reason }}</p>
          </div>
        }
      </div>
    </div>
  `,
  styles: `
    .score { display: flex; flex-direction: column; gap: 6px; }
    .big { font-size: 54px; font-weight: 700; letter-spacing: -0.04em; line-height: 1.05; }
    .big.base { color: var(--p-muted); }
    .prompt { max-width: 420px; }
    .reason { max-width: 360px; color: var(--p-muted); }
    tr.miss td { background: var(--p-red-bg); }
    mat-icon.ok { color: var(--p-green); }
    mat-icon.bad { color: var(--p-red); }
    .classify { display: flex; flex-direction: column; gap: 12px; }
    .classify h2 { margin: 0; }
    .pick { min-width: 320px; flex: 1; }
    .decision { border: 1px solid var(--p-border); border-radius: 12px; padding: 14px; display: flex; flex-direction: column; gap: 10px; background: var(--p-surface-2); }
    .decision .row { gap: 8px; }
    .big-chip { font-size: 14px; padding: 4px 12px; }
    .reason-text { margin: 0; font-size: 13.5px; line-height: 1.55; }
  `,
})
export class AdminRoutingComponent {
  private readonly api = inject(AdminApiService);
  private readonly notify = inject(NotifyService);
  readonly evalSamples = SAMPLE_PROMPTS.filter((s) => s.group === 'routing_eval');

  readonly result = signal<RouteEvalResult | null>(null);
  readonly running = signal(false);
  readonly evalError = signal<string | null>(null);
  readonly prompt = signal('');
  readonly decision = signal<RouteDecision | null>(null);
  readonly classifying = signal(false);

  tierClass(t: string): string {
    return t === 'smart' ? 'violet' : t === 'fast' ? 'blue' : '';
  }

  runEval(): void {
    this.running.set(true);
    this.evalError.set(null);
    this.api.runEval().subscribe({
      next: (r) => {
        this.result.set(r);
        this.running.set(false);
        this.notify.ok(`Eval done: ${(r.accuracy * 100).toFixed(0)}% vs baseline ${(r.baseline_accuracy * 100).toFixed(0)}%`);
      },
      error: (e) => {
        this.running.set(false);
        this.evalError.set(`Eval failed: ${errorMessage(e)}`);
      },
    });
  }

  classify(): void {
    this.classifying.set(true);
    this.api.classify(this.prompt()).subscribe({
      next: (d) => {
        this.decision.set(d);
        this.classifying.set(false);
      },
      error: (e) => {
        this.classifying.set(false);
        this.notify.apiError('Classify failed', e);
      },
    });
  }
}
