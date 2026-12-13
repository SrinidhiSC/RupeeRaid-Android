# RupeeRaid server migration plan

Planning draft · ITAD contract pinned to the supplied `openapi (1).json` (IsThereAnyDeal API **2.11.0**)

## ITAD endpoint map

The attached OpenAPI file is the ITAD contract for this plan. It documents two alternatives for key-authenticated operations, query parameter `key` and header `ITAD-API-Key`. The Worker will use the header. OAuth is a separate credential. For the three documented shop/title lookup operations, the security list also contains an empty object, so the spec permits a request without authentication. Keep the existing shop-ID lookup behind the Worker when migrating it, and use the documented keyless option there to avoid assuming what quota it uses.

| Current app operation | Exact ITAD method and path | Who calls ITAD |
| --- | --- | --- |
| Search by title | `GET /games/search/v1` | Worker with API key. Require `title`. ITAD allows 1–100 results, defaults to 20. Keep the app's 25-result search and up to 100 for series lookup. |
| Regional prices | `POST /games/prices/v3` | Worker with API key. JSON array of up to 200 game UUIDs. Keep explicit `country` and the current voucher setting. Validate optional `deals`, `capacity`, and `shops` if exposed. |
| Shop ID mapping | `POST /lookup/shop/{shopId}/id/v1`, `POST /lookup/id/shop/61/v1` | Worker uses the keyless option. It accepts the shops used by Android, and validates and bounds both ITAD UUID and Steam path arrays. |
| Game info and community stats | `GET /games/info/v2`, `GET /stats/waitlist/v1` | Worker with API key. Preserve the game's ID and the stats region. |
| Historical and store lows | `POST /games/historylow/v1`, `POST /games/storelow/v2` | Worker with API key. Keep regional inputs and request bodies per operation. |
| Price history, bundles, giveaways, subscriptions | `GET /games/history/v2`, `GET /games/bundles/v2`, `GET /games/giveaways/v1`, `POST /games/subs/v1` | Worker with API key. Preserve the filters and parameters used by Android for each operation. |
| Deals feed | `GET /deals/v2` or `POST /deals/v2` | Both support key and OAuth alternatives. Keep Android's existing authenticated POST for launch, including personalized filters. A future shared feed can use a separate Worker route with an API key and only public filters. POST takes JSON and no query parameters. |
| Read profile | `GET /user/info/v2` | Android with ITAD OAuth `user_info`. |
| Read or change waitlist | `GET`, `PUT`, `DELETE /waitlist/games/v1` | Android with `wait_read` for GET and `wait_write` for writes. |
| Read or change collection | `GET`, `PUT`, `DELETE /collection/games/v1` | Android with `coll_read` for GET and `coll_write` for writes. |
| Read or change ignore list | `GET`, `PUT`, `DELETE /ignored/games/v1` | Android with `ignored_read` for GET and `ignored_write` for writes. |
| Read or change notes | `GET`, `PUT`, `DELETE /user/notes/v1` | Android with `notes_read` for GET and `notes_write` for writes. |

For personalized deals, the spec lists `wait_read` and `coll_read` for the OAuth alternative. Use the existing scopes and consent flow for account calls. Keep the current browser authorization URL `https://isthereanydeal.com/oauth/authorize/` and token/refresh URL `https://isthereanydeal.com/oauth/token/`. The attachment documents authorization code with PKCE and says access-token length can vary. It does not specify native redirect registration rules or require a new client secret for the current flow. Verify that the existing client ID and redirect are still registered before changing anything in ITAD settings.

The attached spec documents **1,000 requests per five minutes by default for accounts with verified email**, directs developers to the app setup page for their actual limits and usage, and specifies `429` with `Retry-After`. Use the account's displayed limit to configure the Worker, with headroom. The file documents technical access but gives no cache TTLs or approval for RupeeRaid's particular distribution. Its terms allow private personal use and require approval for private use beyond personal use. If testing solely as the owner, check for any endpoint-specific approval before calling live routes. If testing with friends or distributing publicly, settle eligibility and shared-key use with ITAD before enabling the live proxy for those users.

## Recommended first release

Use one **Sign in with IsThereAnyDeal** button and the app's existing native OAuth flow. Cloudflare hosts the proxy for search and regional prices. ITAD continues to hold personal lists and notes. The phone keeps alerts, history, and preferences. This design needs no Firebase project or app database.

| Task | Where it runs | Credential |
| --- | --- | --- |
| Sign in | Android → ITAD browser consent and token endpoint | Existing public client ID, authorization code, S256 PKCE |
| Verify access to RupeeRaid's proxy | Worker → ITAD profile endpoint | User's ITAD access token with `user_info` |
| Search and fetch shared prices | Android → Worker → ITAD | User's ITAD access token authenticates to the Worker. The Worker calls ITAD's shared endpoints with the owner's key. |
| Manage personal lists and notes | Android → ITAD | Existing user OAuth scopes |
| Refresh sign-in and check background prices | Existing Android job and encrypted vault | Existing ITAD refresh flow. Refresh tokens remain on Android. |

Keep existing ITAD sessions on upgrade. The app continues to open ITAD's own consent page.

## Verify with ITAD before using a shared key

