import { Component, inject } from '@angular/core';
import { Router } from '@angular/router';
import { AuthService } from '../auth/auth.service';

const CHAT_CLIENT_URL = 'http://127.0.0.1:4400';

@Component({
  selector: 'app-no-access',
  template: `
    <div class="wrap">
      <section class="card">
        <h1>No dashboard access</h1>
        <p class="muted">
          You are signed in as <strong>{{ user()?.display_name }}</strong> with the role
          <span class="chip">{{ user()?.role }}</span>. The ops dashboard is admin-only.
        </p>
        <p class="muted">
          Use the chat client to send prompts. Your virtual key stays on the gateway, so
          nothing secret is in the browser.
        </p>
        <a class="button" [href]="chatUrl" target="_blank" rel="noopener">Open chat client ↗</a>
        <button type="button" (click)="logout()">Sign out</button>
      </section>
    </div>
  `,
  styles: [
    `:host { display: block; }`,
    `.wrap { display: flex; justify-content: center; padding: 64px 20px; }`,
    `.card {
      display: flex; flex-direction: column; gap: 14px; max-width: 460px; padding: 24px;
      border: 1px solid var(--line); border-radius: 12px; background: var(--surface);
    }`,
    `h1 { margin: 0; font-size: 20px; }`,
    `p { margin: 0; }`,
    `.chip {
      padding: 0 6px; border: 1px solid var(--line); border-radius: 999px;
      font-size: 11px; color: var(--muted);
    }`,
    `.button {
      align-self: flex-start; padding: 7px 14px; border: 1px solid #2b3a4a; border-radius: 8px;
      background: #17222e; color: var(--text); font-size: 13px; text-decoration: none;
    }`,
  ],
})
export class NoAccess {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  protected readonly user = this.auth.user;
  protected readonly chatUrl = CHAT_CLIENT_URL;

  protected logout(): void {
    this.auth.logout();
    this.router.navigateByUrl('/login');
  }
}
