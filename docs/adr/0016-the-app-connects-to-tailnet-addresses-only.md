---
status: proposed
---

# The app connects to tailnet addresses only

## Context

A pairing link names the bridge's address, and the app opens on any `enclos://pair` link a person taps. It accepted any `https://name[:port]`. A link from someone else could name a host on the internet: after one tap on Pair, that host was a host of the phone's, could send it messages and requests in an agent's name, and received its push token. The terminal's question protects a real host, not the phone: a hostile bridge skips it. The host's name proves nothing either, since a funnelled node has a `ts.net` name and a valid certificate.

What a person's own bridge has, and a host on the internet has not, is an address on the tailnet: enclos serves the bridge through `tailscale serve` only (enclos ADR 0042).

## Decision

The app's one HTTP client resolves a bridge's name and keeps only Tailscale's addresses, `100.64.0.0/10` and `fd7a:115c:a1e0::/48`. With none, the connection is not tried and ends saying that the address is not on the tailnet. An address written in digits is checked the same way before connecting. The client uses no proxy, which would resolve the name itself. This holds for a pairing and for every later connection.

## Runtimes

Generic: the check reads no runtime and is the same for every runtime.

## Consequences

- A link to a host outside the person's tailnet cannot pair, however it reached the phone. A node shared into the tailnet, or another member of it, still can: the card's "Pair only with a host of yours" stays.
- The app is tied to Tailscale's address ranges. Another transport would add its own ranges here.
- A bridge reached through a funnel, or with Tailscale off on the phone, does not connect, which is the point.
- The task board opens in the browser, not in the app's HTTP client. Its URL uses the paired host's origin, and the browser itself resolves the name outside `TailnetDns` and this check.
