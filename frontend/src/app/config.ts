/**
 * Gateway address for the console. The value comes from public/config.js at
 * runtime, so a deployed build can point at another host without a rebuild.
 * The fallback is the local dev gateway.
 */
const runtime = (globalThis as { __PRISM__?: { apiBase?: string; chatUrl?: string } }).__PRISM__;

export const API_BASE = runtime?.apiBase ?? 'http://localhost:8090';

/** The chat client, offered to a signed-in USER who cannot open the dashboard. */
export const CHAT_URL = runtime?.chatUrl ?? 'http://127.0.0.1:4400';
