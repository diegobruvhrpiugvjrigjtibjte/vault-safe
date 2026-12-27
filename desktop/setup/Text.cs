using System.Collections.Generic;

namespace VaultSafe.Setup
{
    /// <summary>Testi dell'installatore: inglese di partenza, italiano con il selettore in alto (o con /it).</summary>
    public static class Text
    {
        public static bool It = false;

        public static string T(string key, params object[] a)
        {
            if (!Map.TryGetValue(key, out var v)) return key;
            var s = It ? v.it : v.en;
            return a.Length > 0 ? string.Format(s, a) : s;
        }

        static readonly Dictionary<string, (string en, string it)> Map = new Dictionary<string, (string, string)>
        {
            ["app.desc"] = ("An encrypted safe for photos, videos, documents and notes", "Una cassaforte cifrata per foto, video, documenti e note"),
            ["side.tag"] = ("An encrypted safe on your PC, without account and without internet.", "Una cassaforte cifrata sul tuo PC, senza account e senza internet."),
            ["side.s1"] = ("Options", "Opzioni"), ["side.s2"] = ("Installation", "Installazione"), ["side.s3"] = ("Done", "Fatto"),
            ["side.u1"] = ("Confirm", "Conferma"), ["side.u2"] = ("Removal", "Rimozione"),
            ["side.free"] = ("Free for everyone · public source code", "Gratis per tutti · codice sorgente pubblico"),

            ["w.title"] = ("Install Vault Safe", "Installa Vault Safe"),
            ["w.title.up"] = ("Update Vault Safe", "Aggiorna Vault Safe"),
            ["w.lead"] = ("Photos, videos, documents and notes, encrypted before they are saved. It opens with Windows Hello, a PIN, a pattern or the password, and never connects to the internet.", "Foto, video, documenti e note, cifrati prima di essere salvati. Si apre con Windows Hello, un PIN, una sequenza o la password, e non si collega mai a internet."),
            ["w.lead.up"] = ("Version {0} is installed. It will be replaced by version {1}: your safe stays as it is.", "È installata la versione {0}. Verrà sostituita dalla versione {1}: la tua cassaforte resta com'è."),
            ["w.folder"] = ("Install folder", "Cartella di installazione"), ["w.change"] = ("Change…", "Cambia…"),
            ["w.space"] = ("Space needed: {0}. No administrator rights needed: it is installed for your account only.", "Spazio necessario: {0}. Non servono permessi di amministratore: viene installato solo per il tuo account."),
            ["w.desktop"] = ("Create a shortcut on the desktop", "Crea un collegamento sul desktop"),
            ["w.assoc"] = ("Open .vsafe backups with Vault Safe", "Apri i backup .vsafe con Vault Safe"),
            
            
            ["w.license"] = ("By installing you accept the license (vaultsemplice.com/license): free for everyone, also for work. No account, no tracking, no connection to the internet.", "Installando accetti la licenza (vaultsemplice.com/license): gratis per tutti, anche per lavoro. Nessun account, nessun tracciamento, nessun collegamento a internet."),
            ["b.install"] = ("Install", "Installa"), ["b.update"] = ("Update", "Aggiorna"), ["b.cancel"] = ("Cancel", "Annulla"), ["b.close"] = ("Close", "Chiudi"),
            ["b.finish"] = ("Finish", "Fine"), ["b.retry"] = ("Try again", "Riprova"), ["b.closeapp"] = ("Close it and continue", "Chiudilo e continua"),

            ["p.title"] = ("Installing…", "Installazione in corso…"),
            ["step.copy"] = ("Copying the app files", "Copia dei file dell'app"), ["step.finish"] = ("Preparing the uninstaller", "Preparazione del programma di disinstallazione"),
            ["step.shortcuts"] = ("Creating shortcuts", "Creazione dei collegamenti"), ["step.register"] = ("Registering with Windows", "Registrazione in Windows"),
            ["step.done"] = ("Done", "Fatto"),

            ["d.title"] = ("Vault Safe is ready", "Vault Safe è pronto"),
            ["d.lead"] = ("You will find it in the Start menu. The first time you choose the master password: write it down somewhere safe, nobody can recover it.", "Lo trovi nel menu Start. La prima volta scegli la password principale: scrivila in un posto sicuro, nessuno può recuperarla."),
            ["d.launch"] = ("Open Vault Safe now", "Apri Vault Safe adesso"),

            ["running"] = ("Vault Safe is open. Close it to continue.", "Vault Safe è aperto. Chiudilo per continuare."),
            ["err.title"] = ("Installation failed", "Installazione non riuscita"),
            ["err.payload"] = ("This installer is incomplete. Download it again from safe.vaultsemplice.com.", "Questo installatore è incompleto. Scaricalo di nuovo da safe.vaultsemplice.com."),
            ["err.folder"] = ("Choose an empty folder or the current Vault Safe folder.", "Scegli una cartella vuota oppure quella attuale di Vault Safe."),

            ["u.title"] = ("Uninstall Vault Safe", "Disinstalla Vault Safe"),
            ["u.lead"] = ("The app will be removed from this PC.", "L'app verrà rimossa da questo PC."),
            
            ["u.go"] = ("Uninstall", "Disinstalla"), ["u.progress"] = ("Removing…", "Rimozione in corso…"),
            ["un.step.close"] = ("Closing the app", "Chiusura dell'app"), ["un.step.files"] = ("Removing files", "Rimozione dei file"),
            ["un.step.links"] = ("Removing shortcuts and file types", "Rimozione di collegamenti e tipi di file"), ["un.step.done"] = ("Done", "Fatto"),
            ["u.done"] = ("Vault Safe has been removed", "Vault Safe è stato rimosso"),
            ["u.keep"] = ("Your safe is not deleted: it stays encrypted in %LOCALAPPDATA%\\Vault Safe and opens again if you reinstall the app. To delete it for good, open Vault Safe first and use Settings, Erase the safe.", "La tua cassaforte non viene eliminata: resta cifrata in %LOCALAPPDATA%\\Vault Safe e si riapre se reinstalli l'app. Per eliminarla davvero, apri prima Vault Safe e usa Impostazioni, Cancella la cassaforte."),
            ["filetype"] = ("Vault Safe backup", "Backup di Vault Safe"),
            ["u.done.lead"] = ("Your safe is still on this PC, encrypted. Install Vault Safe again to open it.", "La tua cassaforte è ancora su questo PC, cifrata. Reinstalla Vault Safe per aprirla."),
            ["u.none"] = ("Vault Safe is not installed for this account.", "Vault Safe non è installato per questo account."),
        };
    }
}
