import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ADMIN_TOKEN, API_BASE } from './config';
import { CacheStats, HealthResponse, KeyInfo, LogsResponse, UsageSummary } from './models';

/** Thin client for the read-only admin plane of the gateway. */
@Injectable({ providedIn: 'root' })
export class PrismApi {
  private readonly http = inject(HttpClient);
  readonly baseUrl = API_BASE;
  private readonly auth = { headers: { 'x-admin-token': ADMIN_TOKEN } };

  keys(): Observable<KeyInfo[]> {
    return this.http.get<KeyInfo[]>(`${API_BASE}/admin/keys`, this.auth);
  }

  usage(key: string): Observable<UsageSummary> {
    return this.http.get<UsageSummary>(`${API_BASE}/admin/usage`, {
      ...this.auth,
      params: { key },
    });
  }

  logs(limit = 40): Observable<LogsResponse> {
    return this.http.get<LogsResponse>(`${API_BASE}/admin/logs`, {
      ...this.auth,
      params: { limit },
    });
  }

  cacheStats(): Observable<CacheStats> {
    return this.http.get<CacheStats>(`${API_BASE}/admin/cache/stats`, this.auth);
  }

  providerHealth(): Observable<HealthResponse> {
    return this.http.get<HealthResponse>(`${API_BASE}/admin/providers/health`, this.auth);
  }
}
