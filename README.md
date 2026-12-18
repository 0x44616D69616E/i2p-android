<div align="center">
  <h1>i2p-android</h1>
  <p><strong>Private by default. Configurable by choice.</strong></p>
  <p>Four Android apps that share one I2P router: a VPN guard, a messenger, a browser and a chess board.</p>
</div>

<!-- downloads:start -->
<table>
  <tr>
    <td align="center" width="50%">
      <img src="umbra/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" alt="" /><br />
      <strong><a href="umbra/README.md">Umbra</a></strong><br />
      I2P router and VPN guard<br />
      <a href="https://github.com/0x44616D69616E/i2p-android/releases/download/v1.0.1/Umbra-v1.0.1.apk"><strong>Download Umbra v1.0.1</strong></a>
    </td>
    <td align="center" width="50%">
      <img src="hush/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" alt="" /><br />
      <strong><a href="hush/README.md">Hush</a></strong><br />
      End-to-end encrypted messaging<br />
      <a href="https://github.com/0x44616D69616E/i2p-android/releases/download/v1.0.1/Hush-v1.0.1.apk"><strong>Download Hush v1.0.1</strong></a>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <img src="veil/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" alt="" /><br />
      <strong><a href="veil/README.md">Veil</a></strong><br />
      Private browsing for I2P sites<br />
      <a href="https://github.com/0x44616D69616E/i2p-android/releases/download/v1.0.1/Veil-v1.0.1.apk"><strong>Download Veil v1.0.1</strong></a><br />
      <sub>For most phones. Older 32-bit phones: <a href="https://github.com/0x44616D69616E/i2p-android/releases/download/v1.0.1/Veil-v1.0.1-armeabi-v7a.apk">armeabi-v7a</a></sub>
    </td>
    <td align="center" width="50%">
      <img src="shadowboard/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" alt="" /><br />
      <strong><a href="shadowboard/README.md">Shadowboard</a></strong><br />
      Peer-to-peer chess<br />
      <a href="https://github.com/0x44616D69616E/i2p-android/releases/download/v1.0.1/Shadowboard-v1.0.1.apk"><strong>Download Shadowboard v1.0.1</strong></a>
    </td>
  </tr>
</table>

<p align="center">
  <a href="https://github.com/0x44616D69616E/i2p-android/releases/download/v1.0.1/SHA256SUMS-v1.0.1.txt">SHA-256 checksums</a> ·
  <a href="https://github.com/0x44616D69616E/i2p-android/releases/tag/v1.0.1">Release notes</a> ·
  <a href="https://github.com/0x44616D69616E/i2p-android/releases">All releases</a>
</p>
<!-- downloads:end -->

## How the apps fit together

```
 ┌─────────────┐                       ┌─────────────────────────┐
 │ Hush        │ ──────── SAM ───────▶ │ Umbra                   │
 │ Shadowboard │ ──────── SAM ───────▶ │  i2pd router, VPN guard │ ──▶ I2P network
 │ Veil        │ ───── HTTP proxy ───▶ │                         │
 └─────────────┘   verified loopback   └─────────────────────────┘
```

**Umbra** runs the i2pd router and an Android VPN that only the suite apps are placed behind. The VPN carries no traffic; it exists so that a protected app cannot reach the ordinary internet even if it tries. Hush, Veil and Shadowboard ask Umbra where the router is, verify that the port they are about to use really belongs to Umbra's router, and only then connect.

Install Umbra and the apps you want. Hush and Shadowboard can also run their own built-in router when Umbra is not installed, at the cost of a separate router per app and no VPN guard.

| | Umbra | Hush | Veil | Shadowboard |
|---|---|---|---|---|
| Needs Umbra | — | Optional | Required | Optional |
| Built-in router | Yes | Yes | No | Yes |
| Post-quantum | Hybrid ML-KEM leasesets | Hybrid ML-KEM end-to-end + leasesets | Hybrid ML-KEM leasesets via Umbra, plus hybrid TLS where sites offer it | Hybrid ML-KEM leasesets |
| Camera | — | Only when you scan a contact's QR code | — | Only when you scan an invitation |

## Security at a glance

- **Hardened defaults.** Screenshots blocked, loopback-only interfaces on random ports, no transit, no UPnP, no backups, no analytics, no crash reporters.
- **Post-quantum encryption.** Destinations publish hybrid ML-KEM-768 + X25519 encryption keys (I2P encryption type 6) when the router supports them, and fall back to X25519 for older peers. Hush adds its own hybrid X25519 + ML-KEM-768 handshake inside a mutually pinned TLS 1.3 channel, so a recorded conversation stays protected if either primitive is later broken.
- **One signing key.** All four apps share one certificate. Umbra gives router access only to apps signed with it and checks the caller's package, UID and signature on every request.
- **No servers.** There are no accounts, no relays and no update checks. Everything travels inside I2P.

Read [SECURITY.md](SECURITY.md) for the threat model and known limits. None of these apps has had an independent security audit.

## Requirements

Android 10 or newer. arm64 and 32-bit ARM phones are supported; Umbra, Hush and Shadowboard also run on x86_64 emulators.

## Verifying a download

Each release lists the SHA-256 checksum of every APK, and all APKs carry the same signing certificate:

```
apksigner verify --print-certs Umbra-v<version>.apk
sha256sum -c SHA256SUMS-v<version>.txt
```

Official releases are signed with the certificate whose SHA-256 fingerprint is:

```
8895bcfc9c9883ecd7d36e8b02543a87333940527baf5c3a8fee882316c80847
```

Android refuses to update an app whose certificate changed.

## Building

See [docs/BUILD.md](docs/BUILD.md). In short, on Linux or in Termux:

```
tools/init-signing.sh   # once: creates the suite signing key
tools/build.sh          # tests, builds and signs all apps
```

## Repository layout

| Path | Contents |
|---|---|
| `core/` | Shared SAM client, Umbra guard contract, embedded router supervisor |
| `design/` | Native design system: palettes, glass surfaces, components, icons, QR rendering |
| `scanner/` | Camera2 and ZXing QR scanner used by Hush and Shadowboard, opened only on request |
| `router-binary/` | Pinned and checksum-verified i2pd binaries |
| `umbra/` `hush/` `veil/` `shadowboard/` | The apps |
| `tools/` | Build, signing and release scripts |
| `docs/` | Architecture, protocols and build notes |

## License

GNU General Public License v3.0. See [LICENSE](LICENSE) and [THIRD_PARTY.md](THIRD_PARTY.md).
