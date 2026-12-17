# Android port design

## Existing upstream behavior

The source archive `ai-sni-proxy-main.zip` contains POSIX shell scripts for
Linux/macOS and a PowerShell script for Windows. The POSIX implementation:

1. Uses `84.38.189.217` as its default proxy endpoint.
2. Downloads `https://chimney.steep-man.ru/ai-sni-proxy/domains.txt`.
3. Rejects a downloaded list containing fewer than 20 valid host names.
4. Falls back to the repository's `domains/fallback.txt`.
5. Removes comments, blank lines, malformed names, duplicates, and leading-dot
   wildcard entries before writing.
6. Adds mappings to the system hosts file and creates a timestamped backup.
7. Requires root for enabling/disabling because it edits `/etc/hosts`.

The Android port must preserve the domain-list validation and fallback intent,
but must not copy the hosts-file editing mechanism.

## Android architecture

Package namespace: `org.neurocore.network.aisni` (proposed; confirm against
the existing Android source package before implementation).

Components:

- `DomainRule`: immutable normalized domain rule.
- `DomainListRepository`: remote fetch, bundled fallback, validation,
  deduplication, version metadata, and atomic persistence.
- `DomainMatcher`: exact and explicitly supported suffix matching. No
  accidental substring matching.
- `DnsPacketCodec`: bounded parser/encoder for DNS messages. Reject malformed
  packets and oversized labels safely.
- `DnsForwarder`: forwards unrelated requests to configured upstream DNS and
  synthesizes configured proxy answers without altering TLS.
- `AiSniVpnService`: owns the TUN descriptor, foreground notification,
  lifecycle, and routing policy.
- `ProxySettingsRepository`: stores endpoint and user settings.
- Compose screen: connect/disconnect, endpoint, rule-list state, and logs.

## Safety and correctness requirements

- Never modify Android's global hosts file or device-wide settings.
- Never install a user CA or perform TLS interception.
- Never log DNS payloads beyond the queried hostname needed for local
  diagnostics; provide a setting to disable hostname diagnostics.
- Validate the proxy endpoint as an IP literal or a safely resolved host.
- Keep the fallback list intact if a download fails, is empty, truncated, or
  contains too few valid names.
- Replace a saved list atomically only after validation succeeds.
- Keep the previous working list if a refresh fails.
- Handle service stop, process death, descriptor closure, and VPN revocation.
- Do not claim protection or routing for traffic that bypasses the VPN DNS path.
- Do not silently override an already active VPN. Explain the Android
  single-active-VPN limitation to the user.

## Test plan

1. Parser: comments, CRLF, whitespace, duplicate names, invalid labels,
   leading-dot entries, IDN policy, and empty input.
2. Matcher: exact host, subdomain, unrelated suffix, case folding, and
   trailing dot.
3. DNS: A, AAAA, malformed compression pointers, truncated packets, TCP DNS,
   and transaction-ID preservation.
4. Repository: successful refresh, timeout, HTTP error, truncated response,
   fallback recovery, and atomic persistence.
5. Service: permission denied, permission granted, explicit stop, VPN revoked,
   and process restart.
6. Integration: selected domain resolves to proxy endpoint while an unrelated
   domain uses ordinary DNS.

## Non-goals

- A generic VPN tunnel for all device traffic.
- TLS decryption, certificate spoofing, or content inspection.
- Circumventing an app's own encrypted DNS implementation.
- Modifying or replacing NeuroCore's neural simulation, learning data, or
  sensory processing.
