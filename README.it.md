<p align="center"><img src="docs/screens/icon.png" width="96" height="96" alt="Icona di Vault Safe"></p>

<h1 align="center">Vault Safe</h1>

<p align="center">Una cassaforte cifrata per Windows, macOS, Linux e Android: foto, video, documenti, musica e note,<br>da aprire con Windows Hello, Touch ID, impronta, PIN, sequenza o password.</p>

<p align="center">
  <a href="https://safe.vaultsemplice.com/?lang=it#download"><b>Scarica</b></a> ·
  <a href="https://safe.vaultsemplice.com/?lang=it">Sito</a> ·
  <a href="README.md">English</a> ·
  <a href="FORMATO-CASSAFORTE.md">Formato dei file</a>
</p>

Vault Safe è l'app sorella di [Vault Semplice](https://vaultsemplice.com). Vault Semplice cifra singoli file da mandare o tenere ovunque; Vault Safe tiene i tuoi file privati tutti insieme, in un solo posto, sul computer o sul telefono. Usa gli stessi motori di cifratura (Argon2id, AES-256-GCM, formato 4 di Vault Semplice e il motore post-quantum ML-KEM-1024 + X25519) e non ha account né collegamenti a internet. L'app parte in inglese; l'italiano si sceglie dalla prima schermata o dalle impostazioni.

<p align="center">
  <img src="docs/screens/welcome.png" width="200" alt="Schermata di benvenuto">
  <img src="docs/screens/lock-pin.png" width="200" alt="Schermata di blocco con il PIN e il quadrante">
  <img src="docs/screens/home.png" width="200" alt="La cassaforte con foto, video, documenti e note">
  <img src="docs/screens/home-dark.png" width="200" alt="La cassaforte con il tema scuro">
</p>

<p align="center">
  <img src="docs/screens/desktop-home-it.png" width="410" alt="Vault Safe sul computer">
  <img src="docs/screens/desktop-lock.png" width="410" alt="Schermata di blocco sul computer">
</p>

## Download

| Sistema | File |
|---|---|
| Windows 10 e 11 | [x64](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.1.0-Windows-x64-setup.exe) · [ARM64](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.1.0-Windows-ARM64-setup.exe) |
| macOS 13 o successivo | [Apple silicon](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.1.0-macOS-Apple-silicon.dmg) · [Intel](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.1.0-macOS-Intel.dmg) |
| Linux (Ubuntu 22.04, Debian 12, Fedora o più recenti) | [x64](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.1.0-Linux-x64.tar.gz) · [ARM64](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.1.0-Linux-arm64.tar.gz) |
| Android 11 o successivo | [APK 1.0.4](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.0.4-Android.apk) |

[SHA256SUMS.txt](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/SHA256SUMS.txt) contiene l'impronta di ogni file. Guida passo per passo, anche per gli avvisi di Windows e macOS: [safe.vaultsemplice.com](https://safe.vaultsemplice.com/?lang=it#install). Su macOS e Linux un solo comando fa tutto e controlla il file:

```
curl -fsSL https://safe.vaultsemplice.com/install.sh | sh
```

## Cosa fa

