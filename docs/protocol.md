# How the two apps talk

The phone listens on port 47811 and the Mac dials it. There is one connection, and it stays open.

## Security

Both sides make a P-256 key and a self-signed certificate on first run. The connection is TLS 1.3, and both show their certificate. The fingerprint is the SHA-256 of the certificate.

- Paired: each side only accepts the fingerprint it remembers. The phone checks it inside the handshake, so nobody else can send it anything.
- Not paired: the phone accepts a stranger only while its pairing screen is open, and then only for the messages `H`, `P`, `Q` and `K`.

## Messages

One type byte, a length of four bytes (big endian, at most 1 MiB), and the body. The body is JSON, except for `D`, `P` and `Q`.

| | From | What | Body |
| --- | --- | --- | --- |
| `H` | both | Hello, always first | `version`, `name` |
| `P` `Q` | Mac, phone | Are you there, and the same bytes back | anything |
| `K` | both | Pairing | see below |
| `T` | both | Text or a link | `id`, `kind` (text, link), `text` |
| `O` | both | Offers files | `id`, `kind` (files, folder, image), `name`, `count`, `size` in bytes |
| `G` | both | Go, send it | `id` |
| `N` | both | No | `id`, `why` |
| `F` | both | A file starts | `path` with `/`, `size`. Or `path` and `folder: true` for an empty folder |
| `D` | both | Its bytes | raw |
| `E` | both | The file ends | nothing |
| `Z` | both | Everything was sent | `id` |
| `A` | both | It arrived and is saved | `id` |
| `X` | both | Stop this one | `id`, `why` |

`why` is `space`, `cancelled`, `gone` or `failed`.

- One thing with files is on its way at a time in each direction. Text may come in between.
- The sender keeps an item until `A`. When the connection breaks before that, it sends the item again with the same `id`. The receiver answers an `id` it already has with `A` and does nothing else.
- All paths of a folder start with its name. A path with `..`, an empty part or a leading `/` is refused.
- The Mac sends `P` every 5 seconds. Whoever hears nothing at all for 15 seconds hangs up.

## Pairing

The Mac shows a QR code and four digits. Both work once and for two minutes at most.

**QR code.** It says `pass:1:` and a random secret of 16 bytes in base64url. After `H`:

1. Phone: `K` with `qr`, the HMAC-SHA256 with the secret of `pass-qr|phone|<Mac's fingerprint>|<phone's fingerprint>`.
2. Mac: the same with `mac` in place of `phone`, if the phone's was right. Otherwise `no`.
3. Phone: `saved`.

**Four digits.** Two devices that only share four digits cannot prove them at once, because a stranger could try all 10,000 on its own computer afterwards. So they are proven one by one, like the passkey of Bluetooth. For each digit:

1. Phone: `commit`, the HMAC-SHA256 with a new random nonce of `pass-code|phone|<place>|<digit>|<Mac's fingerprint>|<phone's fingerprint>`.
2. Mac: its own `commit`, with `mac` and its own nonce.
3. Phone: `nonce`. The Mac checks it, and says `no` if the digit was wrong.
4. Mac: `nonce`. The phone checks it the same way.

After the last one the phone says `saved`. Somebody in between has other certificates and must guess each digit before seeing it, which works once in 10,000 times. A try that fails ends the connection and makes the Mac show a new code. The phone takes no code twice and stops after three wrong ones.
