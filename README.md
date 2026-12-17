# Vault Safe (cassaforte per Android)

App separata da Vault Semplice: una cassaforte sul telefono per foto, video, documenti, musica e note,
cifrati con gli stessi motori (Argon2id, AES-256-GCM, formato 4, ML-KEM-1024 + X25519).
Si parte in inglese, l'italiano si sceglie in alto (EN | IT) o dalle impostazioni. Nessun account, nessun
permesso Internet. Formato dei file: `FORMATO-CASSAFORTE.md`.

- Pacchetto `com.vaultsemplice.safe`, versione 1.0.0 (versionCode 1), Android 11+ (minSdk 30), targetSdk 35.
- Sblocco: password principale, PIN, sequenza, impronta o volto (biometria forte, Keystore).
- Importa da galleria, file, fotocamera, "Condividi" di altre app; può eliminare gli originali.
- Visori interni: foto (zoom, scorrimento), video e musica (letti a blocchi dal file cifrato), PDF, testo.
- Note cifrate, preferiti, categorie, ricerca, ordinamento, selezione multipla.
- Esporta copia, condividi, apri con un'altra app (copia temporanea), esporta `.vault` con password o per
  chiave pubblica, apri `.vault` delle altre app.
- Backup `.vsafe` cifrato e ripristino (anche su un telefono nuovo).
- Blocco automatico (subito / 30 s / 1 / 5 min), blocco a schermo spento, screenshot bloccati, attese
  crescenti dopo gli errori, registro dei tentativi sbagliati, cancellazione facoltativa dopo 10 password sbagliate.

## Comandi

```
# prove (nucleo + interfaccia con Robolectric, schermate in app/build/screens) e APK
JAVA_HOME="C:\Program Files\Android\Android Studio\jbr" ./gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease

# apre con il motore del sito i .vault esportati dalle prove (serve la cartella del sito accanto)
node scripts/interop.mjs
```

L'APK di release per ora è firmato con la chiave di debug: per pubblicarlo serve una chiave nuova, solo di questa app.

## Struttura

| File | Cosa fa |
|---|---|
| `Keyring.java` | copie della chiave principale per ogni metodo, tentativi, attese |
| `SafeFile.java` | formato a blocchi VSSAFE01, lettura ad accesso casuale |
| `SafeStore.java` | cassaforte su disco: indice cifrato, elementi, anteprime |
| `SafeBackup.java` | backup .vsafe, ripristino, esportazione/apertura .vault |
| `VaultKdf/Sealed/VaultCrypto/PqCrypto/Js/VaultException.java` | motore copiato da `android-app` (solo il pacchetto cambia) |
| `Device.java` | chiavi del Keystore Android e richiesta biometrica |
| `MainActivity.java` | benvenuto, password, sblocco rapido, schermata di blocco, finestre comuni |
| `Home.java`, `Viewer.java`, `Settings.java` | griglia, visori, impostazioni |
| `DialView`, `PatternView`, `ZoomImageView` | quadrante animato, sequenza, foto con zoom |
| `Media.java`, `Thumbs.java`, `OutProvider.java` | importazione e anteprime, cache in memoria, copie temporanee |
