/*
 * Runtime settings for the ops console. This file is copied into the build as
 * is, so you can change it after a build without rebuilding.
 *
 * Local dev (ng serve): the gateway is on 8090, the chat client on 4400.
 * Deployed container: deploy/web-entrypoint.sh rewrites this file from the
 * API_BASE and CONSOLE_URL values in deploy/.env.
 */
window.__PRISM__ = {
  apiBase: 'http://127.0.0.1:8090',
  chatUrl: 'http://127.0.0.1:4400',
};
