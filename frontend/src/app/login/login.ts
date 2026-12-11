import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { AuthService } from '../auth/auth.service';

@Component({
  selector: 'app-login',
  imports: [FormsModule],
  templateUrl: './login.html',
  styleUrl: './login.css',
})
export class Login {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  protected username = '';
  protected password = '';
  protected readonly pending = signal(false);
  protected readonly error = signal<string | null>(null);

  protected submit(): void {
    if (this.pending() || !this.username.trim() || !this.password) {
      return;
    }
    this.pending.set(true);
    this.error.set(null);
    this.auth.login(this.username.trim(), this.password).subscribe({
      next: (session) => {
        this.pending.set(false);
        this.password = '';
        this.router.navigateByUrl(session.user.role === 'ADMIN' ? '/dashboard' : '/no-access');
      },
      error: (err: HttpErrorResponse) => {
        this.pending.set(false);
        this.error.set(describe(err));
      },
    });
  }
}

function describe(err: HttpErrorResponse): string {
  if (err.status === 401) {
    return 'Wrong username or password.';
  }
  if (err.status === 0) {
    return 'Cannot reach the gateway. Is it running?';
  }
  return `Sign-in failed with HTTP ${err.status}.`;
}
