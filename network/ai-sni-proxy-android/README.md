# AI SNI Proxy — Android integration for NeuroCore

This directory contains the Android port of the separately sourced
[SteepMans/ai-sni-proxy](https://github.com/SteepMans/ai-sni-proxy) project.
It is an optional network-connectivity component for NeuroCore, not part of
the spiking-neural simulation itself.

## Goal

Provide an Android-native, user-controlled way to apply the upstream SNI proxy
domain routing rules on devices without root access or Termux.

The upstream shell scripts edit the operating-system hosts file and require
root. Android applications cannot safely or normally edit the system hosts
file. The Android implementation will therefore use Android's `VpnService`
API and a local TUN interface. It must not require root.

## Planned integration

- A dedicated settings screen in NeuroCore to review the proxy endpoint, rule
  list status, and connection state.
- Explicit user action and Android's VPN consent dialog before starting.
- A foreground VPN service with a persistent notification and a clear stop
  action.
- Domain list loading from the upstream list URL, with a bundled fallback.
- Strict domain validation, normalization, deduplication, and atomic updates.
- Per-domain DNS handling: only configured names are mapped to the upstream
  proxy address; unrelated DNS traffic must continue to resolve normally.
- No TLS interception, certificate installation, traffic decryption, or
  collection of message contents.
- Clear diagnostics and safe shutdown; stopping the service must restore
  ordinary DNS routing.

## Important limitations

This is a DNS/SNI-routing helper, not a general-purpose VPN and not a guarantee
that every app will use the configured DNS path. Apps using their own
DNS-over-HTTPS, DNS-over-TLS, hard-coded IP addresses, or other bypasses may
not follow these rules. IPv4, IPv6, UDP/TCP DNS, Android Private DNS, and
interaction with another active VPN need explicit handling and tests.

The upstream default proxy endpoint and remote list URL must remain configurable.
Do not silently treat the upstream server as trusted: traffic routed to it
will be visible to its operator at the network-metadata level. TLS payloads
must remain end-to-end encrypted.

## Source and attribution

The upstream project is distributed under the MIT License. Preserve its
copyright and license notice in this integration when copying or adapting
substantial portions. Keep upstream-specific behavior and Android-specific
changes clearly documented.

## Development status

- [x] Create the isolated development branch.
- [x] Inspect upstream shell behavior, list URL, default endpoint, fallback
      list format, and root-dependent hosts-file mechanism.
- [ ] Import and license the bundled fallback domain list.
- [ ] Implement a pure Kotlin domain-rule parser and validator.
- [ ] Implement the Android VPN consent and foreground-service lifecycle.
- [ ] Implement DNS packet parsing and forwarding with safe failure behavior.
- [ ] Add unit tests for domain matching, DNS parsing, and rule-list updates.
- [ ] Add NeuroCore UI controls and diagnostics.
- [ ] Run source checks and an Android build only after explicit approval.

No build has been run as part of this initial setup.