- **Tanti modi per entrare.** Una password principale (almeno 10 caratteri) e, se vuoi, Windows Hello, Touch ID, impronta o volto, un PIN da 4 a 12 cifre e una sequenza. La password funziona sempre ed è la strada per rientrare se gli altri metodi sono spenti.
- **Ci metti tutto.** Foto e video dalla galleria, qualsiasi file, foto e video scattati dall'app, file condivisi da altre app con "Condividi", note cifrate. Dopo l'importazione l'app propone di cancellare gli originali.
- **Sul computer** trascini file e intere cartelle nella finestra, apri la cassaforte dalla tastiera e fai foto con la webcam. Gli originali si cancellano solo dopo aver controllato che la copia cifrata sia identica.
- **Si guarda dentro la cassaforte.** Foto con zoom e scorrimento, video e musica letti a blocchi dal file cifrato, PDF, testi e note. Mentre guardi non viene scritto niente in chiaro nella memoria.
- **In ordine.** Categorie con il conteggio, preferiti, ricerca, ordinamento, selezione multipla, dettagli di ogni elemento.
- **Contro chi prova a indovinare.** Dopo 5 tentativi sbagliati di fila la cassaforte aspetta 30 s, poi 1, 2, 4 minuti e così via fino a un'ora. PIN e sequenza hanno 5 tentativi, poi apre solo la password. Un registro mostra i tentativi sbagliati quando rientri. Se vuoi, la cassaforte si cancella dopo 10 password sbagliate.
- **Si chiude da sola.** Subito, dopo 30 s, 1 o 5 minuti in sottofondo, e quando si spegne lo schermo. Su Android e Windows gli screenshot sono bloccati. Sul computer: dopo il tempo che scegli, quando si blocca lo schermo e quando va in sospensione.
- **Backup.** Un file `.vsafe` tiene tutto cifrato com'è; si apre con la password principale su qualsiasi computer o telefono, come cassaforte nuova o unito a una esistente. È anche il modo per passare dall'uno all'altro: non c'è una sincronizzazione automatica.
- **Va d'accordo con Vault Semplice.** Esporta qualsiasi elemento come file `.vault` protetto da password (formato 4) o cifrato per la chiave pubblica di qualcuno (post-quantum). Apre i `.vault` creati dalle altre app Vault Semplice: sito, Windows, macOS, Linux, Android e CLI.
- **Inglese e italiano**, tema chiaro e scuro.
- **Neve sui tasti** dal 1º dicembre all'8 gennaio, con l'interruttore in Impostazioni → Aspetto. I tasti del PIN non perdono mai la neve quando li premi, perché i tasti puliti farebbero vedere quali cifre usi, e non cade mai sopra una foto o un video.

<p align="center">
  <img src="docs/screens/quick-unlock.png" width="200" alt="Scelta dei metodi di sblocco rapido">
  <img src="docs/screens/lock-pattern-it.png" width="200" alt="Blocco con la sequenza">
  <img src="docs/screens/photo.png" width="200" alt="Visore delle foto">
  <img src="docs/screens/settings.png" width="200" alt="Impostazioni">
</p>

## Come funziona la cifratura

Una chiave principale casuale da 256 bit cifra tutto. Non è mai salvata in chiaro: `keyring.json` ne tiene una copia cifrata per ogni metodo di sblocco.

