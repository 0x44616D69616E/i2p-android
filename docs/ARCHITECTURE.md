# Architecture

## Modules

```
core ─────────┬─────────────┬──────────────┬──────────────┐
design ───────┤             │              │              │
router-binary ┤             │              │              │
scanner ──────┤             │              │              │
            umbra         hush           veil      shadowboard
```

| Module | Responsibility |
|---|---|
| `core` | Suite constants, encodings, the SAM v3 client (`SamSession`, `SamCodec`), the Umbra guard contract and client, and `EmbeddedRouter`, which runs a private SAM-only i2pd for apps that do not use Umbra. |
| `design` | Native design system built on platform views only: a palette per app taken from its icon (Umbra cyan, Hush violet, Veil ice blue, Shadowboard green, all on black), glass surfaces, components, a screen stack with transitions, stroke icons, QR rendering and screen-security helpers. |
| `scanner` | Camera2 and ZXing QR scanning in a full-screen dialog. Only Hush and Shadowboard include it. The camera permission is requested only when the user taps Scan; pasting is always offered first. |
| `router-binary` | The pinned i2pd executables for arm64-v8a, armeabi-v7a and x86_64, packaged as native libraries so Android installs them executable, plus reseed certificates. |

## Umbra

`GuardService` is a `VpnService`. On start it:

1. Builds the router configuration from the selected profile and protection level. `RouterConfig` validates every value; text that could add lines or sections to the i2pd configuration is rejected.
2. Reserves loopback ports for each enabled interface and holds the sockets open.
3. Establishes the VPN for the protected apps. The VPN has no routes to the internet; its only purpose is to block protected apps from leaving through the normal network. With Maximum protection, Android's always-on lockdown also blocks every other app while Umbra runs.
4. Releases the reserved ports immediately before starting i2pd, then watches i2pd's log for bind failures.
5. Probes the SAM bridge and the HTTP proxy, measures reachability through I2P, and publishes a snapshot.

Clients reach Umbra through `GuardProvider`, a content provider guarded by the signature permission `org.veil.permission.GUARD`:

| Method | Hush | Shadowboard | Veil |
|---|---|---|---|
| `status` | ✓ | ✓ | ✓ |
| `verify` | ✓ | ✓ | ✓ |
| `check` | ✓ | ✓ | ✓ |
| `rotate` | | | ✓ |
| `disconnect` | | | ✓ |

`verify(port, localPort)` succeeds only if the router is ready, the port is one of the current interfaces, no interface failed to bind, and Android reports the calling app as the owner of the client end of that connection.

## Hush

`MessagingService` owns the connection to the router (through Umbra, the embedded router, or an external SAM bridge) and the `Messenger`. The messenger keeps one authenticated channel per contact, sends from the outbox in order, and tracks each message until it is acknowledged. The `Vault` is an SQLite database with `secure_delete` on and write-ahead logging off. Message bodies, names and the private I2P destination are encrypted with AES-256-GCM under per-conversation and metadata keys, which a non-exportable Android Keystore key wraps. See [HUSH-PROTOCOL.md](HUSH-PROTOCOL.md).

## Veil

One `GeckoRuntime` lives for the life of the process. Its preferences come from a generated configuration file that sends every request through Umbra's HTTP proxy, disables direct connections, DNS and prefetching, and applies the privacy settings. Before loading a page, Veil checks that Umbra's guard is at Maximum protection, verifies the proxy port, and restarts the engine if the port, the outproxy choice or the router generation changed.

## Shadowboard

`Match` is a process-wide controller for local, engine and online games. Online matches run over a fresh transient I2P destination per invitation, through Umbra, the embedded router or an external SAM bridge. `MatchService` keeps the process in the foreground while a match is active. See [SHADOWBOARD-PROTOCOL.md](SHADOWBOARD-PROTOCOL.md).
