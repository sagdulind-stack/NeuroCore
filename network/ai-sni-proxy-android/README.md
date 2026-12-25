# AI SNI Proxy — Android integration for NeuroCore

This folder documents the Android-native port of [SteepMans/ai-sni-proxy](https://github.com/SteepMans/ai-sni-proxy), integrated as an optional section inside the existing NeuroCore Android app. The port does not copy or execute the upstream desktop shell scripts.

## Implemented in this branch

- NeuroCore navigation entry **AI SNI Proxy**.
- Android `VpnService` consent flow and foreground service with a persistent stop notification.
- DNS-only TUN routing: only requests sent to the VPN's virtual DNS endpoint are routed into the service; the rest of the device's IP traffic is not tunneled.
- A bounded IPv4/UDP DNS packet reader and response writer.
- Exact domain matching based on the upstream cleaned hosts-file behavior.
- Synthetic A answers pointing to the configured proxy IPv4 address; AAAA queries for matched names return NODATA because the default proxy endpoint is IPv4.
- Forwarding of unrelated DNS queries to Cloudflare DNS with Google DNS as fallback.
- HTTPS download of the upstream domain list, minimum-count validation, and an embedded compressed copy of the upstream fallback list.
- Atomic persistence of a validated replacement list; a failed refresh leaves the previous list in place.
- Editable IPv4 proxy endpoint, status, domain count, list source, and last-update time.
- Unit tests for DNS question parsing, response construction, malformed compression pointers, IPv4 validation, and packet address/port reversal.

## Build and target

- Android package: `org.neurocore.app`
- Minimum Android: API 26
- Target SDK: 35
- Native ABI remains `arm64-v8a`
- No root, Termux, external companion app, or extra VPN app is required.

## Important protocol limits

This implementation accepts DNS requests from the device over IPv4/UDP. It does not intercept device-originated DNS-over-TCP, IPv6 DNS packets, Android Private DNS/DoT, or applications' own DNS-over-HTTPS. If an upstream UDP response is truncated, the service attempts a protected TCP DNS query to the same resolver and returns the complete response as IPv4 fragments sized for the TUN MTU. If that upstream TCP attempt also fails, a client-side TCP retry is not handled. Some apps may bypass the Android system resolver entirely. The feature must not be described as a universal network unblocker.

Only DNS packets are sent through the local TUN interface. When a selected domain resolves to the proxy address, that app's subsequent TCP/TLS connection travels directly over the device's normal network to the proxy. The SNI proxy routes TLS by the server name and does not decrypt HTTPS content.

## Privacy and trust

The default endpoint `84.38.189.217` and upstream list URL are inherited from the source project. The proxy operator can observe the user's public IP address, TLS SNI hostname, connection timing, and traffic volume for routed services. HTTPS application payloads remain encrypted end-to-end. Users can replace the default IPv4 endpoint with their own server.

Unrelated DNS queries are sent to public resolvers `1.1.1.1` and `8.8.8.8`; those DNS providers can see the queried hostnames. No DNS query contents are written to app logs.

Android permits only one active VPN service per user/profile. Starting this feature may replace another VPN; Android controls the consent and reports the active VPN state. The user must explicitly approve the system VPN dialog.

## Source and license

The upstream project is MIT-licensed. Its copyright and license notice are preserved in [LICENSE](LICENSE). The fallback list is copied from upstream `domains/fallback.txt` and compressed for Android assets; the source list's comments and invalid entries are filtered at runtime using the upstream cleaning intent.

## Build policy

No Gradle, CMake, NDK, APK, or AAB build has been run for this change. The repository's owner previously required explicit approval before compilation. Source-level unit tests are added but have not yet been executed.
