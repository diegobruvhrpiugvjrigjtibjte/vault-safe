# Vault Safe: on-disk format (version 1)

[Italiano](FORMATO-CASSAFORTE.md)

Everything lives in the app's `files/safe/` folder, which is excluded from Android's automatic backup and from device-to-device transfer.

```
keyring.json        copies of the master key, one per unlock method
index.bin           list of the items, encrypted
items/<id>.vss      the files (VSSAFE01 format)
thumbs/<id>.vss     JPEG thumbnails (VSSAFE01 format)
```

`<id>` = 16 random bytes in hexadecimal (32 characters).

## Master key and keyring.json

A random 32-byte master key (MK) encrypts everything. `keyring.json` is plain JSON that holds only salts, parameters and ciphertexts:

| Field | Method | How MK is protected |
|---|---|---|
| `pw`  | master password | Argon2id(NFC(password), 16-byte salt, 64 MiB, 3 passes, p=1) → AES-256-GCM |
| `pin` | PIN (4-12 digits) | Argon2id("pin:" + PIN, 32 MiB, 2 passes) → AES-256-GCM, then `nonce‖ct` encrypted again with an Android Keystore AES key (StrongBox when available) |
| `pat` | pattern (dots 0-8, at least 4) | like the PIN, with the "pat:" prefix |
| `bio` | fingerprint or face | AES-256-GCM with a Keystore key usable only after strong biometrics; Android destroys it when a fingerprint is added |

On the computer (Windows, macOS, Linux) the files are the same. What changes is who seals the short codes and the biometrics:

- `pin`, `pat`: the second layer is DPAPI on Windows, a Keychain key on macOS, a system keyring key on Linux (GNOME Keyring or KWallet) instead of the Android Keystore.
- `bio` with `type: "hello"`: a Windows Hello RSA key named `VaultSafe-<safeId>` signs `challenge` (32 random bytes, PKCS#1 v1.5, SHA-256: always the same signature); HKDF-SHA-256(signature, salt = challenge, info = "VSSAFE hello v1") opens the copy.
- `bio` with `type: "touchid"`: `key` is a P-256 key sealed by the Secure Enclave (biometryCurrentSet), `peer` a public key whose private half was thrown away; HKDF-SHA-256(ECDH, salt = safeId, info = "VSSAFE touchid v1") opens the copy.

AAD of every copy: `VSSAFE-WRAP-1:<method>:<safeId>` (copies cannot be swapped between safes).
PIN and pattern: 5 attempts, then the copy is deleted and the password is needed. After 5 failures in a row (any method) the waits grow: 30 s, 1, 2, 4... minutes, at most one hour. Optional: erase after 10 wrong passwords. The last 50 wrong attempts (time and method) stay in `log`.
Changing the password re-encrypts only MK, never the files.

## Derived keys

```
index key   = HKDF-SHA-256(MK, salt = 32 zero bytes, "VSSAFE index key v1")
item key    = HKDF-SHA-256(MK, salt = id (16 B), "VSSAFE item key v1")
thumb key   = HKDF-SHA-256(MK, salt = id (16 B), "VSSAFE thumb key v1")
```

## index.bin

`nonce (12 B) ‖ AES-256-GCM(index key, JSON)`, AAD `VSSAFE-INDEX-1`, written to a temporary file and renamed.
If it is missing or damaged it is rebuilt from the encrypted metadata inside every file.

## VSSAFE01 files

```
 0  "VSSAFE01"           8 bytes
 8  block size           uint32 big endian (262144)
12  nonce prefix         8 random bytes
20  metadata length      uint32 big endian (ciphertext + tag)
24  metadata             AES-256-GCM(JSON), nonce = prefix ‖ FFFFFFFF, AAD = bytes 0..23
..  blocks               AES-256-GCM, nonce = prefix ‖ index (uint32), AAD = bytes 0..23 ‖ index ‖ last (1 byte)
```

Every block is block size + 16 bytes of tag; only the last one can be shorter (even empty). The "last" flag in the AAD stops a file from being truncated at a block boundary. Reading is random access: videos and music are read block by block straight from the encrypted file (MediaDataSource), PDFs are decrypted into an anonymous in-memory file (memfd). Nothing is in clear on the storage, except the copies the person chooses to share or open with another app (`cache/out`, deleted at every lock).

## Backups (.vsafe)

An uncompressed ZIP with `vault-safe-backup.json`, `keyring.json` without the methods bound to one device (PIN, pattern, biometrics, counters), `index.bin`, `items/`, `thumbs/`: the files stay encrypted as they are.
It opens only with the master password the safe had when the backup was made, on any computer or phone.
Restore: on a new phone the backup becomes the safe; on an existing safe the items are encrypted again with its keys (items with an id that is already there are skipped).

## Exchange with the other Vault Semplice apps

- Export as `.vault`: format 4 (VSVLT4PW, Argon2id 64 MiB, standard/high/maximum level) with `VaultCrypto`, the same code as the main Android app: it opens on vaultsemplice.com, in the CLI and in the Windows, macOS, Linux and Android apps. Limit 200 MB (the engine works in memory).
- Encrypt for a public key: post-quantum format 4 (VSVLT4PQ, ML-KEM-1024 + X25519) with `PqCrypto`.
- Open a `.vault`: password formats 4, 3, 2, 1, the old text format, and post-quantum 2/3/4 with the private key. Not Core Lock (it opens in the main app with the recovery document).
