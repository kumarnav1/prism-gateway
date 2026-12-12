import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatAutocompleteModule } from '@angular/material/autocomplete';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { PlaygroundComponent } from '../../shared/playground/playground.component';
import { DEMO_KEYS } from '../../shared/samples';

@Component({
  selector: 'p-admin-playground',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, MatFormFieldModule, MatInputModule, MatAutocompleteModule, MatIconModule, PlaygroundComponent],
  template: `
    <div class="page">
      <div class="page-header">
        <div>
          <h1>Playground</h1>
          <p>Act as any team's application: requests use the virtual key below, so limits, budget, allowlist and cache apply.</p>
        </div>
      </div>
      <div class="card keybar">
        <mat-form-field appearance="outline" class="key" subscriptSizing="dynamic">
          <mat-label>Team virtual key</mat-label>
          <mat-icon matPrefix>key</mat-icon>
          <input matInput class="mono" [ngModel]="key()" (ngModelChange)="key.set($event)" [matAutocomplete]="auto" spellcheck="false" autocomplete="off" />
          <mat-autocomplete #auto="matAutocomplete">
            @for (k of demoKeys; track k.key) {
              <mat-option [value]="k.key"><span class="mono">{{ k.key }}</span> <span class="muted small">· {{ k.team }}</span></mat-option>
            }
          </mat-autocomplete>
          <mat-hint>Pick one of the 4 seeded demo keys or paste any key you created.</mat-hint>
        </mat-form-field>
      </div>
      <p-playground [apiKey]="key()" />
    </div>
  `,
  styles: `
    .keybar { padding: 16px 20px 10px; }
    .key { width: 100%; max-width: 560px; }
  `,
})
export class AdminPlaygroundComponent {
  readonly demoKeys = DEMO_KEYS;
  readonly key = signal(DEMO_KEYS[0].key);
}
