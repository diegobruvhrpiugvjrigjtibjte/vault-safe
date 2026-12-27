# Security

## Reporting a problem

Write to **info@vaultsemplice.com** with the subject "Security - Vault Safe". Please do not open a public issue.

Useful things to include: what an attacker could do, the steps or a small program that shows it, the app version and the system (phone model and Android version, or Windows, macOS or Linux version). Do not send real files or passwords: create a test safe instead.

## In scope

- the master key and its copies (`Keyring.java`, `Device.java`)
- the VSSAFE01 file format and the encrypted index (`SafeFile.java`, `SafeStore.java`)
- `.vsafe` backups and `.vault` import and export (`SafeBackup.java`)
- the computer app: `desktop/src/core`, `desktop/src/main`, `desktop/native`
- plaintext left on the storage, lock and attempt limits

## Known limits

They are listed in the [README](README.md#limits).
