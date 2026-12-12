import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatTabsModule } from '@angular/material/tabs';
import { MatTooltipModule } from '@angular/material/tooltip';
import { map } from 'rxjs';
import { AuthService, LoginError } from '../../core/auth.service';
import { ThemeService } from '../../core/theme.service';
import { DEMO_KEYS } from '../../shared/samples';

const REASONS: Record<string, string> = {
  key_rejected: 'Your session ended: the gateway rejected the virtual key (rotated, disabled or invalid). Please sign in again.',
  admin_expired: 'Your admin session ended: the admin token was rejected. Please sign in again.',
};

@Component({
  selector: 'p-login',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, MatTabsModule, MatFormFieldModule, MatInputModule, MatButtonModule, MatIconModule, MatProgressSpinnerModule, MatTooltipModule],
  templateUrl: './login.component.html',
  styleUrl: './login.component.scss',
})
export class LoginComponent {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  readonly theme = inject(ThemeService);

  readonly demoKeys = DEMO_KEYS;
  readonly tab = signal(0);
  readonly teamKey = signal('');
  readonly adminToken = signal('');
  readonly showToken = signal(false);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  private readonly reason = toSignal(inject(ActivatedRoute).queryParamMap.pipe(map((q) => q.get('reason'))), { initialValue: null });
  readonly notice = computed(() => {
    const r = this.reason();
    return r ? (REASONS[r] ?? null) : null;
  });

  async submitTeam(): Promise<void> {
    if (!this.teamKey().trim() || this.busy()) return;
    await this.run(async () => {
      await this.auth.loginTeam(this.teamKey());
      await this.router.navigateByUrl('/team/dashboard');
    });
  }

  async submitAdmin(): Promise<void> {
    if (!this.adminToken().trim() || this.busy()) return;
    await this.run(async () => {
      await this.auth.loginAdmin(this.adminToken());
      await this.router.navigateByUrl('/admin/overview');
    });
  }

  useDemoKey(key: string): void {
    this.teamKey.set(key);
    this.error.set(null);
  }

  private async run(fn: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.error.set(null);
    try {
      await fn();
    } catch (e) {
      this.error.set(e instanceof LoginError ? e.message : 'Login failed.');
    } finally {
      this.busy.set(false);
    }
  }
}
