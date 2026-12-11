import { HttpClient, HttpErrorResponse, HttpResponse } from '@angular/common/http';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { API_BASE } from './config';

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

@Component({
  selector: 'app-root',
  imports: [FormsModule],
  templateUrl: './app.html',
  styleUrl: './app.css',
})
export class App {
  private readonly http = inject(HttpClient);

  protected readonly baseUrl = API_BASE;
  protected readonly session = signal<Session | null>(restore());
  protected readonly models = computed(() => this.session()?.user.models ?? []);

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
          this.meta.set([
            { label: 'provider', value: response.headers.get('x-prism-provider') ?? '—' },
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
