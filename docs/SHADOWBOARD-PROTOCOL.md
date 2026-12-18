# Shadowboard protocol

Protocol version 6, introduced in Shadowboard 1.0.

## Invitation

The host creates a fresh transient I2P destination for each invitation and encodes:

```
shadowboard://invite/v6/<base64url(56 bytes)>

  SHA-256 of the host destination   32
  one-time token                    16   random, 128 bits
  minutes                            2   0 = untimed
  increment seconds                  1
  host plays white                   1   0 or 1
  expiry                             4   Unix seconds, 0 = until cancelled
```

The guest connects to the destination hash, so it reaches the host that created the invitation and no one else. The host admits only a guest presenting the token, compared in constant time. An invitation admits one guest; anyone who sees it before that guest joins can take the seat, so share it privately.

## Handshake

Lines are ASCII, terminated by `\n`, at most 8192 bytes.

```
guest → host   JOIN 6 <token>
host → guest   SETTINGS 6 <minutes> <increment> <W|B>     or   UNAVAILABLE 6 EXPIRED
guest → host   READY 6
host → guest   START 6
```

The guest checks that SETTINGS repeats the invitation exactly. Each step has a 30-second deadline.

## Match

| Line | Meaning |
|---|---|
| `MOVE <ply> <hash> <uci> <clock-ms>` | Plays a move. `ply` and `hash` describe the position before the move; `clock-ms` is the mover's remaining time after the increment. |
| `RESIGN` | The sender resigns. |
| `DRAW_OFFER`, `DRAW_ACCEPT`, `DRAW_DECLINE` | Draw by agreement. |
| `CLAIM_DRAW <ply> <hash>` | Threefold repetition or the fifty-move rule. |
| `FLAG <ply> <hash>` | The sender's own clock ran out. |
| `CLAIM_TIME <ply> <hash>` | The sender believes the opponent's clock ran out. |
| `REMATCH`, `REMATCH_ACCEPT`, `REMATCH_DECLINE` | A new game with colours swapped. |
| `PING <n>`, `PONG <n>` | Keepalive every 20 seconds; the link is closed after 75 seconds of silence. |
| `BYE` | The sender leaves. |

Both devices validate every move against the full rules, including castling rights, en passant, promotion and repetition. A move that is illegal, out of turn, for the wrong position or with an implausible clock value ends the match. A reported clock may not exceed the player's previous time plus the increment, so neither side can add time for itself. Each device also runs both clocks locally and enforces time-outs on its own.

Flagging follows FIDE rules: a player whose opponent cannot possibly checkmate draws instead of losing on time.

## Transport

Moves travel over an I2P streaming connection, which I2P encrypts end to end. Each invitation uses a new destination that publishes hybrid ML-KEM-768 + X25519 encryption keys when the router supports them. No identity persists between matches.
