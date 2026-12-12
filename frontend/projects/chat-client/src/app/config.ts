/**
 * Addresses for the chat client. The values come from public/config.js at
 * runtime, so a deployed build can point at another host without a rebuild.
 * The fallbacks are the local dev servers.
 */
const runtime = (globalThis as {
  __PRISM__?: { apiBase?: string; consoleUrl?: string };
}).__PRISM__;

/** Gateway base for the data plane. */
export const API_BASE = runtime?.apiBase ?? 'http://127.0.0.1:8090';

/** The ops console, linked for admin users. It has its own sign-in. */
export const CONSOLE_URL = runtime?.consoleUrl ?? 'http://127.0.0.1:4300';
