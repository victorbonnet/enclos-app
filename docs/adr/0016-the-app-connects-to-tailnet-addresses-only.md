---
status: proposed
---

# The app filters bridge addresses by Tailscale prefixes

## Context

A pairing link names a bridge address, and the app opens on an `enclos://pair` link a person taps. Without a check, the app would connect to whatever address that name resolves to, inside or outside Tailscale's address prefixes. Bridge authentication and pairing confirmation are separate controls; this record covers only which addresses the app connects to.

## Decision

The app's HTTP client filters resolved addresses to the prefixes `100.64.0.0/10` and `fd7a:115c:a1e0::/48`; if none remain, it does not try the connection and ends with a stated reason. A numeric address is checked against the same prefixes before connecting. The client uses no proxy and follows no redirects. These checks apply to pairing and to every later connection through that client. They filter addresses by prefix: they do not establish that an address belongs to a particular tailnet member, nor which route reaches it.

## Runtimes

Generic: the check reads no runtime and is the same for every runtime.

## Consequences

- An address inside the prefixes passes the filter whoever holds it; bridge authentication and pairing confirmation still apply to it.
- The check is tied to Tailscale's address prefixes. Another transport would add its own prefixes here.
- The task board opens in the browser, not in the app's HTTP client. Its URL uses the paired host's origin, and the browser itself resolves the name outside `TailnetDns` and this check.
