import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { AbstractControl, FormBuilder, ReactiveFormsModule, ValidationErrors, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { forkJoin, of, catchError } from 'rxjs';
import { AdminApiService } from '../../../core/api/admin-api.service';
import { CreateKeyRequest, KeyView, KeyWithSecret, UpdateKeyRequest } from '../../../core/models';
import { errorMessage } from '../../../core/notify.service';

export interface KeyFormData {
  /** Present when editing. */
  key?: KeyView;
}

/** Result: a KeyWithSecret on create, a KeyView on edit. */
export type KeyFormResult = { kind: 'created'; value: KeyWithSecret } | { kind: 'updated'; value: KeyView };

export const TEAM_PATTERN = /^[a-z0-9][a-z0-9-]{1,40}$/;

/** cache_threshold must be in (0, 1]. */
function thresholdValidator(c: AbstractControl): ValidationErrors | null {
  const v = c.value as number | null;
  if (v === null || v === undefined || (typeof v === 'string' && v === '')) return null;
  return v > 0 && v <= 1 ? null : { threshold: true };
}

function integerValidator(c: AbstractControl): ValidationErrors | null {
  const v = c.value as number | null;
  if (v === null || v === undefined || (typeof v === 'string' && v === '')) return null;
  return Number.isInteger(Number(v)) ? null : { integer: true };
}

@Component({
  selector: 'p-key-form-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, MatDialogModule, MatFormFieldModule, MatInputModule, MatSelectModule, MatSlideToggleModule, MatButtonModule, MatIconModule, MatProgressSpinnerModule],
  template: `
    <h2 mat-dialog-title>{{ editing ? 'Edit team "' + data.key!.team + '"' : 'Create team' }}</h2>
    <form [formGroup]="form" (ngSubmit)="submit()">
      <mat-dialog-content class="content">
        @if (!editing) {
          <mat-form-field appearance="outline" class="full">
            <mat-label>Team name</mat-label>
            <input matInput class="mono" formControlName="team" placeholder="search-prod" autocomplete="off" />
            <mat-hint>Lowercase letters, digits and dashes; 2–41 chars, starting with a letter or digit.</mat-hint>
            @if (form.controls.team.hasError('required')) { <mat-error>Team name is required</mat-error> }
            @else if (form.controls.team.hasError('pattern')) { <mat-error>Must match ^[a-z0-9][a-z0-9-]{{ '{' }}1,40{{ '}' }}$</mat-error> }
          </mat-form-field>
        }

        <mat-form-field appearance="outline" class="full">
          <mat-label>Description (optional)</mat-label>
          <input matInput formControlName="description" />
        </mat-form-field>

        <div class="two">
          <mat-form-field appearance="outline">
            <mat-label>Monthly budget (USD)</mat-label>
            <span matTextPrefix>$&nbsp;</span>
            <input matInput type="number" formControlName="monthly_budget_usd" min="0" step="any" />
            @if (form.controls.monthly_budget_usd.hasError('required')) { <mat-error>Required</mat-error> }
            @else if (form.controls.monthly_budget_usd.hasError('min')) { <mat-error>Must be ≥ 0</mat-error> }
          </mat-form-field>
          <mat-form-field appearance="outline">
            <mat-label>Rate limit (requests / min)</mat-label>
            <input matInput type="number" formControlName="rpm_limit" min="1" max="100000" step="1" />
            @if (form.controls.rpm_limit.hasError('required')) { <mat-error>Required</mat-error> }
            @else if (form.controls.rpm_limit.invalid) { <mat-error>Whole number between 1 and 100000</mat-error> }
          </mat-form-field>
        </div>

        <mat-form-field appearance="outline" class="full">
          <mat-label>Model allowlist</mat-label>
          <mat-select formControlName="model_allowlist" multiple>
            @for (m of modelOptions(); track m.value) {
              <mat-option [value]="m.value"><span class="mono">{{ m.value }}</span> <span class="muted small">{{ m.kind }}</span></mat-option>
            }
          </mat-select>
          <mat-hint>Aliases (fast, smart, auto) or raw provider models.</mat-hint>
          @if (form.controls.model_allowlist.invalid) { <mat-error>Select at least one model</mat-error> }
        </mat-form-field>

        <div class="cache-box">
          <mat-slide-toggle formControlName="cache_enabled">Semantic cache</mat-slide-toggle>
          <div class="two">
            <mat-form-field appearance="outline">
              <mat-label>Similarity threshold</mat-label>
              <input matInput type="number" formControlName="cache_threshold" min="0" max="1" step="0.01" />
              <mat-hint>In (0, 1]; higher = stricter. Optional.</mat-hint>
              @if (form.controls.cache_threshold.invalid) { <mat-error>Must be &gt; 0 and ≤ 1</mat-error> }
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Entry TTL (seconds)</mat-label>
              <input matInput type="number" formControlName="cache_ttl_seconds" min="1" step="1" />
              <mat-hint>Optional, e.g. 86400 = 1 day.</mat-hint>
              @if (form.controls.cache_ttl_seconds.invalid) { <mat-error>Positive whole number</mat-error> }
            </mat-form-field>
          </div>
        </div>

        @if (error()) { <div class="error-banner"><mat-icon>error</mat-icon><span>{{ error() }}</span></div> }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <button mat-button type="button" mat-dialog-close>Cancel</button>
        <button mat-flat-button class="btn-prism" type="submit" [disabled]="busy()">
          @if (busy()) { <mat-spinner diameter="18" /> } @else { {{ editing ? 'Save changes' : 'Create team' }} }
        </button>
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    .content { display: flex; flex-direction: column; gap: 6px; padding-top: 8px !important; }
    .two { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
    @media (max-width: 560px) { .two { grid-template-columns: 1fr; } }
    .cache-box { border: 1px solid var(--p-border); border-radius: 12px; padding: 14px 14px 4px; display: flex; flex-direction: column; gap: 14px; margin-bottom: 8px; }
  `,
})
export class KeyFormDialogComponent {
  readonly data = inject<KeyFormData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<KeyFormDialogComponent, KeyFormResult>>(MatDialogRef);
  private readonly api = inject(AdminApiService);
  private readonly fb = inject(FormBuilder);

  readonly editing = !!this.data.key;
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly modelOptions = signal<{ value: string; kind: string }[]>([
    { value: 'fast', kind: 'alias' },
    { value: 'smart', kind: 'alias' },
    { value: 'auto', kind: 'alias · router' },
  ]);

  readonly form = this.fb.group({
    team: this.fb.nonNullable.control(this.data.key?.team ?? '', this.editing ? [] : [Validators.required, Validators.pattern(TEAM_PATTERN)]),
    description: this.fb.control<string | null>(this.data.key?.description ?? null),
    monthly_budget_usd: this.fb.control<number | null>(this.data.key?.monthly_budget_usd ?? 10, [Validators.required, Validators.min(0)]),
    rpm_limit: this.fb.control<number | null>(this.data.key?.rpm_limit ?? 60, [Validators.required, Validators.min(1), Validators.max(100000), integerValidator]),
    model_allowlist: this.fb.nonNullable.control<string[]>(this.data.key?.model_allowlist ?? ['fast'], [Validators.required, Validators.minLength(1)]),
    cache_enabled: this.fb.nonNullable.control(this.data.key?.cache_enabled ?? true),
    cache_threshold: this.fb.control<number | null>(this.data.key?.cache_threshold ?? 0.92, [thresholdValidator]),
    cache_ttl_seconds: this.fb.control<number | null>(this.data.key?.cache_ttl_seconds ?? 86400, [Validators.min(1), integerValidator]),
  });

  constructor() {
    forkJoin({
      aliases: this.api.aliases().pipe(catchError(() => of({ items: [] }))),
      providers: this.api.providers().pipe(catchError(() => of({ items: [] }))),
    }).subscribe(({ aliases, providers }) => {
      const opts = new Map<string, string>();
      for (const o of this.modelOptions()) opts.set(o.value, o.kind);
      for (const a of aliases.items) opts.set(a.alias, a.kind === 'router' ? 'alias · router' : 'alias');
      for (const p of providers.items) for (const m of p.models) if (!opts.has(m)) opts.set(m, `model · ${p.name}`);
      for (const m of this.form.controls.model_allowlist.value) if (!opts.has(m)) opts.set(m, 'current');
      this.modelOptions.set([...opts].map(([value, kind]) => ({ value, kind })));
    });
  }

  submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const v = this.form.getRawValue();
    const description = v.description?.trim() ? v.description.trim() : null;
    this.busy.set(true);
    this.error.set(null);

    if (!this.editing) {
      const body: CreateKeyRequest = {
        team: v.team.trim(),
        monthly_budget_usd: Number(v.monthly_budget_usd),
        rpm_limit: Number(v.rpm_limit),
        model_allowlist: v.model_allowlist,
        cache_enabled: v.cache_enabled,
      };
      if (description) body.description = description;
      if (v.cache_threshold !== null && `${v.cache_threshold}` !== '') body.cache_threshold = Number(v.cache_threshold);
      if (v.cache_ttl_seconds !== null && `${v.cache_ttl_seconds}` !== '') body.cache_ttl_seconds = Number(v.cache_ttl_seconds);
      this.api.createKey(body).subscribe({
        next: (r) => this.ref.close({ kind: 'created', value: r }),
        error: (e) => this.fail(e),
      });
      return;
    }

    // PATCH only the fields that changed.
    const k = this.data.key!;
    const body: UpdateKeyRequest = {};
    if (description !== (k.description ?? null)) body.description = description;
    if (Number(v.monthly_budget_usd) !== k.monthly_budget_usd) body.monthly_budget_usd = Number(v.monthly_budget_usd);
    if (Number(v.rpm_limit) !== k.rpm_limit) body.rpm_limit = Number(v.rpm_limit);
    if (!sameSet(v.model_allowlist, k.model_allowlist)) body.model_allowlist = v.model_allowlist;
    if (v.cache_enabled !== k.cache_enabled) body.cache_enabled = v.cache_enabled;
    if (v.cache_threshold !== null && `${v.cache_threshold}` !== '' && Number(v.cache_threshold) !== k.cache_threshold) body.cache_threshold = Number(v.cache_threshold);
    if (v.cache_ttl_seconds !== null && `${v.cache_ttl_seconds}` !== '' && Number(v.cache_ttl_seconds) !== k.cache_ttl_seconds) body.cache_ttl_seconds = Number(v.cache_ttl_seconds);
    if (Object.keys(body).length === 0) {
      this.ref.close();
      return;
    }
    this.api.updateKey(k.id, body).subscribe({
      next: (r) => this.ref.close({ kind: 'updated', value: r }),
      error: (e) => this.fail(e),
    });
  }

  private fail(e: unknown): void {
    this.busy.set(false);
    this.error.set(errorMessage(e));
  }
}

function sameSet(a: string[], b: string[]): boolean {
  return a.length === b.length && a.every((x) => b.includes(x));
}
