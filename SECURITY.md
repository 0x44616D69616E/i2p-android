# Security

## Reporting a vulnerability

Please report vulnerabilities privately through GitHub's **Report a vulnerability** form on this repository's Security tab. Include the app, version, device and steps to reproduce. Do not open public issues for security problems.

## What the suite protects

- **Who you talk to and what you say.** Hush and Shadowboard connect peer to peer inside I2P. Network observers, your ISP and the other party's ISP see I2P traffic, not who is talking to whom.
- **Message content, now and later.** Hush encrypts every conversation end to end with keys from a hybrid X25519 + ML-KEM-768 key agreement, inside TLS 1.3 pinned to both identities. Recorded traffic stays confidential unless both X25519 and ML-KEM-768 are broken.
- **App isolation.** With Umbra's guard on, protected apps are placed behind a VPN that has no route to the internet. A protected app can only reach I2P through Umbra's loopback interfaces.
- **Data at rest.** Hush encrypts message bodies, contact names and its I2P keys with keys wrapped by a non-exportable Android Keystore key. Each conversation has its own key; deleting a conversation destroys its key, so its messages cannot be decrypted afterwards.
- **Local exposure.** Screenshots and the recent-apps preview are blocked by default. Clipboard copies of secrets are marked sensitive. Notifications never show message text or contact names. Backups and device transfer are disabled.

## What it does not protect

- **A compromised device.** Malware with root or accessibility access can read the screen and memory. So can anyone who unlocks your phone while Hush is open.
- **Your contacts.** A contact can screenshot on their own device, copy messages, or run a modified app that ignores retention.
- **Traffic analysis by a strong adversary.** I2P resists, but does not eliminate, timing correlation by an observer who watches both ends. Long-running sessions make correlation easier.
- **Out-of-band verification you skip.** Hush detects a changed identity and stops, but the first exchange of invitations must happen over a channel you trust. Compare safety numbers in person.
- **Clearnet browsing.** Veil can use an I2P outproxy for ordinary websites. The outproxy operator sees the sites you visit and any unencrypted content.
- **Fair play.** Shadowboard validates every move on both devices, but clocks run locally and a modified app can cheat. Matches are unrated.

## Design decisions

### Shared router access

Umbra exposes its state through a content provider guarded by a signature-level permission. Every call is checked again against the caller's UID, package name and signing certificate, and each app may only call the methods it needs. Ports are chosen at random on every start.

Before a client uses a port, it asks Umbra to `verify` it. Umbra confirms that the router is running, that the port belongs to the current set of interfaces, that i2pd did not report a bind failure, and that the client side of the connection belongs to the calling app. Umbra keeps each port reserved until the moment i2pd starts, so another app cannot claim it first.

### Post-quantum encryption

- **I2P layer.** All local destinations (proxies, SAM sessions, custom tunnels) publish encryption type 6 (hybrid ML-KEM-768 with X25519) alongside type 4 (X25519). Peers that understand type 6 use it; older peers use X25519. The setting is in Umbra's advanced settings and can be turned off.
- **Hush.** Independent of the router, every Hush connection runs its own hybrid key agreement; see [docs/HUSH-PROTOCOL.md](docs/HUSH-PROTOCOL.md).
- **Veil.** HTTPS connections offer the hybrid X25519MLKEM768 TLS key exchange to servers that support it.

Signatures are still classical (Ed25519 for I2P destinations, ECDSA P-256 for Hush identities). A future quantum computer could forge them, but it could not decrypt traffic recorded today.

### Supply chain

- i2pd is downloaded from a pinned release URL and verified against a pinned SHA-256 before it is packaged.
- Gradle, the Android platform and build tools are downloaded by the build script and verified against pinned SHA-256 values.
- Every library and Gradle plugin is checked against the SHA-256 values in `gradle/verification-metadata.xml`; a changed artifact stops the build.
- All four apps are signed with one key held only by the maintainer. The build refuses any signature whose certificate does not match the pinned fingerprint.

## Signing certificate

Official releases are signed with the certificate whose SHA-256 fingerprint is

```
8895bcfc9c9883ecd7d36e8b02543a87333940527baf5c3a8fee882316c80847
```

This is the fingerprint of the certificate, not of its public key or of an APK file. Check an APK before installing it:

```
apksigner verify --print-certs Hush-v<version>.apk
```
