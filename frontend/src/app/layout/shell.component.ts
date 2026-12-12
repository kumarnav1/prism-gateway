import { BreakpointObserver } from '@angular/cdk/layout';
import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatSidenavModule } from '@angular/material/sidenav';
import { MatTooltipModule } from '@angular/material/tooltip';
import { filter, map } from 'rxjs';
import { AuthService } from '../core/auth.service';
import { HealthService } from '../core/health.service';
import { RefreshService } from '../core/refresh.service';
import { ThemeService } from '../core/theme.service';
import { AgoPipe } from '../shared/pipes';

interface NavItem {
  path: string;
  label: string;
  icon: string;
}

const TEAM_NAV: NavItem[] = [
  { path: '/team/dashboard', label: 'Dashboard', icon: 'space_dashboard' },
  { path: '/team/activity', label: 'Activity', icon: 'receipt_long' },
  { path: '/team/models', label: 'Models', icon: 'hub' },
  { path: '/team/playground', label: 'Playground', icon: 'terminal' },
  { path: '/team/limits', label: 'My Limits', icon: 'tune' },
];

const ADMIN_NAV: NavItem[] = [
  { path: '/admin/overview', label: 'Overview', icon: 'monitoring' },
  { path: '/admin/requests', label: 'Requests', icon: 'receipt_long' },
  { path: '/admin/cache', label: 'Cache', icon: 'bolt' },
  { path: '/admin/keys', label: 'Keys', icon: 'key' },
  { path: '/admin/providers', label: 'Providers & Chaos', icon: 'dns' },
  { path: '/admin/routing', label: 'Routing', icon: 'alt_route' },
  { path: '/admin/playground', label: 'Playground', icon: 'terminal' },
];

@Component({
  selector: 'p-shell',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterOutlet, RouterLink, RouterLinkActive, MatSidenavModule, MatIconModule, MatButtonModule, MatTooltipModule, AgoPipe],
  templateUrl: './shell.component.html',
  styleUrl: './shell.component.scss',
})
export class ShellComponent implements OnInit, OnDestroy {
  readonly auth = inject(AuthService);
  readonly health = inject(HealthService);
  readonly refresh = inject(RefreshService);
  readonly theme = inject(ThemeService);
  private readonly router = inject(Router);

  readonly isMobile = toSignal(inject(BreakpointObserver).observe('(max-width: 860px)').pipe(map((r) => r.matches)), { initialValue: false });
  readonly collapsed = signal(localStorage.getItem('prism-nav-collapsed') === '1');
  readonly mobileOpen = signal(false);

  readonly nav = computed(() => (this.auth.role() === 'admin' ? ADMIN_NAV : TEAM_NAV));
  readonly currentUrl = toSignal(
    this.router.events.pipe(
      filter((e): e is NavigationEnd => e instanceof NavigationEnd),
      map((e) => e.urlAfterRedirects),
    ),
    { initialValue: this.router.url },
  );
  readonly pageTitle = computed(() => this.nav().find((n) => this.currentUrl().startsWith(n.path))?.label ?? '');

  readonly healthLabel = computed(() => {
    const s = this.health.status();
    return s === 'up' ? 'Gateway healthy' : s === 'down' ? 'Gateway unreachable' : 'Checking gateway…';
  });

  ngOnInit(): void {
    this.health.start();
  }

  ngOnDestroy(): void {
    this.health.stop();
  }

  toggleNav(): void {
    if (this.isMobile()) {
      this.mobileOpen.update((o) => !o);
    } else {
      this.collapsed.update((c) => !c);
      localStorage.setItem('prism-nav-collapsed', this.collapsed() ? '1' : '0');
    }
  }

  onNavClick(): void {
    if (this.isMobile()) this.mobileOpen.set(false);
  }

  logout(): void {
    this.auth.logout();
  }
}
