<div align="center">
  <img src="src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" alt="" />
  <h1>Hush</h1>
  <p>Private, post-quantum messaging over I2P</p>
</div>

<!-- downloads:start -->
<p align="center"><a href="https://github.com/0x44616D69616E/i2p-android/releases/download/v1.0.1/Hush-v1.0.1.apk"><strong>Download Hush v1.0.1</strong></a></p>
<!-- downloads:end -->

Hush sends messages directly between two phones inside the I2P network. There are no accounts, no phone numbers and no servers.

## Getting started

1. Install [Umbra](../umbra) and connect it, or choose Hush's built-in router during setup.
2. Open Hush and follow the setup. Your device gets a permanent identity and I2P address.
3. Add a contact: open **My invitation** and send or show it to them, then paste theirs in **Add contact**, or tap **Scan QR code**. Both sides must add each other.
4. Compare the **safety number** on the contact's page in person. If it matches on both phones, nobody is in the middle.

## Encryption

Every connection runs TLS 1.3 pinned to both identities, and inside it a hybrid **X25519 + ML-KEM-768** key agreement that derives fresh keys for each session. A conversation recorded today stays confidential unless both algorithms are broken. Details: [Hush protocol](../docs/HUSH-PROTOCOL.md).

## Disappearing messages

Each conversation has its own retention, from off to 30 days, optionally counted from when a message is first read. With **Apply on both devices**, your contact's Hush follows the same policy. **Delete for both** asks your contact's device to delete the conversation too.

Deleting a conversation destroys its encryption key, so anything left of it in the phone's storage can no longer be decrypted.

## Routing

| Option | When to use it |
|---|---|
| **Umbra** (recommended) | Shares one router with the other suite apps and adds the VPN guard. |
| **Built-in router** | Umbra is not installed. Hush runs its own router; it uses more battery and has no VPN guard. |
| **External SAM** | You run another I2P router on this device yourself. Hush cannot verify it, so this is for advanced use. |

## Good to know

- Both people must be online at the same time for a message to arrive. Messages wait in an encrypted outbox until then.
- Notifications say only "New message".
- Losing your phone or uninstalling Hush loses your identity. Your contacts will need your new invitation.
- A contact can still copy or photograph what you send.

See the suite's [security overview](../SECURITY.md).
