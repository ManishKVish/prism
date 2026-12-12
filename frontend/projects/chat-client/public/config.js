/*
 * Runtime settings for the chat client. This file is copied into the build as
 * is, so you can change it after a build without rebuilding.
 *
 * Local dev (ng serve): the gateway is on port 8090, the console on 4300.
 * Deployed container: deploy/web-entrypoint.sh rewrites this file from the
 * API_BASE and CONSOLE_URL values in deploy/.env.
 */
window.__PRISM__ = {
  apiBase: 'http://127.0.0.1:8090',
  consoleUrl: 'http://127.0.0.1:4300',
};