| Metodo | Come è protetta la chiave principale |
|---|---|
| Password | Argon2id (64 MiB, 3 passaggi) → AES-256-GCM |
| PIN, sequenza | Argon2id (32 MiB, 2 passaggi) → AES-256-GCM, poi sigillata di nuovo con una chiave del Keystore Android di questo telefono (StrongBox se c'è) |
| Impronta o volto (Android) | AES-256-GCM con una chiave del Keystore usabile solo dopo una biometria forte; Android la distrugge se si aggiunge un'impronta |

Sul computer le copie legate a PIN e sequenza sono sigillate da Windows (DPAPI), dal Portachiavi di macOS o da quello di Linux; senza portachiavi non vengono proposte. La biometria rilascia una chiave, non un semplice sì o no:

| Biometria | Come è protetta la chiave principale |
|---|---|
| Windows Hello | una chiave RSA custodita da Windows, nel TPM quando c'è, firma una sfida casuale fissa dopo il volto, il dito o il PIN di Windows; HKDF-SHA-256 della firma → AES-256-GCM |
| Touch ID | una chiave P-256 del Secure Enclave, usabile solo con le impronte registrate in quel momento; ECDH + HKDF-SHA-256 → AES-256-GCM |

Nessun Mac ha Face ID, e l'app per Linux non ha la biometria.

Ogni file ha la sua chiave (HKDF-SHA-256 dalla chiave principale) ed è cifrato con AES-256-GCM a blocchi da 256 KB: i video si guardano e i PDF si aprono senza decifrare tutto il file. Anche nomi, tipi e date sono cifrati. Cambiare la password cifra di nuovo solo la chiave principale, non i file. Tutti i dettagli in [FORMATO-CASSAFORTE.md](FORMATO-CASSAFORTE.md).

## Installazione su Android

1. Scarica [VaultSafe-1.0.4-Android.apk](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/VaultSafe-1.0.4-Android.apk) sul telefono.
2. Aprilo e consenti l'installazione da questa origine quando Android lo chiede.
3. Apri Vault Safe, scegli una password principale e, se vuoi, impronta, PIN o sequenza.

La 1.0.4 si installa sopra la 1.0.0, la 1.0.2 e la 1.0.3 e conserva la tua cassaforte. Fai comunque prima un backup `.vsafe`.

Serve Android 11 o più recente. L'app non mostra richieste di permessi: usa solo biometria e vibrazione.

Controlla il file: lo SHA-256 dell'APK è in [SHA256SUMS.txt](https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe/releases/download/v1.1.0/SHA256SUMS.txt). Lo SHA-256 del certificato di firma è
`e6:2e:a1:6f:31:87:ad:de:de:c3:5a:49:70:01:d7:12:05:ad:88:8b:a8:c7:33:d6:ac:37:15:6a:d4:5c:4e:12`.

## Limiti

- **Se dimentichi la password principale e gli altri metodi sono spenti, i file non si recuperano.** Non c'è un account né un ripristino. Tieni un backup `.vsafe` e ricorda la sua password.
- PIN e sequenza sono legati a questo telefono e per natura sono corti: li proteggono il Keystore e il limite di tentativi; i backup li protegge la password.
- Su un computer, i programmi avviati con il tuo account possono chiedere al sistema la chiave che sigilla PIN e sequenza e poi provare le combinazioni: per i file più delicati usa solo la password o la biometria. Gli originali cancellati a volte si recuperano dal disco: attiva anche BitLocker o FileVault.
- Mentre la cassaforte è aperta, quello che c'è sullo schermo lo vede chi ha in mano il telefono, e un malware con accesso all'accessibilità.
- I file che esporti, condividi o apri con un'altra app escono dalla cassaforte come copie; l'app cancella le sue copie temporanee quando si chiude, non quelle fatte dalle altre app.
- Le esportazioni `.vault` si fanno in memoria e arrivano al massimo a 200 MB per file.
- Le app per computer sono costruite e usate dall'inizio alla fine da prove automatiche su Windows, macOS e Linux ([workflow desktop](.github/workflows/desktop.yml)). Le finestre vere di Windows Hello e Touch ID e la webcam lì non si possono provare. Non hanno un certificato a pagamento di Microsoft o Apple, quindi il sistema chiede una conferma la prima volta.
- La versione Android 1.0.4 ha prove automatiche (cifratura, formato dei file, percorso dell'interfaccia) ma finora è stata provata su pochi telefoni veri.

## Compilazione

App per computer (Node.js 22 o successivo; su Windows anche i C++ Build Tools e il .NET SDK, su macOS gli strumenti di Xcode):

```
cd desktop
npm ci
npm test                 # cifratura, cassaforte, backup
npm run selftest         # usa la finestra vera con una cassaforte usa e getta
npm run build && node package.mjs   # i file da scaricare, per il sistema su cui gira
```

Android:

```
# prove (nucleo + interfaccia con Robolectric) e APK
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```

Servono Java 17 e l'SDK Android (compileSdk 36). Senza un file con la chiave di pubblicazione, l'APK di release è firmato con la chiave di debug; `app/build.gradle.kts` spiega come indicare la tua chiave.

Il nome del pacchetto è `come.VaultSafe` per Google Play; l'APK pubblicato qui tiene `com.vaultsemplice.safe`, il nome della versione 1.0.0, così si installa come aggiornamento: aggiungi `-PgithubApk` al comando. Per Android sono due app diverse: per passare dall'una all'altra fai un backup `.vsafe` e ripristinalo.

## Licenza

Copyright 2026 Diego Lacarbonara. Il codice è pubblico perché chiunque possa controllare cosa fa Vault Safe, ma non è open source: è distribuito con la [licenza PolyForm Noncommercial 1.0.0](LICENSE), come Vault Semplice, con [permessi aggiuntivi](PERMISSIONS.md). L'app ufficiale è gratis per tutti, anche per lavoro; chiunque può leggere e provare il codice; le descrizioni del formato dei file valgono anche con CC BY 4.0. Mettere il codice in un prodotto o servizio che fa guadagnare richiede una [licenza commerciale](COMMERCIAL.md). La versione 1.0.3 e le precedenti sono state rilasciate con la GNU AGPL v3 e la mantengono. Le versioni rilasciate con la AGPL o la MIT non hanno assistenza: aiuto, correzioni e aggiornamenti di sicurezza riguardano solo la versione attuale. Prezzi indicativi della licenza commerciale: [vaultsemplice.com/license](https://vaultsemplice.com/license#prices).

Segnalazioni di sicurezza: vedi [SECURITY.md](SECURITY.md). Inviando un contributo accetti che Diego Lacarbonara possa distribuirlo con la licenza di questo repository e con licenze commerciali.
