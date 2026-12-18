# Hush protocol

Protocol version 1, introduced in Hush 1.0. Earlier Hush releases cannot talk to 1.0.

## Identities and invitations

Each device has one identity: an ECDSA P-256 key pair generated inside the Android Keystore. Its **pin** is the SHA-256 of the public key's SubjectPublicKeyInfo. Hush stores the pin on first use and refuses to start if the keystore later returns a different key.

Each device also has one persistent I2P destination (Ed25519 signatures), created through SAM and stored encrypted in the vault.

An invitation carries both:

```
HUSH:<base32( 0x03 ‖ pin[32] ‖ form[1] ‖ body )>
```

Base32 is the RFC 4648 alphabet, uppercase, without padding, so the QR code can use its compact alphanumeric mode; parsing ignores case. `form` is `0x01` when `body` is the zlib-compressed destination and `0x00` when it is the raw destination; the encoder compresses only when that is smaller. i2pd fills a destination's padding with one repeated random block, so a typical 391-byte destination compresses to under 100 bytes and the whole invitation fits a version 8 QR code. The decoder inflates at most 1536 bytes, rejects truncated or trailing data, and validates the destination structure.

Two people become contacts when each has scanned or pasted the other's invitation. The **safety number** is derived from SHA-512 over a fixed label and both pins in sorted order, shown as twelve groups of five digits. Both devices display the same number; compare it in person.

## Connection

1. **I2P stream.** The initiator opens a SAM stream to the contact's destination. Each pair of contacts keeps one connection open; if both connect at once, the connection started by the device with the lower pin wins.
2. **Pinned TLS 1.3.** Both ends present self-signed certificates for their identity keys. Each side rejects the handshake unless the negotiated protocol is TLS 1.3 and the peer's pin matches the contact it expects. This authenticates both parties.
3. **Hybrid key agreement** inside TLS:

   | Direction | Message |
   |---|---|
   | initiator → responder | `"HSH4" ‖ 0x01 ‖ X25519 public key[32] ‖ ML-KEM-768 encapsulation key[1184]` |
   | responder → initiator | `"HSH4" ‖ 0x01 ‖ X25519 public key[32] ‖ ML-KEM-768 ciphertext[1088]` |

   Both keys are ephemeral. Each side computes the X25519 shared secret and the ML-KEM shared secret, then

   ```
   transcript = SHA-256( lp("hush/pq-hybrid/1") ‖ lp(initiator pin) ‖ lp(responder pin) ‖ lp(message 1) ‖ lp(message 2) )
   keys       = HKDF-SHA256( ikm = x25519 ‖ mlkem, salt = transcript, info = "hush/pq-hybrid/1 session keys", 64 )
   ```

   where `lp(x)` is a two-byte big-endian length followed by `x`. The first 32 bytes encrypt initiator → responder, the last 32 bytes the other direction. The shared secrets are wiped after derivation.

4. **Secure channel.** Every frame is `length[4] ‖ AES-256-GCM(key, nonce = 0x00000000 ‖ counter[8], plaintext)`. Counters start at zero, increase by one per frame and never repeat. A replayed, reordered, dropped or altered frame fails authentication and closes the connection.

The result keeps message content confidential unless TLS, X25519 and ML-KEM-768 are all broken, and authenticates both parties through their pinned identities.

## Frames

All integers are big-endian. UUIDs are 16 bytes.

| Type | Name | Body |
|---|---|---|
| 1 | Text | id, chat, sent-at ms, retention seconds, flags, length[4], UTF-8 text (≤ 8 KiB) |
| 2 | Ack | id, chat, status (0 stored, 1 expired, 2 rejected) |
| 3 | Read | id, chat, read-at ms |
| 4 | ReadAck | id, chat |
| 5 | Kill | request id, chat |
| 6 | KillAck | request id, chat, accepted |
| 7 | Ping | nonce[8] |
| 8 | Pong | nonce[8] |

Flags on Text: bit 0 delete-after-read, bit 1 shared retention, bit 2 read receipt requested.

Unknown types, trailing bytes and out-of-range values are rejected.

## Delivery

Outgoing messages wait in an encrypted outbox until the peer is reachable. A message counts as delivered only when the peer answers **Ack stored**. If the message's retention already expired on arrival, the peer answers **Ack expired** and the sender marks it expired rather than delivered. The receiver records every message id it has accepted, so a resent message is acknowledged but not stored twice.

## Retention

Each conversation has a retention period, from off to 30 days. Messages expire a set time after they were sent, or after they were first read when delete-after-read is on. With **shared retention** both devices apply the same policy; a contact using a modified app can ignore it. **Delete conversation** sends a Kill frame; the peer deletes the conversation and confirms. Deleted conversations are recorded so that late messages for them are rejected.
