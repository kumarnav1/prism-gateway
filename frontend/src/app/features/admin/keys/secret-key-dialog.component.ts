import { Clipboard } from '@angular/cdk/clipboard';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { KeyWithSecret } from '../../../core/models';

export interface SecretKeyData {
  result: KeyWithSecret;
  action: 'created' | 'rotated';
}

/** Shows a freshly issued virtual key exactly once. */
@Component({
  selector: 'p-secret-key-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatDialogModule, MatButtonModule, MatIconModule],
  template: `
    <h2 mat-dialog-title class="title"><mat-icon>key</mat-icon> {{ data.action === 'created' ? 'Team created' : 'Key rotated' }}: {{ data.result.key.team }}</h2>
    <mat-dialog-content>
      <p class="muted">{{ data.action === 'created'
        ? 'Send this virtual key to the team lead over a secure channel. It is used both by their application and to sign in to the team portal.'
        : 'The previous key stopped working immediately. Share the new key with the team.' }}</p>
      <div class="secret">
        <code class="mono">{{ data.result.virtual_key }}</code>
        <button mat-flat-button class="btn-prism" (click)="copy()"><mat-icon>{{ copied() ? 'check' : 'content_copy' }}</mat-icon> {{ copied() ? 'Copied' : 'Copy' }}</button>
      </div>
      <div class="warn"><mat-icon>warning</mat-icon><span><strong>You won't see this key again.</strong> Prism stores only its SHA-256 hash.</span></div>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button mat-dialog-close>I've saved it</button>
    </mat-dialog-actions>
  `,
  styles: `
    .title { display: flex; align-items: center; gap: 10px; }
    .title mat-icon { color: var(--p-accent); }
    .secret {
      display: flex; align-items: center; gap: 12px; padding: 14px 16px; margin: 14px 0; border-radius: 12px;
      border: 1px solid color-mix(in srgb, var(--p-accent) 45%, transparent); background: var(--p-violet-bg);
    }
    .secret code { flex: 1; font-size: 15px; word-break: break-all; color: var(--p-text); user-select: all; }
    .warn { display: flex; gap: 8px; align-items: center; color: var(--p-amber); font-size: 13.5px; }
  `,
})
export class SecretKeyDialogComponent {
  readonly data = inject<SecretKeyData>(MAT_DIALOG_DATA);
  private readonly clipboard = inject(Clipboard);
  readonly copied = signal(false);

  copy(): void {
    this.copied.set(this.clipboard.copy(this.data.result.virtual_key));
    setTimeout(() => this.copied.set(false), 2500);
  }
}
