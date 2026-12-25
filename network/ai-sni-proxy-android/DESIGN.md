# Android port design and implementation notes

## Upstream behavior inspected

The upstream POSIX client uses proxy endpoint `84.38.189.217`, downloads
`https://chimney.steep-man.ru/ai-sni-proxy/domains.txt`, rejects lists with
fewer than 20 valid host names, and falls back to `domains/fallback.txt`.
Its cleaner strips comments, whitespace, CR characters, duplicates and
leading-dot wildcard lines. It writes exact host mappings into a marked block
in `/etc/hosts`, making root mandatory on desktop Linux/macOS.

Android cannot edit the system hosts file without root. This port replaces that
mechanism with a DNS-only `VpnService`; it does not change the device hosts
file and does not tunnel all IP traffic.

## Components

- `DomainListRepository`: HTTPS fetch, ASCII hostname validation,
  deduplication, minimum-list-size check, bundled gzip fallback and atomic
  replacement in app-private storage.
- `DnsPacketCodec`: bounded single-question DNS parser, compression-pointer
  loop limit, A/NODATA response builder and safe truncated response builder.
- `Ipv4UdpPacket`: IPv4/UDP DNS packet validation and response packet
  construction.
- `AiSniProxyVpnService`: VPN consent integration, foreground notification,
  TUN lifecycle, exact-match domain routing and protected upstream DNS sockets.
- `AiSniProxyScreen`: NeuroCore UI for connection state, proxy IPv4, list
  refresh and privacy/limitation notices.

## Packet path

1. The VPN interface assigns `10.111.0.1/32`, configures DNS
   `10.111.0.2`, and routes only `10.111.0.2/32` into the TUN.
2. The service accepts IPv4 UDP packets with destination port 53.
3. For an exact listed domain's A query, it returns the configured proxy IPv4.
4. For an exact listed domain's AAAA query, it returns NODATA (the endpoint is
   IPv4-only).
5. Other DNS queries are forwarded to `1.1.1.1`, then `8.8.8.8` on failure.
6. The app receives the DNS response. The subsequent TLS connection uses the
   normal network route and connects to the proxy IP, preserving the original
   hostname in TLS SNI.

The socket used for upstream DNS is protected from the VPN to prevent a loop.

## Safety and limitations

- No root and no global hosts-file edits.
- No TLS interception, CA installation, content decryption or message logging.
- Only explicit user-initiated VPN operation with Android consent.
- Foreground notification includes a stop action.
- A failed list refresh never replaces the last valid list.
- Exact hostname matching avoids unsafe substring matching.
- IPv4 UDP only; DNS-over-TCP, IPv6 DNS, DoT/Private DNS and DoH bypass are not
  supported by this first pass.
- A truncated upstream UDP response triggers a protected TCP DNS retry to the same resolver; the resulting UDP payload is fragmented into IPv4 packets that fit the TUN MTU. Device-originated TCP DNS is not intercepted.
- Android allows only one active VPN per user/profile.
- Proxy operators can observe IP, SNI hostname and traffic metadata.
- Unrelated DNS queries are sent to Cloudflare/Google public resolvers.

## Verification

Unit tests cover query parsing, answer construction, compression-pointer
self-loops, endpoint IPv4 validation, and IPv4/UDP reply address and port
reversal. The build and tests are intentionally not run until the repository
owner explicitly authorizes compilation.
