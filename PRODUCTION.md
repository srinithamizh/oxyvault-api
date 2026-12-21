# OxyVault production security

Use the API Docker image with its default `prod` profile. For a standalone JAR set
`SPRING_PROFILES_ACTIVE=prod`. The default local profile reads `.env` and accepts
HTTP for development. Keep that profile off public networks.

## Browser authentication

Deploy the UI and API together on the same HTTPS site. Follow the
[session migration and verification guide](SESSION_SECURITY.md) before rollout.
Preserve Cookie, Set-Cookie, Origin and the X-OxyVault headers at the proxy.
Redact credentials in logs and tracing.

## Secrets and database

Mount these two files read-only from the deployment platform's secret manager, or
inject environment variables with the same names through its secret bindings.

| Secret file | Content |
| --- | --- |
| `/run/secrets/JWT_SECRET_KEY` | Generate at least 32 random bytes with a secure generator and store the Base64 text without a trailing newline. Share the same value across API replicas. |
| `/run/secrets/POSTGRES_PASSWORD` | Password for the application's PostgreSQL role |

The signing key uses its literal text as key material. Keep existing key text
unchanged when moving it into the secret store. For rotation, update the secret
and restart all replicas together. Changing the key invalidates existing tokens.
Coordinate database password rotation with the database provider and restart the
API connection pools. Never put either value into the UI or an image build argument.

Set `POSTGRES_HOST`, `POSTGRES_PORT` (default 5432), `POSTGRES_DB` and
`POSTGRES_USER`. Use a private, session-capable PostgreSQL endpoint that supports
LISTEN/NOTIFY. Allow inbound connections only from the API network. The production
JDBC URL verifies both the server certificate and hostname using the JVM trust store.
Install the database CA in that trust store if necessary. Avoid overriding
`SPRING_DATASOURCE_URL` as it replaces those TLS settings.

The local Compose service publishes only 127.0.0.1:5432. It is for development.
Changing a hosted database's firewall is separate from updating Compose.

## HTTPS and WebSockets

Set `CORS_ALLOWED_ORIGINS` to the exact HTTPS UI origins, comma separated, with
no paths or trailing slashes. Configure one of these TLS options.

- **Direct TLS** — set `SERVER_SSL_ENABLED=true`, `SERVER_SSL_CERTIFICATE=file:/run/tls/fullchain.pem`
  and `SERVER_SSL_CERTIFICATE_PRIVATE_KEY=file:/run/tls/privkey.pem`. Mount the certificate
  and private key read-only. Leave forwarding disabled.
- **TLS at a reverse proxy** — set `SERVER_FORWARD_HEADERS_STRATEGY=native` and
  `TRUSTED_PROXY_CIDRS` to the exact addresses or narrow CIDRs of your proxy.
  Restrict API ingress to that proxy. Strip and overwrite client-provided
  forwarding headers, including X-Forwarded-Proto and X-Forwarded-For.
  Route `/changes/ws` with WebSocket upgrade support and an idle timeout above
  40 seconds. Confirm the proxy reports the original HTTPS scheme for WSS.

Use HTTPS for health probes. Plaintext requests to the production API receive
403, including WebSocket handshakes. Serve the UI over HTTPS and enable the
hosting platform's HTTP-to-HTTPS redirect. Build with
`VITE_API_BASE_URL=https://api.example.com` using the real API address.
The build derives the WSS origin from this value. Vercel uses `vercel.json`;
Netlify and Cloudflare Pages use `public/_headers`. For other servers copy
those response headers into the hosting configuration.

## Capacity defaults

Each instance counts admitted requests per endpoint and client IP over the preceding 60 seconds.
Both successful and failed requests count. Rejected requests do not extend the wait.
Responses over the limit return 429 and a Retry-After header in seconds.

| Spring property | Default |
| --- | ---: |
| `security.limits.login` | 10 |
| `security.limits.register` | 5 |
| `security.limits.availability` | 60 |
| `security.limits.handshakes` | 30 |
| `security.sockets.per-user` | 8 |
| `security.sockets.per-ip` | 40 |
| `security.sockets.total` | 1000 |

The connection cap includes unauthenticated sockets in the IP and total counts.
Browser clients authenticate with the session cookie during the upgrade.
Only legacy clients without an Origin or cookie have five seconds to submit their JWT. The API checks the deadline on
receipt and sweeps idle connections once a second. The only accepted client
message is a single text authentication frame of up to 4,096 bytes. The server
sends a heartbeat every 15 seconds and limits Tomcat blocking writes to five
seconds. A failed send releases the subscription and its connection slot.

| Close code | Reason |
| --- | --- |
| 4401 | Missing, invalid, expired or revoked credentials |
| 4429 | Connection limit reached |
| 1003 | Binary message |
| 1008 | Additional message after authentication |
| 1009 | Oversized message |

Apply aggregate limits at the gateway for multiple replicas. Restarting an
instance clears its in-memory counters.

## Deployment checks

1. Check HTTPS `/health` returns 200 with HSTS, CSP, and nosniff headers.
2. Confirm the UI response includes frame-ancestors and the built HTML allows
   the correct HTTPS and WSS endpoints.
3. Sign in with a test account on two devices. Verify a 101 upgrade, data refresh
   after a saved change, and socket closure on logout.
4. Confirm that only the API network can reach the production database and that
   the proxy passes the correct client IP to the API.

## UI policy and private data

The UI production build verifies the emitted index.html, the static host
_headers file and vercel.json. The HTML policy restricts connections to the UI,
the configured HTTPS API origin and its WSS counterpart. The hosting response
header supplies frame-ancestors and enforces resource restrictions. Configure
equivalent headers on other hosting platforms. Keep the policy meta tag before
scripts, styles and links. Vite development mode needs hot reload and does not
represent production enforcement.

From the UI repository, check the actual HTTPS response after deployment.
Replace both example addresses with the deployed UI and API URLs. Use the final
URL without redirects. Repeat for a direct dashboard navigation.

```sh
npm run verify:csp -- https://app.example.com/ https://api.example.com
npm run verify:csp -- https://app.example.com/dashboard https://api.example.com
```

The check compares both policies with the expected directives. Update the
verifier when intentionally changing resource origins or HTML formatting.

React Query holds financial records in memory while views use them. Inactive
queries and unused settled mutations are scheduled for collection immediately.
The public username check retains its result for 30 seconds. Session changes
remove all queries except the current profile, which is replaced synchronously,
and clear the mutation cache. Login and registration bypass the mutation cache.
This reduces retention. It cannot erase copies held by mounted views, guarantee
memory zeroing, or undo a write already processed by the server.
