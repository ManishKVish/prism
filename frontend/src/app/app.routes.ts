import { Routes } from '@angular/router';
import { adminGuard, signedInGuard } from './auth/auth.guard';
import { Dashboard } from './dashboard/dashboard';
import { Login } from './login/login';
import { NoAccess } from './no-access/no-access';

export const routes: Routes = [
  { path: 'login', component: Login },
  { path: 'dashboard', component: Dashboard, canActivate: [adminGuard] },
  { path: 'no-access', component: NoAccess, canActivate: [signedInGuard] },
  { path: '', pathMatch: 'full', redirectTo: 'dashboard' },
  { path: '**', redirectTo: 'dashboard' },
];