- Ask ITAD to confirm that RupeeRaid's intended audience and features are acceptable, that one owner-owned key may serve these Android users through a private Worker, and which routes and cache lifetimes are allowed. Ask about redistribution, any limits on price-alert polling, and the registered application's actual quota. Preserve attribution, prices, affiliate links, and source URLs. ITAD's terms restrict competing products and require contacting ITAD for private use. [ITAD terms](https://github.com/IsThereAnyDeal/API/blob/master/TERMS_OF_SERVICE.md)
- Keep the native ITAD registration and exact redirect URI `in.rupeeraid.mobile://signin` if they still work. The public client ID can remain in the APK. The app already opens browser consent and exchanges the code with S256 PKCE. It should continue to use OAuth state, keep the least necessary scopes, and verify the account on reconnect. A new callback or OAuth client secret is only needed if we move the OAuth exchange server-side or ITAD requires a different registration. Confirm whether ITAD wants the shared server key under the existing app or a separate registration. [ITAD app settings](https://isthereanydeal.com/apps/my/) · [Official API specification](https://github.com/IsThereAnyDeal/API/blob/master/dist/openapi.json)
- Use the endpoint map above for the first migration. Start with title search and batched regional prices, then move the other key-backed calls from `MobileApi.java` and `GameCatalog.java`. Restrict the Worker to those operations. The spec marks some operations as internal and reserves them for ITAD's own services.

## Beginner setup walkthrough

1. **ITAD**. Confirm the registered native OAuth client and redirect. Get the ITAD username to allow for staging. Use the existing owner API key for approved live requests. Confirm approval for the intended use before enabling a shared pilot.
2. **Cloudflare**. The staging Worker already exists. Set its pilot usernames in `wrangler.jsonc` and enter the approved ITAD key through the hidden Wrangler secret prompt. Use test fixtures for local development. [Worker setup](server/README.md) · [Worker secrets](https://developers.cloudflare.com/workers/configuration/secrets/)
3. **Pilot**. Check permitted, revoked and unpermitted sessions. Then verify a signed in-place Android upgrade before expanding the allowlist.

## Worker behavior and quota controls

- Expose specific versioned routes such as `GET /v1/games/search` and `POST /v1/games/prices`. Validate and bound query lengths, game IDs, batch sizes, supported regions, and any options. Map each route to a fixed ITAD host, path, and method. Send the key in the `ITAD-API-Key` header where documented. Do not forward caller authorization or arbitrary paths or URLs. Use short upstream timeouts.
- Validate bearer access tokens with ITAD's `GET /user/info/v2`. Use its returned username for the staging allowlist and per-account quota. The attachment documents no stable user ID in that response or token verification keys for a local identity check. Never trust caller-supplied identity or decoded JWT claims. Review username stability and client binding with ITAD before widening access. Keep profile responses private and avoid caching or storing access tokens.
- Throttle profile attempts per Cloudflare location and client address. Enforce a separate per-account limit for the proxy. Use a SQLite Durable Object to reserve all ITAD calls including profile validation against a shared rolling budget, even across locations and routes. Honor ITAD's `429` and `Retry-After` with a shared cooldown. [Cloudflare rate limiting](https://developers.cloudflare.com/workers/runtime-apis/bindings/rate-limit/) · [Durable Objects pricing](https://developers.cloudflare.com/durable-objects/platform/pricing/)
- Authenticate and check access before serving cache hits. Cache approved, successful shared lookups only. Include all result-changing inputs in the key, such as region, store filters, sorted game IDs, and coupon options. Use short approved TTLs for prices and longer approved TTLs for stable metadata. Canonicalize batch requests and reduce duplicate fetches where practical. Cloudflare Cache API results are local to the data center, so budget for cross-location misses. Avoid caching credentials, private account data, or errors. Label stale prices in the app and only use fresh verified data to trigger alerts. [Cloudflare Cache API](https://developers.cloudflare.com/workers/runtime-apis/cache/)
- Record route names, latency, cache hits, and status counts without tokens, API keys, raw request bodies, or personal identifiers. Track Worker CPU, upstream calls, and alert job traffic. Keep the pilot within Worker Free's 100,000 requests/day and 10 ms CPU per invocation. Stay within the confirmed ITAD request budget as well. [Workers limits](https://developers.cloudflare.com/workers/platform/limits/)

## Implementation and rollout

| Phase | Deliverable and exit check |
| --- | --- |
| 1. Worker and local tests | Implement auth, approved route mappings, cache and limits with a fake ITAD upstream. Verify rejected and revoked tokens, missing scopes, unsupported input, region isolation, budget exhaustion, retries, and secret redaction. |
| 2. Android staging build | Proxy search, price batches, and every other catalog call in the endpoint map through the Worker. Refresh a rejected ITAD access token once and retry the idempotent lookup once. Preserve direct ITAD OAuth and local storage. Hide the personal-key UI in the pilot and keep its saved value available to legacy builds. |
| 3. In-place pilot | Start with the owner and a small invite list. Test install-over with the same app ID and signing identity, existing OAuth scopes and consent, game details and price history, ITAD sign-out, wishlist and collection writes, INR and alternate regions, alerts after reboot, and cache expiry. Check that cached browsing and ITAD account actions remain available during a Worker outage. |
| 4. Cutover | Publish a signed public upgrade once the pilot and ITAD approval are complete. Remove the legacy personal-key path after coverage is verified. Preserve ITAD tokens, preferences, and alert state. Keep the shared key in Worker Secrets. |

Deploy the Worker before shipping the Android client. Keep an approved prior Worker deployment available for rollback. During an outage, use the app's dated cached data and retry later. For future sign-out/account switching, stop background proxy requests while signed out and guard against mixing data between ITAD accounts.

### Staging status

Staging build 35 verified live search and pricing with the pilot account. Build 36 extends coverage to the remaining catalog operations and has local Android routing tests and Worker contract tests. The next check is live phone verification of the expanded routes before cutover. [Worker setup and tests](server/README.md)
