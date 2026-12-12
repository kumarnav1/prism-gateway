import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { apiUrl } from '../api-url';
import { AliasView, ItemList, KeyView, LogPage, UsageSummary } from '../models';
import { params } from './params';

/** Team portal endpoints (`Authorization: Bearer <virtual key>`, added by the interceptor). */
@Injectable({ providedIn: 'root' })
export class TeamApiService {
  private readonly http = inject(HttpClient);

  me(): Observable<KeyView> {
    return this.http.get<KeyView>(apiUrl('/v1/me'));
  }

  usage(range: { from?: string; to?: string } = {}): Observable<UsageSummary> {
    return this.http.get<UsageSummary>(apiUrl('/v1/me/usage'), { params: params(range) });
  }

  logs(query: { limit?: number; before?: string | null } = {}): Observable<LogPage> {
    return this.http.get<LogPage>(apiUrl('/v1/me/logs'), { params: params(query) });
  }

  models(): Observable<ItemList<AliasView>> {
    return this.http.get<ItemList<AliasView>>(apiUrl('/v1/me/models'));
  }
}

