/**
 * Automated frontend auth smoke test (Playwright, no backend required).
 *
 * Runs against a built Next.js server (CI job `frontend-e2e`) and mocks the
 * network per scenario:
 *   1. OIDC disabled  -> local email/password form shown, no Keycloak button
 *   2. OIDC enabled   -> PKCE S256 redirect: challenge = SHA256(verifier),
 *                        state stored, redirect_uri = /auth/callback
 *   3. callback       -> exchanges the code, adopts token + id_token, clears
 *                        PKCE state, lands on /dashboard
 *   4. bad state      -> tampered callback state is refused, no token stored
 *
 * Run:  E2E_BASE_URL=http://localhost:3000 node e2e/auth_smoke.js
 */
const { chromium } = require('playwright');
const crypto = require('crypto');

const BASE = process.env.E2E_BASE_URL || 'http://localhost:3000';
const results = [];

function check(name, condition) {
  results.push([Boolean(condition), name]);
  console.log(`${condition ? 'OK  ' : 'FAIL'} ${name}`);
}

function json(body, status = 200) {
  return { status, contentType: 'application/json', body: JSON.stringify(body) };
}

(async () => {
  const browser = await chromium.launch();
  const context = await browser.newContext();
  // Capture the PKCE values written to localhost:3000's sessionStorage just
  // before the browser leaves that origin for Keycloak: sessionStorage is
  // per-origin, so the stubbed Keycloak page (localhost:8081) cannot read it.
  const pkceCapture = {};
  await context.exposeFunction('__capturePkce', (key, value) => { pkceCapture[key] = value; });
  await context.addInitScript(() => {
    const original = Storage.prototype.setItem;
    Storage.prototype.setItem = function (key, value) {
      if (this === window.sessionStorage && (key === 'oidc_verifier' || key === 'oidc_state')) {
        window.__capturePkce(key, String(value));
      }
      return original.apply(this, arguments);
    };
  });
  const page = await context.newPage();
  const pageErrors = [];
  page.on('pageerror', (e) => pageErrors.push(String(e).slice(0, 200)));

  // ---- 1. OIDC disabled: local login form ----
  await page.route('**/api/v1/auth/oidc-config', (route) => route.fulfill(json({ enabled: false })));
  await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded' });
  await page.evaluate(() => { localStorage.clear(); sessionStorage.clear(); });
  await page.reload({ waitUntil: 'domcontentloaded' });
  await page.waitForSelector('#login-email', { timeout: 30000 });
  check('OIDC disabled: local email/password form visible', await page.locator('#login-password').isVisible());
  check('OIDC disabled: no Keycloak button', (await page.locator('button:has-text("Sign in with Keycloak")').count()) === 0);

  // ---- 2. OIDC enabled: PKCE redirect ----
  await page.unroute('**/api/v1/auth/oidc-config');
  await page.route('**/api/v1/auth/oidc-config', (route) => route.fulfill(json({
    enabled: true,
    issuer: 'http://localhost:8081/realms/swiftdeliver',
    clientId: 'swiftdeliver-frontend',
  })));
  await page.route('http://localhost:8081/**', (route) => route.fulfill({
    status: 200,
    contentType: 'text/html',
    body: '<html><body><div id="kc-stub">Keycloak authorization stub</div></body></html>',
  }));
  await page.reload({ waitUntil: 'domcontentloaded' });
  await page.waitForSelector('button:has-text("Sign in with Keycloak")', { timeout: 30000 });
  check('OIDC enabled: local form replaced by Keycloak button', (await page.locator('#login-email').count()) === 0);
  await page.click('button:has-text("Sign in with Keycloak")');
  await page.waitForURL(/http:\/\/localhost:8081\/realms\/swiftdeliver\/protocol\/openid-connect\/auth/, { timeout: 30000 });
  const authUrl = new URL(page.url());
  check('PKCE: response_type=code', authUrl.searchParams.get('response_type') === 'code');
  check('PKCE: code_challenge_method=S256',
    authUrl.searchParams.get('code_challenge_method') === 'S256' && (authUrl.searchParams.get('code_challenge') || '').length > 20);
  check('PKCE: redirect_uri ends with /auth/callback', (authUrl.searchParams.get('redirect_uri') || '').endsWith('/auth/callback'));
  const stored = { verifier: pkceCapture.oidc_verifier, state: pkceCapture.oidc_state };
  const expectedChallenge = crypto.createHash('sha256').update(stored.verifier || '').digest('base64url');
  check('PKCE: challenge equals S256(verifier)', expectedChallenge === authUrl.searchParams.get('code_challenge'));
  check('PKCE: state kept in sessionStorage', stored.state === authUrl.searchParams.get('state'));
  check('PKCE: Keycloak authorization page reached', (await page.content()).includes('kc-stub'));

  // ---- 3. callback exchange + /dashboard ----
  await page.unroute('http://localhost:8081/**');
  await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded' });
  await page.evaluate(() => {
    localStorage.clear();
    sessionStorage.clear();
    sessionStorage.setItem('oidc_state', 'state-ok');
    sessionStorage.setItem('oidc_verifier', 'v'.repeat(64));
    sessionStorage.setItem('oidc_issuer', 'http://localhost:8081/realms/swiftdeliver');
    sessionStorage.setItem('oidc_client_id', 'swiftdeliver-frontend');
    sessionStorage.setItem('oidc_redirect_uri', `${window.location.origin}/auth/callback`);
  });
  await page.route('http://localhost:8081/realms/swiftdeliver/protocol/openid-connect/token', (route) => route.fulfill(json({
    access_token: 'header.payload.sig',
    id_token: 'id.header.sig',
    token_type: 'Bearer',
  })));
  // Catch-all dashboard data first, then the specific /users/me route (last
  // registered wins in Playwright's route resolution order).
  await page.route('**/api/v1/**', (route) => route.fulfill(json([])));
  await page.route('**/api/v1/users/me', (route) => route.fulfill(json({
    email: 'admin@swift.com', role: 'ADMIN', firstName: 'Amina',
  })));
  await page.goto(`${BASE}/auth/callback?code=code-123&state=state-ok`, { waitUntil: 'domcontentloaded' });
  await page.waitForURL(/\/dashboard/, { timeout: 30000 });
  const after = await page.evaluate(() => ({
    token: localStorage.getItem('token'),
    idToken: localStorage.getItem('oidc_id_token'),
    verifier: sessionStorage.getItem('oidc_verifier'),
  }));
  check('Callback: exchanged code and stored access token', after.token === 'header.payload.sig');
  check('Callback: stored id_token for RP-initiated logout', after.idToken === 'id.header.sig');
  check('Callback: PKCE session state cleared', after.verifier === null);

  // ---- 4. tampered state refused ----
  await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded' });
  await page.evaluate(() => {
    localStorage.clear();
    sessionStorage.clear();
    sessionStorage.setItem('oidc_state', 'expected-state');
    sessionStorage.setItem('oidc_verifier', 'v'.repeat(64));
    sessionStorage.setItem('oidc_issuer', 'http://localhost:8081/realms/swiftdeliver');
    sessionStorage.setItem('oidc_client_id', 'swiftdeliver-frontend');
    sessionStorage.setItem('oidc_redirect_uri', `${window.location.origin}/auth/callback`);
  });
  await page.goto(`${BASE}/auth/callback?code=code-123&state=tampered`, { waitUntil: 'domcontentloaded' });
  const errorAlert = page.locator('[role="alert"]', { hasText: 'Invalid or expired sign-in response' }).first();
  await errorAlert.waitFor({ state: 'visible', timeout: 30000 });
  const errorText = await errorAlert.innerText();
  check('Callback: tampered state refused', errorText.includes('Invalid or expired sign-in response'));
  check('Callback: no token stored after state mismatch', (await page.evaluate(() => localStorage.getItem('token'))) === null);

  check('No uncaught page errors', pageErrors.length === 0);
  await browser.close();

  const failed = results.filter(([ok]) => !ok);
  console.log(`\n${results.length - failed.length}/${results.length} checks passed`);
  process.exit(failed.length ? 1 : 0);
})().catch((e) => {
  console.error('E2E ERROR:', e);
  process.exit(1);
});
