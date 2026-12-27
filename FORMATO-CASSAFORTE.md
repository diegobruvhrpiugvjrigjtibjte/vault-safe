# Vault Safe: formato su disco (versione 1)

[English](FORMAT.md)

Tutto sta in `files/safe/` dell'app (escluso dal backup automatico di Android e dal trasferimento fra dispositivi).

```
keyring.json        copie della chiave principale, una per metodo di sblocco
index.bin           elenco degli elementi, cifrato
items/<id>.vss      i file (formato VSSAFE01)
thumbs/<id>.vss     le anteprime JPEG (formato VSSAFE01)
```

`<id>` = 16 byte casuali in esadecimale (32 caratteri).

## Chiave principale e keyring.json

Una chiave principale casuale di 32 byte (MK) cifra tutto. `keyring.json` è JSON in chiaro che contiene solo
sali, parametri e testi cifrati:

| Campo | Metodo | Come è protetta MK |
|---|---|---|
| `pw`  | password principale | Argon2id(NFC(password), sale 16 B, 64 MiB, 3 passaggi, p=1) → AES-256-GCM |
| `pin` | PIN (4-12 cifre) | Argon2id("pin:" + PIN, 32 MiB, 2 passaggi) → AES-256-GCM, poi `nonce‖ct` cifrati di nuovo con una chiave AES del Keystore Android (StrongBox se c'è) |
| `pat` | sequenza (punti 0-8, almeno 4) | come il PIN, con il prefisso "pat:" |
| `bio` | impronta o volto | AES-256-GCM con una chiave del Keystore utilizzabile solo dopo una biometria forte; Android la distrugge se si aggiunge un'impronta |

Sul computer (Windows, macOS, Linux) i file sono gli stessi. Cambia chi sigilla i codici corti e la biometria:

- `pin`, `pat`: il secondo strato è DPAPI su Windows, una chiave del Portachiavi su macOS, una del portachiavi di sistema su Linux (GNOME Keyring o KWallet) al posto del Keystore Android.
- `bio` con `type: "hello"`: una chiave RSA di Windows Hello di nome `VaultSafe-<safeId>` firma `challenge` (32 byte casuali, PKCS#1 v1.5, SHA-256: la firma è sempre la stessa); HKDF-SHA-256(firma, sale = challenge, info = "VSSAFE hello v1") apre la copia.
- `bio` con `type: "touchid"`: `key` è una chiave P-256 sigillata dal Secure Enclave (biometryCurrentSet), `peer` una chiave pubblica la cui metà privata è stata buttata; HKDF-SHA-256(ECDH, sale = safeId, info = "VSSAFE touchid v1") apre la copia.

AAD di ogni copia: `VSSAFE-WRAP-1:<metodo>:<safeId>` (le copie non si possono scambiare fra cassaforti).
PIN e sequenza: 5 tentativi, poi la copia viene cancellata e serve la password. Dopo 5 errori di fila (qualsiasi
metodo) attese crescenti: 30 s, 1, 2, 4... minuti, al massimo un'ora. Facoltativo: cancellazione dopo 10 password
sbagliate. Gli ultimi 50 tentativi sbagliati (ora e metodo) restano in `log`.
Cambiare la password cifra di nuovo solo MK, mai i file.

## Chiavi derivate

```
chiave indice     = HKDF-SHA-256(MK, sale = 32 zeri, "VSSAFE index key v1")
chiave elemento   = HKDF-SHA-256(MK, sale = id (16 B), "VSSAFE item key v1")
chiave anteprima  = HKDF-SHA-256(MK, sale = id (16 B), "VSSAFE thumb key v1")
```

## index.bin

`nonce (12 B) ‖ AES-256-GCM(chiave indice, JSON)`, AAD `VSSAFE-INDEX-1`, scritto con file temporaneo + rinomina.
Se manca o è danneggiato si ricostruisce leggendo i metadati cifrati dentro ogni file.

## File VSSAFE01

```
 0  "VSSAFE01"           8 byte
 8  dimensione blocco    uint32 big endian (262144)
12  prefisso nonce       8 byte casuali
20  lunghezza metadati   uint32 big endian (testo cifrato + tag)
24  metadati             AES-256-GCM(JSON), nonce = prefisso ‖ FFFFFFFF, AAD = byte 0..23
..  blocchi              AES-256-GCM, nonce = prefisso ‖ indice (uint32), AAD = byte 0..23 ‖ indice ‖ ultimo (1 byte)
```

Ogni blocco è grande quanto la dimensione blocco + 16 byte di tag; solo l'ultimo può essere più corto (anche
vuoto). Il flag "ultimo" nell'AAD impedisce di troncare il file al confine di un blocco. La lettura è ad accesso
casuale: video e musica vengono letti blocco per blocco direttamente dal file cifrato (MediaDataSource), i PDF
vengono decifrati in un file anonimo in memoria (memfd). Niente in chiaro sul disco, tranne le copie che la persona
sceglie di condividere o aprire con un'altra app (`cache/out`, cancellate a ogni blocco).

## Backup (.vsafe)

ZIP (senza compressione) con `vault-safe-backup.json`, `keyring.json` senza i metodi legati al telefono
(PIN, sequenza, impronta, contatori), `index.bin`, `items/`, `thumbs/`: i file restano cifrati come sono.
Si apre solo con la password principale che la cassaforte aveva al momento del backup, su qualsiasi telefono.
Ripristino: su un telefono nuovo il backup diventa la cassaforte; su una cassaforte esistente gli elementi vengono
cifrati di nuovo con le sue chiavi (quelli già presenti con lo stesso id vengono saltati).

## Scambio con le altre app Vault Semplice

- Esporta come `.vault`: formato 4 (VSVLT4PW, Argon2id 64 MiB, livello standard/alta/massima) con
  `VaultCrypto` copiato dall'app Android principale: si apre su vaultsemplice.com, nella CLI e nelle app
  Windows, macOS, Linux e Android. Limite 200 MB (il motore lavora in memoria).
- Cifra per una chiave pubblica: formato 4 post-quantum (VSVLT4PQ, ML-KEM-1024 + X25519) con `PqCrypto`.
- Apri un `.vault`: formati con password 4, 3, 2, 1, testo vecchio, e post-quantum 2/3/4 con la chiave privata.
  Core Lock no (si apre nell'app principale con il documento di recupero).
