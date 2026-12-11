import { DatePipe } from '@angular/common';
import { Component, OnDestroy, OnInit, computed, inject, signal } from '@angular/core';
import { forkJoin, of, switchMap, map, finalize, catchError } from 'rxjs';
import { API_BASE } from '../config';
import { PrismApi } from '../prism-api';
import {
  CacheStats,
  LogEntry,
  LogsResponse,
  ProviderStat,
  UsageRow,
  UsageSummary,
} from '../models';

const REFRESH_MS = 10_000;

@Component({
  selector: 'app-dashboard',
  imports: [DatePipe],
  templateUrl: './dashboard.html',
  styleUrl: './dashboard.css',
})
export class Dashboard implements OnInit, OnDestroy {
  private readonly api = inject(PrismApi);

  protected readonly baseUrl = API_BASE;
  protected readonly usage = signal<UsageRow[]>([]);
  protected readonly logs = signal<LogEntry[]>([]);
  protected readonly cache = signal<CacheStats | null>(null);
  protected readonly health = signal<ProviderStat[]>([]);
  protected readonly healthWindow = signal(60);
  protected readonly p95Limit = signal(5000);
  protected readonly loading = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly lastUpdated = signal<Date | null>(null);
  protected readonly autoRefresh = signal(true);

  private timer?: ReturnType<typeof setInterval>;

  protected readonly totals = computed(() => {
    const rows = this.usage();
    return {
      requests: rows.reduce((sum, row) => sum + row.usage.requests, 0),
      cost: rows.reduce((sum, row) => sum + row.usage.cost_usd, 0),
      promptTokens: rows.reduce((sum, row) => sum + row.usage.prompt_tokens, 0),
      completionTokens: rows.reduce((sum, row) => sum + row.usage.completion_tokens, 0),
      cacheHits: rows.reduce((sum, row) => sum + row.usage.cache_hits, 0),
    };
  });

  protected readonly healthyProviders = computed(
    () => this.health().filter((provider) => provider.healthy).length,
  );

  ngOnInit(): void {
    this.refresh();
    this.timer = setInterval(() => {
      if (this.autoRefresh()) {
        this.refresh();
      }
    }, REFRESH_MS);
  }

  ngOnDestroy(): void {
    if (this.timer) {
      clearInterval(this.timer);
    }
  }

  protected toggleAuto(): void {
    this.autoRefresh.update((on) => !on);
  }

  protected refresh(): void {
    this.loading.set(true);
    this.error.set(null);

    forkJoin({
      usage: this.api.keys().pipe(
        switchMap((keys) => {
          if (keys.length === 0) {
            return of([] as UsageRow[]);
          }
          return forkJoin(
            keys.map((info) =>
              this.api.usage(info.virtual_key).pipe(
                map((usage: UsageSummary) => ({ info, usage })),
                catchError(() => of({ info, usage: emptyUsage(info.virtual_key) })),
              ),
            ),
          );
        }),
      ),
      logs: this.api.logs(40),
      cache: this.api.cacheStats(),
      health: this.api.providerHealth(),
    })
      .pipe(finalize(() => this.loading.set(false)))
      .subscribe({
        next: ({ usage, logs, cache, health }) => {
          this.usage.set(usage);
          this.logs.set((logs as LogsResponse).entries);
          this.cache.set(cache);
          this.healthWindow.set(health.window_seconds ?? 60);
          this.p95Limit.set(health.p95_latency_ms ?? 5000);
          this.health.set(
            Object.values(health.providers).sort((a, b) => a.provider.localeCompare(b.provider)),
          );
          this.lastUpdated.set(new Date());
        },
        error: (err: unknown) => {
          this.error.set(describeError(err));
          this.lastUpdated.set(new Date());
        },
      });
  }

  protected money(value: number | null | undefined): string {
    if (value === null || value === undefined) {
      return '—';
    }
    return `$${value.toFixed(Math.abs(value) < 0.01 ? 6 : 2)}`;
  }

  protected percent(value: number | null | undefined): string {
    return `${((value ?? 0) * 100).toFixed(1)}%`;
  }

  protected budgetPercent(row: UsageRow): number {
    const budget = row.info.monthly_budget_usd;
    if (!budget) {
      return 0;
    }
    return Math.min(100, (row.usage.cost_usd / budget) * 100);
  }

  /** `prism-sk-search-1a2b3c` -> `search-1a2b3c`; the full value stays in the title. */
  protected shortKey(key: string | null): string {
    if (!key) {
      return 'unknown';
    }
    return key.startsWith('prism-sk-') ? key.slice('prism-sk-'.length) : key;
  }

  protected tokens(entry: LogEntry): number {
    return (entry.prompt_tokens ?? 0) + (entry.completion_tokens ?? 0);
  }

  protected providerOf(entry: LogEntry): string {
    return entry.resolved_provider ?? '—';
  }

  protected providerDetail(entry: LogEntry): string {
    return entry.resolved_provider && entry.resolved_model
      ? `${entry.resolved_provider}/${entry.resolved_model}`
      : '';
  }

  protected statusClass(status: string): string {
    if (status === 'ok' || status === 'cache_hit') {
      return 'chip ok';
    }
    if (status.startsWith('rejected_')) {
      return 'chip warn';
    }
    return 'chip bad';
  }
}

function emptyUsage(key: string): UsageSummary {
  return {
    key,
    from: '',
    to: '',
    requests: 0,
    prompt_tokens: 0,
    completion_tokens: 0,
    cost_usd: 0,
    cache_hits: 0,
    reserved_usd: 0,
    by_period: [],
  };
}

function describeError(err: unknown): string {
  if (typeof err === 'object' && err !== null && 'status' in err) {
    const status = (err as { status: number }).status;
    if (status === 401) {
      return 'Your session expired. Sign in again.';
    }
    if (status === 403) {
      return 'This area is for admin accounts.';
    }
    if (status === 0) {
      return 'Cannot reach the gateway. Is it running on ' + API_BASE + '?';
    }
    return `The gateway returned HTTP ${status}.`;
  }
  return 'Unexpected error while loading console data.';
}
