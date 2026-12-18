# Changelog

All four apps share one version number.

## 1.0.1

The first release with published APKs. Version 1.0.0 was tagged without them.

### Everywhere
- QR codes are drawn with sharp, pixel-aligned modules at every screen size instead of a scaled image.

### Hush
- Invitations are compact. The I2P destination inside is compressed and the code uses QR's alphanumeric mode, so the QR code shrinks from 93 to 49 modules across and scans quickly. Invitations made with 1.0.0 are not accepted; share a new one from **My invitation**.

### Documentation
- READMEs describe the current screens and settings.
- Release instructions use the `~/i2p-android-development/i2p-android` checkout.

## 1.0.0

The first release from the unified repository. Umbra, Hush, Veil and Shadowboard were rebuilt together around a shared core, a shared design system and a shared security model.

### Everywhere
- New native interface built on Android's own views with no UI framework: dark neon glass surfaces, clear status and one consistent layout across all four apps, each in the colours of its icon.
- Smaller attack surface: Umbra, Hush and Shadowboard contain no AndroidX or Jetpack libraries. Veil includes only the libraries GeckoView itself requires.
- QR codes are added by pasting first. The camera is requested only when you choose to scan, never when an add or join screen opens.
- Post-quantum encryption at the I2P layer: local destinations publish hybrid ML-KEM-768 + X25519 keys and fall back to X25519 for older peers.
- Screenshots and recent-apps previews are blocked by default in every app and can be allowed in settings.
- Screen rotation and resizing no longer restart screens or interrupt connections.
- Android 10 or newer is required.

### Umbra
- Launch profiles (All apps, Hush, Veil, Shadowboard, Custom) enable only the interfaces the chosen apps need.
- Three protection levels: Maximum (always-on VPN with lockdown), Standard, and Router only.
- Router ports are randomised on every start and held until the router binds them, so other apps cannot take them first.
- Suite apps verify each router port through Umbra before connecting. Access is limited per app to the operations it needs.
- Reachability checks, network statistics, router logs and configuration import and export.
- Every advanced i2pd setting is validated before use; the configuration cannot be injected through text fields.

### Hush
- End-to-end post-quantum encryption: a hybrid X25519 + ML-KEM-768 key agreement inside TLS 1.3 pinned to both identities.
- Encrypted storage with a separate key per conversation; deleting a conversation destroys its key.
- Messages are only marked delivered when the recipient stored them; expired arrivals are reported as expired.
- Persistent connections with automatic reconnection and an outbox for offline contacts.
- Retention from off to 30 days, delete-after-read, shared retention and remote conversation deletion.
- Safety numbers for in-person verification.

### Veil
- File downloads to Downloads/Veil, permission and form prompts, and new-window handling.
- Privacy controls for JavaScript, cookies, WebGL, WebRTC, storage, workers, autoplay and fonts, all off by default.
- Base32-only mode, HTTPS-only mode and optional outproxy, with new identity on demand.
- Separate downloads for 64-bit and 32-bit ARM devices.

### Shadowboard
- Single-use invitations with expiry, shared by QR code, link or clipboard.
- Play the built-in engine at four strengths, or pass and play on one device.
- Black and green theme with a choice of board styles.
- Game library, PGN and FEN import, PGN export, move-by-move review.
- Full rules on both devices, including repetition and fifty-move claims and FIDE time-out rules.

### Upgrading
1.0.0 installs over earlier versions; the application IDs and signing certificate are unchanged.
- **Hush** 1.0 uses a new protocol and storage format. Earlier conversations and contacts are removed on first start, and contacts need to exchange new invitations. Both sides need Hush 1.0.
- **Shadowboard** 1.0 uses invitation version 6. Both players need Shadowboard 1.0.
- **Umbra** starts with the new defaults. Re-apply any custom router settings after updating.
