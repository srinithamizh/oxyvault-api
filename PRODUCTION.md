# OxyVault production security

Use the API Docker image with its default `prod` profile. For a standalone JAR set
`SPRING_PROFILES_ACTIVE=prod`. The default local profile reads `.env` and accepts
HTTP for development. Keep that profile off public networks.

## Browser authentication

Prefer the same HTTPS site for the UI and API. For separate Vercel and Cloud
Run sites, see [cross-site hosting](SESSION_SECURITY.md#cross-site-hosting). Follow the
[session migration and verification guide](SESSION_SECURITY.md) before rollout.
Preserve Cookie, Set-Cookie, Origin and the X-OxyVault headers at the proxy.
Redact credentials in logs and tracing.

## Secrets and database

Mount these files read-only from the deployment platform's secret manager, or
inject environment variables with the same names through its secret bindings.

| Secret file | Content |
| --- | --- |
| `/run/secrets/JWT_SECRET_KEY` | Generate at least 32 random bytes with a secure generator and store the Base64 text without a trailing newline. Share the same value across API replicas. |
| `/run/secrets/POSTGRES_PASSWORD` | Password for the application's PostgreSQL role |
| `/run/secrets/DATA_ENCRYPTION_KEY` | For the current field encryption format only. Base64 encoding of exactly 32 random bytes, separate from the JWT key. Generate once per database with `openssl rand -base64 32`. |

The signing key uses its literal text as key material. Keep existing key text
unchanged when moving it into the secret store. For rotation, update the secret
and restart all replicas together. Changing the key invalidates existing tokens.
Coordinate database password rotation with the database provider and restart the
API connection pools. Keep all secrets out of the UI and image build arguments.

Set `POSTGRES_HOST`, `POSTGRES_PORT` (default 5432), `POSTGRES_DB` and
`POSTGRES_USER`. Use a private, session-capable PostgreSQL endpoint that supports
LISTEN/NOTIFY. For a Neon pooled host, the API removes the endpoint's
`-pooler` suffix for the dedicated notification listener only. Allow outbound
access to the matching direct endpoint and budget one direct connection per
API instance. Normal database queries continue using the configured host.
Allow inbound connections only from the API network. The production
JDBC URL verifies both the server certificate and hostname using the JVM trust store.
Install the database CA in that trust store if necessary. Avoid overriding
`SPRING_DATASOURCE_URL` as it replaces those TLS settings.

The local Compose service publishes only 127.0.0.1:5432. It is for development.
Changing a hosted database's firewall is separate from updating Compose.

## Neon Free and idle sessions

Keep Cloud Run minimum instances at zero and avoid periodic database probes.
The production pool allows zero idle connections and retires unused ones after
roughly a minute. The dedicated listener runs only while a socket or long
poll is subscribed. Deploy the UI too so background tabs release subscriptions.

The posting worker checks every 15 seconds while subscribed or once after
authenticated traffic. Due transactions wait during inactivity. Cloud Run may
also suspend CPU between requests. A returning live session triggers catch-up
in batches of up to 100 per tick. Do not rely on exact posting times.

Monitor compute, storage and egress in Neon. Check that compute suspends after
all clients disconnect and the provider idle period elapses. Other database
clients, cold starts and sustained usage can still consume the free allowance.

## Selective database encryption

Before deployment, check the target database metadata and restore a backup
to an isolated database for rehearsal. Set the same random 20–128 character
alphanumeric `AUTH_SECURITY_CODE` in the UI build and the API runtime.
Anyone with this shared code and an account email can reset that password,
including administrator passwords. Redact the `X-OxyVault-Code` request header.

### Existing versioned vaults

If the database contains `vault_keys` and `users.email_index`, set
`VAULT_COMPATIBILITY=true` and provide the original `VAULT_ACTIVE`,
`VAULT_KEYS` and `VAULT_LOOKUP` secrets (Spring properties `vault.active`,
`vault.keys` and `vault.lookup`). Preserve all key versions. Leave
`DATA_ENCRYPTION_MIGRATE` unset. The API checks stored key proofs and validates
the schema without rewriting encrypted data. It preserves encryption of account,
loan and schedule names, transfer labels and loan payment account names.

Check for pending application migrations before startup. For the December
schema missing imported investment amounts, apply
[existing investments](db/migrations/20261231_existing_investments.sql) and
[imported installments](db/migrations/20270101_imported_installments.sql)
in order in one transaction. Verify email lookup, sign-in and financial views
on the rehearsal copy. Stop old writers before switching. Keep the original
database and keys together for rollback. Skip the plaintext rollout below.

### Current field encryption format

A database with `field_encryption` and `users.email_lookup` requires its existing
`DATA_ENCRYPTION_KEY`. Leave `VAULT_COMPATIBILITY` disabled and skip the first
rollout. If metadata is mixed or missing on encrypted data, stop and restore it.

For a new database, use a separate `DATA_ENCRYPTION_KEY` in the local
ignored `.env`. For Cloud Run, bind a pinned Secret Manager version to that
environment variable on every replica. Back up the key separately from the
database. Losing it makes encrypted records unreadable. Changing the secret
alone will prevent startup. Key rotation requires a separate data migration.

The API uses AES-256-GCM for user first and last names, email, source last
four digits, source and loan providers, transaction descriptions and notes,
favorite descriptions and audit details. Email uniqueness and login use a
keyed HMAC lookup. Passwords remain hashed. Usernames, amounts, dates, IDs,
account and loan labels, plan titles and categories remain readable in SQL.
Keep private information out of those labels. Existing backups may contain
plaintext and must remain protected.

### First rollout

1. A new empty database needs only the key. For an existing database, rehearse
   on an isolated PostgreSQL restore first. Use the current application schema.
   Check migration duration, available space and startup time limits. The
   migration rewrites affected tables in one transaction and requires ALTER,
   CREATE, SELECT and UPDATE privileges. Large databases may need an extended
   maintenance window.
2. Block traffic, stop all older writers including scheduled jobs, and take a
   restorable backup. Avoid traffic splitting with old Cloud Run revisions.
3. Start one instance with the new key and `DATA_ENCRYPTION_MIGRATE=true`.
   Before Hibernate starts, the API widens columns, encrypts legacy values,
   builds the unique email lookup and records a key check in `field_encryption`.
   PostgreSQL rolls back the migration if any step fails. A subsequent startup
   verifies the key and skips the completed migration.
4. Remove `DATA_ENCRYPTION_MIGRATE`, keep the same key and restart. Verify
   email login, profiles, transaction notes and account details before reopening
   traffic. Preserve the metadata table with all backups. To roll back to the
   old application before reopening traffic, restore the pre-migration backup.
   Never run the old version against migrated data.

## HTTPS and WebSockets

Set `CORS_ALLOWED_ORIGINS` to the exact HTTPS UI origins, comma separated, with
no paths or trailing slashes. Configure one of these TLS options.

- **Google Cloud Run** — use `SPRING_PROFILES_ACTIVE=prod,cloudrun` with
  `SERVER_FORWARD_HEADERS_STRATEGY=none`. Cloud Run supplies `K_SERVICE` and
  terminates TLS. Tomcat treats every connection to the container as HTTPS
  on port 443. Use this only with the HTTPS service URL or an external
  load balancer that enforces HTTPS. Keep the container listener HTTP.
  Verify `curl -i https://YOUR-SERVICE.run.app/health` returns 200 and
  a Strict-Transport-Security header. IP limits use the direct peer address,
  so users behind the same proxy may share a quota.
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

React Query keeps selected inactive financial views in memory for up to two
minutes. Sources, payment methods and categories become stale after 30 seconds
and refresh when re-enabled. Unused settled mutations are collected immediately.
The public username check retains its result for 30 seconds. Session changes
remove all queries except the current profile, which is replaced synchronously,
and clear the mutation cache. Login and registration bypass the mutation cache.
This reduces retention. It cannot erase copies held by mounted views, guarantee
memory zeroing, or undo a write already processed by the server.

## Cross-device verification

Sign in to the same account on two devices. Leave Settings open on one and
edit a category, payment method or source on the other. The first device should
receive a revision on `/changes/ws` or the `/changes?since=...` fallback and
refresh the affected view. Repeat with the first tab in the background. On
return, a connected tab checks `/changes` without a cursor for the latest
revision. A visible tab also checks every 30 seconds if the socket has been
quiet for at least 30 seconds. This is shared across all pages. Unchanged
revisions do not trigger data refreshes. Keep these endpoints out of proxy
caches. Each active API instance
also checks subscribed accounts in a batch every ten seconds to recover missed
PostgreSQL notifications.

## Income and expense imports

Apply [the import receipt migration](db/migrations/20261222_transaction_imports.sql)
before enabling imports in a managed schema. Deploy the API and UI together.
Allow authenticated POST requests to `/transactions/import` with application/json.
Set a matching 256 KiB request body limit at the reverse proxy. The API also
bounds streamed bodies and allows ten attempts per minute per client IP per
instance. Configure trusted proxy forwarding before relying on client IPs.

In Reports, choose Import and download the CSV template. Replace its example
rows. The template uses saved categories when available. If a category is
missing, blank or ambiguous, choose a saved category in the import dialog.
Each selection applies to that name and transaction type in this file only.
If no categories exist for that type, add one in Settings → Transaction
Categories before retrying. Files must be UTF-8 comma-separated CSV or a plain single-sheet XLSX
with headers in A1:G1. Use one to 100 rows per file and at most 512 KiB.
The supported workbook layout uses sheet1.xml. Use values only, without
formulas, macros, external links or hidden rows.

| Column | Input |
| --- | --- |
| Date | YYYY-MM-DD or an Excel date without time. Posted at midnight in the importing device's time zone. |
| Type | Income or Expense |
| Description | Plain text, 1–500 characters |
| Amount | Positive INR, up to two decimals, without grouping or currency symbols |
| Source | Unique active source name |
| Category | Existing category name matching the transaction type |
| Payment | Existing payment method name. Use Cash or leave the cell blank for cash sources. |

The browser parses the spreadsheet locally, limits ZIP entries and expanded
sizes, rejects unsafe markup and formula prefixes, and renders values as text.
Only confirmed fields and resolved IDs go to the API. Treat these fields as
untrusted in future output formats too. The API validates rows, checks ownership,
locks the account, updates balances in file order and writes audit entries in
one transaction. Put income before expenses that depend on it. A failure rolls
back the batch. The account revision updates after a successful commit.

The database keeps an account-scoped fingerprint of each successful normalized
batch. A retry with the same rows in the same order returns 409, even if the
user has since deleted the transactions. Edited, reordered and overlapping
batches can add duplicates, as can repeated rows within one batch. Review
the preview and check existing reports before retrying an uncertain submission.

## Statement downloads

Reports → Download applies the saved date, type, source, category and payment
filters. The authenticated GET /transactions/statement endpoint shares the
report query predicates, including the user ID from authentication. It returns
up to 500 rows per page in chronological order. The browser checks the finance
revision across pages and cancels the export if it changes. Keep these responses
out of shared caches. The browser generates the files locally.

PDFs use the device's local dates and generation time, with a time zone offset.
The full CSV uses the seven import columns. For more than 100 rows, the ZIP
option provides numbered CSV files to import in order. The CSV format omits
times, notes, internal identifiers and loan or investment links. Importing
creates ordinary transactions and can duplicate existing entries. Ensure the
destination has matching sources, payment methods, categories and sufficient
balances. Spreadsheet formula prefixes are neutralized, control characters
replaced with spaces and angle brackets rendered as full-width characters.

## Default categories

Before deploying this version to an existing database, apply
[the default categories migration](db/migrations/20270101_default_categories.sql).
This adds a flag to each user. On startup, the API locks uninitialized accounts,
adds missing categories and marks the accounts initialized in one transaction.
Matching ignores letter case and surrounding whitespace within each type.
Existing categories retain their IDs, names and references. Each signup gets
10 income categories and 24 expense categories in the registration transaction.
Keep the flag set when users rename or delete defaults.
