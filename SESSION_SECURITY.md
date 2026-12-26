# Browser session security

## What changed

The API still signs and validates JWTs. The browser now manages the credential as an HttpOnly session cookie. The UI can use the session without receiving the JWT in JSON, building an Authorization header or sending a WebSocket authentication message. The session marker in memory holds only the account ID. Each login creates a new marker so delayed failures from an older session cannot sign out a later one.

| Setting | Production behavior |
| --- | --- |
| Name | `__Host-oxyvault` |
| Scope | API host only, no Domain attribute, Path=/ |
| HttpOnly | Page scripts cannot read the cookie via document.cookie |
| Secure | The browser sends the cookie over HTTPS and WSS |
| SameSite=Strict (default) | The browser withholds the cookie on cross-site requests |
| Lifetime | Session cookie with no persistent expiry. The server enforces JWT_EXPIRATION in milliseconds, default 3600000 (one hour) |

Closing a tab does not sign out. Browsers may restore session cookies after restart. Expired credentials cannot authorize requests even if the cookie remains. There is no automatic refresh or extension of the JWT lifetime.

## Request lifecycle

1. The UI removes the legacy `oxyvault-access-token` entry from sessionStorage when the session module loads. It never reads that value. Each existing tab needs to load the new code.
2. The UI posts JSON credentials to `/auth/login` with credentialed fetch and the header `X-OxyVault-Client: web`. The API authenticates the account, records the login and replies HTTP 200 with Set-Cookie and an empty body. Login ignores any stale cookie for authentication.
3. After login and on startup the UI calls `GET /profile` with credentials. A valid profile establishes the current user. A 401 on a fresh visit leaves the visitor signed out. Registration and username checks omit credentials.
4. JwtAuthenticationFilter checks the signature, expiry, account and token version. The UI sends the current account ID as `X-OxyVault-User` after the profile loads. This optional assertion never grants access. A mismatch returns 401 so a stale tab cannot write to an account selected in another tab. Cookies are shared across tabs for the same host. Use separate browser profiles for concurrent accounts.
5. The browser sends the cookie during the upgrade to `/changes/ws`. AccountWebSocketConfig validates the exact Origin and authenticated principal. AccountSocket uses the verified expiry and applies the connection limits. The server sends revisions and heartbeats. Existing long polling at `/changes` uses credentialed fetch if the upgrade fails.
6. A protected request returning 401 or a socket closing with 4401 clears the active UI session and protected query data. Successful `POST /auth/logout` increments the account token version, revoking sessions on **all devices**, and expires the current cookie with Max-Age=0. A failed network request leaves the UI available for retry. A 401 indicates the current session can no longer authorize the request.

## CSRF and script security

Login and cookie-bearing writes require the custom client header. Ordinary HTML forms cannot set it. Cross-origin scripts must pass the browser's CORS preflight. Spring permits credentialed calls from configured origins only. The header is a fixed value, so the origin allowlist is essential. Keep GET and HEAD free of user-requested mutations. WebSocket origin validation is separate from CORS.

HttpOnly reduces credential theft through injected scripts. A script running in the trusted UI can still make requests and read returned data. Maintain CSP, output encoding and dependency updates. Never log Cookie, Set-Cookie, Authorization or passwords. See [OWASP session management](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html), [OWASP CSRF defenses](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html) and [MDN Set-Cookie](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie).

## Rollout

- Deploy both applications together. Older clients expecting a JSON token must migrate to a cookie jar and send the client header on login and writes. Existing bearer credentials remain accepted without a session cookie until expiry or revocation. Only clients without Origin and cookies may authenticate in the first WebSocket frame. Rotate the signing key on every replica together if immediate invalidation of all previously issued JWTs is required.
- Example production settings are `VITE_API_BASE_URL=https://api.example.com`, `CORS_ALLOWED_ORIGINS=https://app.example.com` and `SPRING_PROFILES_ACTIVE=prod`. Use exact trusted UI origins separated by commas. Unrelated sites cannot share this Strict cookie. Use a same-site API hostname or a reverse proxy. Only trusted services should share the API host because cookies are shared across ports.
- Enable WSS upgrades, forward Origin and cookies, allow both X-OxyVault headers and disable caching of authenticated responses at the proxy. Keep the API's production TLS requirements in [PRODUCTION.md](PRODUCTION.md).
- Local HTTP uses `oxyvault-session` without Secure. Use localhost for both services or the same LAN IP for both. Vite development aligns localhost and 192.168.x.x hosts when using HTTP. Add each UI origin including its port to the API allowlist. Use synthetic data on trusted local networks only.

### Cross-site hosting

For a Vercel UI calling a Cloud Run URL on a different site, set
`SESSION_COOKIE_CROSS_SITE=true` in the API production environment and set
`CORS_ALLOWED_ORIGINS` to the exact trusted HTTPS UI origin without a trailing
slash. Login and logout then use `SameSite=None; Secure; HttpOnly; Partitioned`.
Keep credentialed fetch and the custom client header enabled. Sign in again
after changing modes. Browsers that block this storage may still require a
same-site API hostname. In that setup remove the flag to restore Strict cookies.

## Verification

1. Open a fresh browser profile. Sign in and check that the login response body is empty. Inspect cookie flags in browser storage without copying the value. Verify the old key is absent from sessionStorage and the cookie name is absent from document.cookie.
2. Reload the dashboard. Check that /profile succeeds without a bearer header. Confirm the WebSocket receives a revision without an outgoing credential frame. Open a second device with the same account and save a change to verify live updates through the deployed proxy.
3. Log out. Confirm cookie deletion, socket closure and a 401 on a new /profile request. Confirm another signed-in device loses access. The API integration tests also exercise missing client headers, foreign origins, mismatched account IDs and replay after logout.
