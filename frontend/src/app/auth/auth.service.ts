import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Observable, tap } from 'rxjs';
import { API_BASE } from '../config';

export interface AuthUser {
  username: string;
  display_name: string;
  role: 'ADMIN' | 'USER';
  virtual_key: string | null;
  models: string[];
}

export interface LoginResponse {
  token: string;
  token_type: string;
  expires_in: number;
  expires_at: string;
  user: AuthUser;
}

const STORAGE_KEY = 'prism.session';

/** Holds the signed-in user and the JWT. The browser sends the token, never a key. */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly state = signal<LoginResponse | null>(restore());

  readonly user = computed(() => this.state()?.user ?? null);
  readonly isAdmin = computed(() => this.user()?.role === 'ADMIN');

  login(username: string, password: string): Observable<LoginResponse> {
    return this.http
      .post<LoginResponse>(`${API_BASE}/auth/login`, { username, password })
      .pipe(
        tap((session) => {
          this.state.set(session);
          localStorage.setItem(STORAGE_KEY, JSON.stringify(session));
        }),
      );
  }

  logout(): void {
    this.state.set(null);
    localStorage.removeItem(STORAGE_KEY);
  }

  /** Returns the token, or null when there is none or it has expired. */
  token(): string | null {
    const session = this.state();
    if (!session) {
      return null;
    }
    if (new Date(session.expires_at).getTime() <= Date.now()) {
      this.logout();
      return null;
    }
    return session.token;
  }
}

function restore(): LoginResponse | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) {
      return null;
    }
    const parsed = JSON.parse(raw) as LoginResponse;
    if (!parsed.token || new Date(parsed.expires_at).getTime() <= Date.now()) {
      localStorage.removeItem(STORAGE_KEY);
      return null;
    }
    return parsed;
  } catch {
    return null;
  }
}
