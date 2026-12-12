import { HttpClient, HttpErrorResponse, HttpResponse } from '@angular/common/http';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { API_BASE, CONSOLE_URL } from './config';

interface AuthUser {
  username: string;
  display_name: string;
  role: string;
  virtual_key: string | null;
  models: string[];
}

interface Session {
  token: string;
  expires_at: string;
  user: AuthUser;
}

interface ChatChoice {
  message: { role: string; content: string };
}

interface ChatBody {
  choices?: ChatChoice[];
  usage?: { prompt_tokens?: number; completion_tokens?: number };
  error?: { message?: string; type?: string };
}

interface Meta {
  label: string;
  value: string;
}

const STORAGE_KEY = 'prism.chat.session';

/**
 * Aliases that point at the mock providers in data/gateway_config.sample.json.
 * The gateway's provider header is the first check; this list is only needed
 * when the answer came from the cache, where the original provider is not kept.
 */
const MOCK_ALIASES = ['fast', 'smart', 'auto'];

const MOCK_NOTE = 'Mock provider — this is a fixed test reply, not a real AI answer.';
const MOCK_NOTE_CACHED =
  'Mock provider — this saved answer came from a fixed test reply, not a real AI answer.';

@Component({
  selector: 'app-root',
  imports: [FormsModule],
  templateUrl: './app.html',
  styleUrl: './app.css',
})
export class App {
  private readonly http = inject(HttpClient);

  protected readonly baseUrl = API_BASE;
  protected readonly consoleUrl = CONSOLE_URL;
  protected readonly session = signal<Session | null>(restore());
  protected readonly models = computed(() => this.session()?.user.models ?? []);
  /** Only an admin may open the ops console; it will ask for its own sign-in. */
  protected readonly isAdmin = computed(
    () => (this.session()?.user.role ?? '').toUpperCase() === 'ADMIN',
  );

  protected username = '';
  protected password = '';
  protected readonly signingIn = signal(false);
  protected readonly authError = signal<string | null>(null);

  protected readonly model = signal('');
  protected readonly prompt = signal('');
  protected readonly answer = signal<string | null>(null);
  protected readonly meta = signal<Meta[]>([]);
  protected readonly askError = signal<string | null>(null);
  protected readonly busy = signal(false);
  protected readonly wallMs = signal<number | null>(null);
  /** Set when the answer did not come from a real model. Renders a warning. */
  protected readonly mockNote = signal<string | null>(null);

  protected isMockAlias(name: string): boolean {
    return MOCK_ALIASES.includes(name);
  }

  protected signIn(): void {
    if (this.signingIn() || !this.username.trim() || !this.password) {
      return;
    }
    this.signingIn.set(true);
    this.authError.set(null);
    this.http
      .post<{ token: string; expires_at: string; user: AuthUser }>(`${API_BASE}/auth/login`, {
        username: this.username.trim(),
        password: this.password,
      })
      .subscribe({
        next: (session) => {
          this.signingIn.set(false);
          this.password = '';
          this.answer.set(null);
          this.meta.set([]);
          this.askError.set(null);
          this.model.set(session.user.models[0] ?? '');
          this.session.set(session);
          sessionStorage.setItem(STORAGE_KEY, JSON.stringify(session));
        },
        error: (err: HttpErrorResponse) => {
          this.signingIn.set(false);
          this.authError.set(err.status === 401 ? 'Wrong username or password.' : describeHttp(err));
        },
      });
  }

  protected signOut(): void {
    this.session.set(null);
    this.answer.set(null);
    this.meta.set([]);
    sessionStorage.removeItem(STORAGE_KEY);
  }

  protected send(): void {
    const current = this.session();
    const text = this.prompt().trim();
    if (!current || this.busy() || !text || !this.model()) {
      return;
    }
    this.busy.set(true);
    this.answer.set(null);
    this.meta.set([]);
    this.askError.set(null);
    this.wallMs.set(null);
    this.mockNote.set(null);
    const started = performance.now();

    this.http
      .post<ChatBody>(
        `${API_BASE}/v1/chat/completions`,
        { model: this.model(), messages: [{ role: 'user', content: text }] },
        { observe: 'response', headers: { Authorization: `Bearer ${current.token}` } },
      )
      .subscribe({
        next: (response: HttpResponse<ChatBody>) => {
          const body = response.body ?? {};
          this.wallMs.set(Math.round(performance.now() - started));
          this.answer.set(body.choices?.[0]?.message?.content ?? '(empty answer)');
          const provider = response.headers.get('x-prism-provider') ?? '';
          const fromCache = (response.headers.get('x-prism-cache') ?? '') === 'hit';
          // alpha and beta are the mock providers. A cache hit does not record
          // the original provider, so fall back to the alias that was sent.
          if (/^(alpha|beta)\//.test(provider)) {
            this.mockNote.set(MOCK_NOTE);
          } else if (fromCache && this.isMockAlias(this.model())) {
            this.mockNote.set(MOCK_NOTE_CACHED);
          } else {
            this.mockNote.set(null);
          }
          this.meta.set([
            { label: 'provider', value: provider || '—' },
            { label: 'cache', value: response.headers.get('x-prism-cache') ?? '—' },
            { label: 'fallback', value: response.headers.get('x-prism-fallback') ?? '—' },
            { label: 'cost', value: response.headers.get('x-prism-cost-usd') ?? '—' },
            {
              label: 'tokens',
              value: String(
                (body.usage?.prompt_tokens ?? 0) + (body.usage?.completion_tokens ?? 0),
              ),
            },
            { label: 'wall', value: `${this.wallMs()} ms` },
          ]);
          this.busy.set(false);
        },
        error: (err: HttpErrorResponse) => {
          this.busy.set(false);
          this.wallMs.set(Math.round(performance.now() - started));
          if (err.status === 401) {
            this.signOut();
            this.authError.set('Your session expired. Sign in again.');
            return;
          }
          this.askError.set(describeHttp(err));
        },
      });
  }
}

function describeHttp(err: HttpErrorResponse): string {
  const body = err.error as ChatBody | string | null;
  if (body && typeof body === 'object' && body.error?.message) {
    return `${err.status} ${body.error.message}`;
  }
  if (err.status === 0) {
    return 'Cannot reach the gateway. Is it running?';
  }
  return `The gateway returned HTTP ${err.status}.`;
}

function restore(): Session | null {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY);
    if (!raw) {
      return null;
    }
    const parsed = JSON.parse(raw) as Session;
    if (!parsed.token || new Date(parsed.expires_at).getTime() <= Date.now()) {
      sessionStorage.removeItem(STORAGE_KEY);
      return null;
    }
    return parsed;
  } catch {
    return null;
  }
}
