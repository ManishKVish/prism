import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { API_BASE } from './config';
import { CacheStats, HealthResponse, KeyInfo, LogsResponse, UsageSummary } from './models';

/** Thin client for the read-only admin plane. The JWT header comes from the interceptor. */
@Injectable({ providedIn: 'root' })
export class PrismApi {
  private readonly http = inject(HttpClient);
  readonly baseUrl = API_BASE;

  keys(): Observable<KeyInfo[]> {
    return this.http.get<KeyInfo[]>(`${API_BASE}/admin/keys`);
  }

  usage(key: string): Observable<UsageSummary> {
    return this.http.get<UsageSummary>(`${API_BASE}/admin/usage`, { params: { key } });
  }

  logs(limit = 40): Observable<LogsResponse> {
    return this.http.get<LogsResponse>(`${API_BASE}/admin/logs`, { params: { limit } });
  }

  cacheStats(): Observable<CacheStats> {
    return this.http.get<CacheStats>(`${API_BASE}/admin/cache/stats`);
  }

  providerHealth(): Observable<HealthResponse> {
    return this.http.get<HealthResponse>(`${API_BASE}/admin/providers/health`);
  }
}
