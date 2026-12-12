import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { apiUrl } from '../api-url';
import {
  AliasView,
  CacheFlushResult,
  CacheStats,
  ChaosConfig,
  ChaosRequest,
  CreateKeyRequest,
  ItemList,
  KeyView,
  KeyWithSecret,
  LogPage,
  LogStatus,
  Overview,
  ProviderView,
  RouteDecision,
  RouteEvalResult,
  UpdateKeyRequest,
  UsageSummary,
} from '../models';
import { params } from './params';

/** Admin plane endpoints (`X-Admin-Token`, added by the interceptor). */
@Injectable({ providedIn: 'root' })
export class AdminApiService {
  private readonly http = inject(HttpClient);

  overview(range: { from?: string; to?: string } = {}): Observable<Overview> {
    return this.http.get<Overview>(apiUrl('/admin/overview'), { params: params(range) });
  }

  /** Without `key`: one UsageSummary per team. */
  usageAll(range: { from?: string; to?: string } = {}): Observable<ItemList<UsageSummary>> {
    return this.http.get<ItemList<UsageSummary>>(apiUrl('/admin/usage'), { params: params(range) });
  }

  /** With `key` (raw key, team name or key id): a single UsageSummary. */
  usageFor(key: string, range: { from?: string; to?: string } = {}): Observable<UsageSummary> {
    return this.http.get<UsageSummary>(apiUrl('/admin/usage'), { params: params({ key, ...range }) });
  }

  logs(query: { key?: string | null; status?: LogStatus | null; limit?: number; before?: string | null } = {}): Observable<LogPage> {
    return this.http.get<LogPage>(apiUrl('/admin/logs'), { params: params(query) });
  }

  cacheStats(key?: string | null): Observable<CacheStats> {
    return this.http.get<CacheStats>(apiUrl('/admin/cache/stats'), { params: params({ key }) });
  }

  /** Flush one team's cache (`key` = raw key, team or id) or every team's when omitted. */
  flushCache(key?: string | null): Observable<CacheFlushResult> {
    return this.http.delete<CacheFlushResult>(apiUrl('/admin/cache'), { params: params({ key }) });
  }

  keys(): Observable<ItemList<KeyView>> {
    return this.http.get<ItemList<KeyView>>(apiUrl('/admin/keys'));
  }

  createKey(body: CreateKeyRequest): Observable<KeyWithSecret> {
    return this.http.post<KeyWithSecret>(apiUrl('/admin/keys'), body);
  }

  updateKey(id: string, body: UpdateKeyRequest): Observable<KeyView> {
    return this.http.patch<KeyView>(apiUrl(`/admin/keys/${encodeURIComponent(id)}`), body);
  }

  rotateKey(id: string): Observable<KeyWithSecret> {
    return this.http.post<KeyWithSecret>(apiUrl(`/admin/keys/${encodeURIComponent(id)}/rotate`), null);
  }

  disableKey(id: string): Observable<KeyView> {
    return this.http.post<KeyView>(apiUrl(`/admin/keys/${encodeURIComponent(id)}/disable`), null);
  }

  enableKey(id: string): Observable<KeyView> {
    return this.http.post<KeyView>(apiUrl(`/admin/keys/${encodeURIComponent(id)}/enable`), null);
  }

  /** Resets the current month's budget counter (month_spend_usd -> 0). */
  resetUsage(id: string): Observable<KeyView> {
    return this.http.post<KeyView>(apiUrl(`/admin/keys/${encodeURIComponent(id)}/reset-usage`), null);
  }

  providers():Observable<ItemList<ProviderView>> {
    return this.http.get<ItemList<ProviderView>>(apiUrl('/admin/providers'));
  }

  setChaos(name: string, body: ChaosRequest): Observable<ChaosConfig> {
    return this.http.post<ChaosConfig>(apiUrl(`/admin/providers/${encodeURIComponent(name)}/chaos`), body);
  }

  aliases(): Observable<ItemList<AliasView>> {
    return this.http.get<ItemList<AliasView>>(apiUrl('/admin/aliases'));
  }

  classify(prompt: string): Observable<RouteDecision> {
    return this.http.post<RouteDecision>(apiUrl('/admin/route/classify'), { prompt });
  }

  runEval(): Observable<RouteEvalResult> {
    return this.http.post<RouteEvalResult>(apiUrl('/admin/route/eval'), null);
  }
}
