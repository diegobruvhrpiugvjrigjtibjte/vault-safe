<p align="center"><img src="docs/screens/icon.png" width="96" height="96" alt="Vault Safe icon"></p>

<h1 align="center">Vault Safe</h1>

<p align="center">An encrypted safe for Windows, macOS, Linux and Android: photos, videos, documents, music and notes,<br>opened with Windows Hello, Touch ID, fingerprint, PIN, pattern or password.</p>

<p align="center">
  <a href="https://safe.vaultsemplice.com/#download"><b>Download</b></a> ·
  <a href="https://safe.vaultsemplice.com">Website</a> ·
  <a href="README.it.md">Italiano</a> ·
  <a href="FORMAT.md">File format</a>
</p>

Vault Safe is the companion app of [Vault Semplice](https://vaultsemplice.com). Vault Semplice encrypts single files that you send or keep anywhere; Vault Safe keeps your private files together in one place, on your computer or your phone. It uses the same encryption engines (Argon2id, AES-256-GCM, Vault Semplice format 4 and the post-quantum ML-KEM-1024 + X25519 engine) and has no account and no connection to the internet.

<p align="center">
  <img src="docs/screens/welcome.png" width="200" alt="Welcome screen">
  <img src="docs/screens/lock-pin.png" width="200" alt="Lock screen with the PIN pad and the dial">
  <img src="docs/screens/home.png" width="200" alt="The safe with photos, videos, documents and notes">
  <img src="docs/screens/home-dark.png" width="200" alt="The safe in dark theme">
</p>

<p align="center">
  <img src="docs/screens/desktop-home.png" width="410" alt="Vault Safe on a computer">
  <img src="docs/screens/desktop-lock.png" width="410" alt="Lock screen on a computer">
</p>

## Download

| System | File |
|---|---|
| Windows 10 and 11 | [x64](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.1.0-Windows-x64-setup.exe) · [ARM64](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.1.0-Windows-ARM64-setup.exe) |
| macOS 13 or later | [Apple silicon](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.1.0-macOS-Apple-silicon.dmg) · [Intel](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.1.0-macOS-Intel.dmg) |
| Linux (Ubuntu 22.04, Debian 12, Fedora or newer) | [x64](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.1.0-Linux-x64.tar.gz) · [ARM64](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.1.0-Linux-arm64.tar.gz) |
| Android 11 or later | [APK 1.0.4](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.0.4-Android.apk) |

[SHA256SUMS.txt](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/SHA256SUMS.txt) has the checksum of every file. Step by step help, also for the warnings of Windows and macOS: [safe.vaultsemplice.com](https://safe.vaultsemplice.com/#install). On macOS and Linux one command does everything and checks the file:

```
curl -fsSL https://safe.vaultsemplice.com/install.sh | sh
```

## What it does

- **Many ways in.** A master password (at least 10 characters) plus, if you want, Windows Hello, Touch ID, fingerprint or face, a PIN of 4 to 12 digits and a pattern. The password always works and is the way back if the others are turned off.
- **Everything inside.** Photos and videos from the gallery, any file, photos and videos taken from inside the app, files shared from other apps with "Share", encrypted notes. After an import the app offers to delete the originals.
- **On the computer** you drop files and whole folders on the window, open the safe with the keyboard and take photos with the webcam. The originals are deleted only after checking that the encrypted copy is identical.
- **Viewed inside the safe.** Photos with zoom and swipe, videos and music read block by block from the encrypted file, PDFs, text and notes. Nothing is written in clear on the storage while you look at it.
- **Organised.** Categories with counts, favourites, search, sorting, multiple selection, details of every item.
- **Protected against guessing.** After 5 wrong attempts in a row the safe waits 30 s, then 1, 2, 4 minutes and so on up to one hour. PIN and pattern allow 5 attempts, then only the password opens the safe. A log shows the wrong attempts when you get back in. Optionally, the safe is erased after 10 wrong passwords.
- **Locks itself.** At once, after 30 s, 1 or 5 minutes in the background, and when the screen turns off. On Android and Windows screenshots are blocked. On the computer: after the time you choose, when the screen locks and when it sleeps.
- **Backups.** A `.vsafe` file keeps everything encrypted as it is; it opens with the master password on any computer or phone, as a new safe or merged into an existing one. It is also how you move from one to the other: there is no automatic sync.
- **Works with Vault Semplice.** Export any item as a `.vault` file protected by a password (format 4) or encrypted for someone's public key (post-quantum). Open `.vault` files made by the other Vault Semplice apps: web, Windows, macOS, Linux, Android and the CLI.
- **English and Italian**, light and dark theme.
- **Snow on the buttons** from 1 December to 8 January, with a switch in Settings → Appearance. The PIN keys never lose their snow when pressed, because clean keys would show which digits you use, and it never falls over a photo or a video.

<p align="center">
  <img src="docs/screens/quick-unlock.png" width="200" alt="Choosing the quick unlock methods">
  <img src="docs/screens/lock-pattern-it.png" width="200" alt="Pattern lock, in Italian">
  <img src="docs/screens/photo.png" width="200" alt="Photo viewer">
  <img src="docs/screens/settings.png" width="200" alt="Settings">
</p>

## How the encryption works

A random 256-bit master key encrypts everything. It is never stored in clear: `keyring.json` keeps one encrypted copy of it per unlock method.

| Method | How the master key is protected |
|---|---|
| Password | Argon2id (64 MiB, 3 passes) → AES-256-GCM |
| PIN, pattern | Argon2id (32 MiB, 2 passes) → AES-256-GCM, then sealed again with an Android Keystore key of this phone (StrongBox when available) |
| Fingerprint or face (Android) | AES-256-GCM with an Android Keystore key usable only after strong biometrics; Android destroys it when a new fingerprint is enrolled |

On the computer the PIN and pattern copies are sealed by Windows (DPAPI), the macOS Keychain or the Linux keyring; without a keyring they are not offered. Biometrics release a key, not a yes or no:

| Biometrics | How the master key is protected |
|---|---|
| Windows Hello | an RSA key kept by Windows, in the TPM when there is one, signs a fixed random challenge after your face, finger or Windows PIN; HKDF-SHA-256 of the signature → AES-256-GCM |
| Touch ID | a P-256 key of the Secure Enclave, usable only with the fingerprints enrolled at that moment; ECDH + HKDF-SHA-256 → AES-256-GCM |

No Mac has Face ID, and the Linux app has no biometrics.

Every file gets its own key (HKDF-SHA-256 from the master key) and is encrypted with AES-256-GCM in 256 KB blocks, so videos can be played and PDFs opened without decrypting the whole file. Names, types and dates are encrypted too. Changing the password re-encrypts only the master key, not the files. The full layout is in [FORMAT.md](FORMAT.md).

## Install on Android

1. Download [VaultSafe-1.0.4-Android.apk](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.0.4-Android.apk) on the phone.
2. Open it and allow installs from this source when Android asks.
3. Open Vault Safe, choose a master password and, if you want, fingerprint, PIN or pattern.

Version 1.0.4 installs over 1.0.0, 1.0.2 and 1.0.3 and keeps your safe. Make a `.vsafe` backup first anyway.

Android 11 or newer. The app shows no permission requests: it uses only biometrics and vibration.

Check the download: the SHA-256 of the APK is in [SHA256SUMS.txt](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/SHA256SUMS.txt). The SHA-256 of the signing certificate is
`e6:2e:a1:6f:31:87:ad:de:de:c3:5a:49:70:01:d7:12:05:ad:88:8b:a8:c7:33:d6:ac:37:15:6a:d4:5c:4e:12`.

## Limits

- **If you forget the master password and the other methods are off, the files cannot be recovered.** There is no account and no reset. Keep a `.vsafe` backup and remember its password.
- PIN and pattern are bound to this phone and are short by nature: the Keystore and the attempt limits protect them; the password is what protects the backups.
- On a computer, programs that run with your account can ask the system for the key that seals PIN and pattern, and then try the combinations: for the most sensitive files use only the password or the biometrics. Deleted originals can sometimes be recovered from the disk: turn on BitLocker or FileVault too.
- While the safe is open, what is on the screen can be seen by whoever holds the phone, and by malware with accessibility access.
- Files you export, share or open with another app leave the safe as copies; the app deletes its temporary copies when it locks, not the ones other apps make.
- `.vault` exports are made in memory and are limited to 200 MB per file.
- The computer apps are built and used from start to finish by automated tests on Windows, macOS and Linux ([desktop workflow](.github/workflows/desktop.yml)). The real windows of Windows Hello and Touch ID and the webcam cannot be tried there. They have no paid certificate from Microsoft or Apple, so the system asks for a confirmation the first time.
- Android 1.0.4 has automated tests (encryption, file format, interface flow) but has been tried on few real phones so far.

## Build

Computer apps (Node.js 22 or later; Windows also needs the C++ Build Tools and .NET SDK, macOS the Xcode tools):

```
cd desktop
npm ci
npm test                 # encryption, safe, backups
npm run selftest         # uses the real window with a throwaway safe
npm run build && node package.mjs   # the files to download, for the system it runs on
```

Android:

```
# tests (core + interface with Robolectric) and APKs
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```

Java 17 and the Android SDK (compileSdk 36). Without a release key file the release APK is signed with the debug key; `app/build.gradle.kts` explains how to point it to your own key.

The package name is `come.VaultSafe` for Google Play; the APK published here keeps `com.vaultsemplice.safe`, the name of version 1.0.0, so it installs as an update: add `-PgithubApk` to the command. Android treats the two as different apps: to move from one to the other, make a `.vsafe` backup and restore it.

| File | What it does |
|---|---|
| `Keyring.java` | copies of the master key for each method, attempts, waits |
| `SafeFile.java` | VSSAFE01 block format, random-access reading |
| `SafeStore.java` | the safe on disk: encrypted index, items, thumbnails |
| `SafeBackup.java` | `.vsafe` backups, restore, `.vault` export and import |
| `VaultKdf`, `Sealed`, `VaultCrypto`, `PqCrypto`, `Js` | the Vault Semplice engine, same code as the main Android app |
| `Device.java` | Android Keystore keys and the biometric prompt |
| `MainActivity`, `Home`, `Viewer`, `Settings` | screens |
| `DialView`, `PatternView`, `ZoomImageView` | the dial, the pattern, the photo viewer |

| `desktop/src/core` | the same safe, keyring and backups for the computer |
| `desktop/src/main` | the app: locking, import, export, biometrics; one channel to the window, every connection refused |
| `desktop/src/ui` | the window |
| `desktop/native` | Windows Hello (C++) and Touch ID (Swift) |

## License

Copyright 2026 Diego Lacarbonara. The code is public so that anyone can check what Vault Safe does, but it is not open source: it is released under the [PolyForm Noncommercial License 1.0.0](LICENSE), like Vault Semplice, with [additional permissions](PERMISSIONS.md). The official app is free for everyone, also for work; anyone may read and test the code; the file format descriptions are also under CC BY 4.0. Putting the code in a product or service that makes money needs a [commercial license](COMMERCIAL.md). Version 1.0.3 and earlier were released under the GNU AGPL v3 and keep that license. The versions released under the AGPL or MIT get no support: help, fixes and security updates cover only the current version. Indicative prices of the commercial license: [vaultsemplice.com/license](https://vaultsemplice.com/license#prices).

Security reports: see [SECURITY.md](SECURITY.md). By sending a contribution you agree that Diego Lacarbonara may distribute it under the license of this repository and under commercial licenses.
