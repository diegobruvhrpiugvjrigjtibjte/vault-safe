using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Security.AccessControl;
using System.Security.Principal;
using System.Text;
using Microsoft.Win32;

namespace VaultSafe.Setup
{
    /// <summary>
    /// Installazione per l'utente corrente, senza permessi di amministratore:
    ///   %LOCALAPPDATA%\Programs\Vault Safe  +  menu Start  +  (facoltativo) desktop
    ///   + voce in "App installate" + associazione dei file .vsafe.
    /// L'app viaggia in coda a questo eseguibile: [installatore][zip][lunghezza zip 8 byte]["VSPAYLD1"].
    /// </summary>
    public static class Installer
    {
        public const string AppName = "Vault Safe";
        public const string ExeName = "Vault Safe.exe";
        public const string UninstallerName = "Uninstall Vault Safe.exe";
        const string UninstallKey = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\VaultSafe";
        const string ProgId = "VaultSafe.Backup";
        static readonly string[] Extensions = { ".vsafe" };
        static readonly byte[] Magic = Encoding.ASCII.GetBytes("VSPAYLD1");

        public static string Version
        {
            get { var v = Assembly.GetExecutingAssembly().GetName().Version; return $"{v.Major}.{v.Minor}.{v.Build}"; }
        }

        public static string SelfPath => Assembly.GetExecutingAssembly().Location;
        public static string DefaultDir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Programs", AppName);
        static string StartMenuLink => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), AppName + ".lnk");
        static string DesktopLink => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), AppName + ".lnk");
        public static string SettingsDir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), AppName);

        // ------------------------------------------------------------------ stato attuale
        public sealed class Existing { public string Dir; public string Version; }

        public static Existing FindExisting()
        {
            using (var k = Registry.CurrentUser.OpenSubKey(UninstallKey))
            {
                if (k?.GetValue("InstallLocation") is string dir && File.Exists(Path.Combine(dir, ExeName)))
                    return new Existing { Dir = dir, Version = k.GetValue("DisplayVersion") as string ?? "" };
            }
            return null;
        }

        public static Process[] RunningApp(string dir)
        {
            var full = Path.GetFullPath(Path.Combine(dir, ExeName));
            return Process.GetProcessesByName("Vault Safe").Where(p =>
            {
                try { return string.Equals(p.MainModule?.FileName, full, StringComparison.OrdinalIgnoreCase); } catch { return false; }
            }).ToArray();
        }

        public static void CloseApp(string dir)
        {
            // the app has one window and some helper processes with the same name: close the window, then what is left
            foreach (var p in RunningApp(dir)) try { if (p.MainWindowHandle != IntPtr.Zero && p.CloseMainWindow()) p.WaitForExit(6000); } catch { }
            foreach (var p in RunningApp(dir)) try { if (!p.WaitForExit(1500)) { p.Kill(); p.WaitForExit(3000); } } catch { }
        }

        // ------------------------------------------------------------------ archivio in coda
        static (long offset, long length) PayloadRange(FileStream fs)
        {
            if (fs.Length < 16) return (0, 0);
            var tail = new byte[16];
            fs.Seek(-16, SeekOrigin.End); fs.Read(tail, 0, 16);
            if (!tail.Skip(8).SequenceEqual(Magic)) return (0, 0);
            long len = BitConverter.ToInt64(tail, 0);
            long off = fs.Length - 16 - len;
            return off > 0 ? (off, len) : (0, 0);
        }

        public static bool HasPayload()
        {
            try { using (var fs = File.OpenRead(SelfPath)) return PayloadRange(fs).length > 0; } catch { return false; }
        }

        public static long PayloadSize()
        {
            using (var fs = File.OpenRead(SelfPath))
            {
                var (off, len) = PayloadRange(fs);
                fs.Seek(off, SeekOrigin.Begin);
                using (var zip = new ZipArchive(new SubStream(fs, off, len), ZipArchiveMode.Read))
                    return zip.Entries.Sum(e => e.Length);
            }
        }

        // ------------------------------------------------------------------ installazione
        public sealed class Options
        {
            public string Dir = DefaultDir;
            public bool Desktop = true;
            public bool Associate = true;
        }

        /// <summary>L'installazione sostituisce la cartella: può essere solo nuova, vuota o già di Vault Safe, mai una con altri file.</summary>
        public static bool CanInstallIn(string dir)
        {
            if (File.Exists(dir)) return false;
            return !Directory.Exists(dir) || !Directory.EnumerateFileSystemEntries(dir).Any() || IsOurs(dir);
        }

        static bool IsOurs(string dir) => File.Exists(Path.Combine(dir, ExeName)) &&
            (File.Exists(Path.Combine(dir, UninstallerName)) || string.Equals(FindExisting()?.Dir?.TrimEnd('\\'), Path.GetFullPath(dir).TrimEnd('\\'), StringComparison.OrdinalIgnoreCase));

        public static void Install(Options o, Action<double, string> progress)
        {
            string dir = Path.GetFullPath(o.Dir);
            if (!CanInstallIn(dir)) throw new InvalidOperationException(Text.T("err.folder"));
            string parent = Path.GetDirectoryName(dir) ?? throw new InvalidOperationException(Text.T("err.folder"));
            Directory.CreateDirectory(parent);
            string staging = dir + ".new-" + Process.GetCurrentProcess().Id;
            string old = dir + ".old-" + Process.GetCurrentProcess().Id;
            if (Directory.Exists(staging)) Directory.Delete(staging, true);
            Directory.CreateDirectory(staging);
            long installedBytes = 0;
            try
            {
                using (var fs = File.OpenRead(SelfPath))
                {
                    var (off, len) = PayloadRange(fs);
                    if (len == 0) throw new InvalidOperationException(Text.T("err.payload"));
                    using (var zip = new ZipArchive(new SubStream(fs, off, len), ZipArchiveMode.Read))
                    {
                        long total = Math.Max(1, zip.Entries.Sum(e => e.Length)), done = 0;
                        var buf = new byte[1 << 16];
                        foreach (var e in zip.Entries)
                        {
                            string target = Path.GetFullPath(Path.Combine(staging, e.FullName));
                            if (!target.StartsWith(staging + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase)) throw new InvalidDataException("bad entry");
                            if (e.FullName.EndsWith("/")) { Directory.CreateDirectory(target); continue; }
                            Directory.CreateDirectory(Path.GetDirectoryName(target));
                            using (var src = e.Open())
                            using (var dst = File.Create(target))
                            {
                                int n;
                                while ((n = src.Read(buf, 0, buf.Length)) > 0)
                                {
                                    dst.Write(buf, 0, n); done += n;
                                    progress(0.05 + 0.80 * done / total, Text.T("step.copy"));
                                }
                            }
                        }
                        installedBytes = total;
                    }
                }
                // il programma di disinstallazione: questo stesso eseguibile senza l'archivio in coda
                progress(0.87, Text.T("step.finish"));
                CopyStub(Path.Combine(staging, UninstallerName));
                AllowSandbox(staging);

                // sostituzione della cartella (se c'era una versione precedente)
                if (Directory.Exists(dir)) Directory.Move(dir, old);
                Directory.Move(staging, dir);
                if (Directory.Exists(old)) TryDelete(old);
            }
            catch
            {
                TryDelete(staging);
                if (!Directory.Exists(dir) && Directory.Exists(old)) Directory.Move(old, dir);
                throw;
            }

            string exe = Path.Combine(dir, ExeName);
            progress(0.90, Text.T("step.shortcuts"));
            ShellLink.Create(StartMenuLink, exe, dir, Text.T("app.desc"));
            if (o.Desktop) ShellLink.Create(DesktopLink, exe, dir, Text.T("app.desc"));
            else if (File.Exists(DesktopLink)) TryDeleteFile(DesktopLink);
            if (o.Associate) Associate(exe); else Unassociate();

            progress(0.95, Text.T("step.register"));
            using (var k = Registry.CurrentUser.CreateSubKey(UninstallKey))
            {
                string un = Path.Combine(dir, UninstallerName);
                k.SetValue("DisplayName", AppName);
                k.SetValue("DisplayVersion", Version);
                k.SetValue("Publisher", "Vault Semplice");
                k.SetValue("DisplayIcon", exe + ",0");
                k.SetValue("InstallLocation", dir);
                k.SetValue("UninstallString", $"\"{un}\" /uninstall");
                k.SetValue("QuietUninstallString", $"\"{un}\" /uninstall /S");
                k.SetValue("URLInfoAbout", "https://safe.vaultsemplice.com");
                k.SetValue("HelpLink", "https://safe.vaultsemplice.com/#help");
                k.SetValue("URLUpdateInfo", "https://safe.vaultsemplice.com/#download");
                k.SetValue("InstallDate", DateTime.Now.ToString("yyyyMMdd"));
                k.SetValue("EstimatedSize", (int)Math.Min(int.MaxValue, installedBytes / 1024), RegistryValueKind.DWord);
                k.SetValue("NoModify", 1, RegistryValueKind.DWord);
                k.SetValue("NoRepair", 1, RegistryValueKind.DWord);
            }

            // l'app si apre nella lingua scelta qui, solo se non ha ancora impostazioni sue
            try
            {
                string settings = Path.Combine(SettingsDir, "settings.json");
                if (!File.Exists(settings))
                {
                    Directory.CreateDirectory(SettingsDir);
                    File.WriteAllText(settings, "{ \"lang\": \"" + (Text.It ? "it" : "en") + "\" }");
                }
            }
            catch { }

            progress(1, Text.T("step.done"));
        }

        /// <summary>
        /// The windows of the app run in the Windows sandbox (AppContainer), which reads the program files as "ALL APPLICATION PACKAGES".
        /// A folder that inherits permissions given to a single packaged app lacks that entry and the app would not start:
        /// the entry is added here, read only and only on the program folder.
        /// </summary>
        static void AllowSandbox(string dir)
        {
            try
            {
                var info = new DirectoryInfo(dir); var acl = info.GetAccessControl();
                foreach (var sid in new[] { "S-1-15-2-1", "S-1-15-2-2" })
                    acl.AddAccessRule(new FileSystemAccessRule(new SecurityIdentifier(sid), FileSystemRights.ReadAndExecute, InheritanceFlags.ContainerInherit | InheritanceFlags.ObjectInherit, PropagationFlags.None, AccessControlType.Allow));
                info.SetAccessControl(acl);
            }
            catch { }
        }

        static void CopyStub(string target)
        {
            using (var fs = File.OpenRead(SelfPath))
            {
                var (off, len) = PayloadRange(fs);
                long stubLen = len > 0 ? off : fs.Length;
                fs.Seek(0, SeekOrigin.Begin);
                using (var dst = File.Create(target))
                {
                    var buf = new byte[1 << 16]; long left = stubLen;
                    while (left > 0) { int n = fs.Read(buf, 0, (int)Math.Min(buf.Length, left)); if (n <= 0) break; dst.Write(buf, 0, n); left -= n; }
                }
            }
        }

        // ------------------------------------------------------------------ associazione dei file
        static void Associate(string exe)
        {
            using (var k = Registry.CurrentUser.CreateSubKey($@"Software\Classes\{ProgId}"))
            {
                k.SetValue(null, Text.T("filetype"));
                using (var icon = k.CreateSubKey("DefaultIcon")) icon.SetValue(null, $"\"{exe}\",0");
                using (var cmd = k.CreateSubKey(@"shell\open\command")) cmd.SetValue(null, $"\"{exe}\" \"%1\"");
            }
            foreach (var e in Extensions)
                using (var k = Registry.CurrentUser.CreateSubKey($@"Software\Classes\{e}")) k.SetValue(null, ProgId);
            NotifyShell();
        }

        static void Unassociate()
        {
            foreach (var e in Extensions)
            {
                using (var k = Registry.CurrentUser.OpenSubKey($@"Software\Classes\{e}"))
                    if (!(k?.GetValue(null) is string v) || v != ProgId) continue;
                Registry.CurrentUser.DeleteSubKeyTree($@"Software\Classes\{e}", false);
            }
            Registry.CurrentUser.DeleteSubKeyTree($@"Software\Classes\{ProgId}", false);
            NotifyShell();
        }

        [DllImport("shell32.dll")] static extern void SHChangeNotify(int eventId, int flags, IntPtr a, IntPtr b);
        static void NotifyShell() { try { SHChangeNotify(0x08000000, 0, IntPtr.Zero, IntPtr.Zero); } catch { } }

        // ------------------------------------------------------------------ disinstallazione
        public static void Uninstall(string dir, Action<double, string> progress)
        {
            // Mai in una cartella che non è quella dell'app: "setup.exe /uninstall /S" da Download cancellerebbe tutto Download.
            bool stub = string.Equals(Path.GetFileName(SelfPath), UninstallerName, StringComparison.OrdinalIgnoreCase) && string.Equals(Path.GetDirectoryName(Path.GetFullPath(SelfPath)), Path.GetFullPath(dir).TrimEnd('\\'), StringComparison.OrdinalIgnoreCase);
            if (!stub && !IsOurs(dir)) throw new InvalidOperationException("not installed");
            progress(0.1, Text.T("un.step.close"));
            CloseApp(dir);
            progress(0.3, Text.T("un.step.files"));
            foreach (var f in Directory.Exists(dir) ? Directory.GetFiles(dir, "*", SearchOption.AllDirectories) : new string[0])
            {
                if (string.Equals(Path.GetFullPath(f), Path.GetFullPath(SelfPath), StringComparison.OrdinalIgnoreCase)) continue;
                TryDeleteFile(f);
            }
            foreach (var d in Directory.Exists(dir) ? Directory.GetDirectories(dir, "*", SearchOption.AllDirectories).OrderByDescending(x => x.Length) : Enumerable.Empty<string>())
                try { Directory.Delete(d, false); } catch { }
            progress(0.7, Text.T("un.step.links"));
            TryDeleteFile(StartMenuLink);
            TryDeleteFile(DesktopLink);
            using (var k = Registry.CurrentUser.OpenSubKey($@"Software\Classes\{ProgId}\shell\open\command"))
                if (k?.GetValue(null) is string cmd && cmd.IndexOf(dir, StringComparison.OrdinalIgnoreCase) >= 0) { k.Close(); Unassociate(); }
            Registry.CurrentUser.DeleteSubKeyTree(UninstallKey, false);
            // the safe (%LOCALAPPDATA%\Vault Safe) is never touched here
            progress(1, Text.T("un.step.done"));
        }

        /// <summary>Il disinstallatore sta nella cartella: la cancella un attimo dopo essersi chiuso.</summary>
        public static void ScheduleSelfDelete(string dir)
        {
            if (!string.Equals(Path.GetDirectoryName(Path.GetFullPath(SelfPath)), Path.GetFullPath(dir), StringComparison.OrdinalIgnoreCase)) return;
            if (!string.Equals(Path.GetFileName(SelfPath), UninstallerName, StringComparison.OrdinalIgnoreCase)) return;
            var cmd = $"/c ping 127.0.0.1 -n 3 > nul & del /f /q \"{SelfPath}\" & rmdir /s /q \"{dir}\"";
            try { Process.Start(new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "cmd.exe"), cmd) { CreateNoWindow = true, UseShellExecute = false, WindowStyle = ProcessWindowStyle.Hidden }); } catch { }
        }

        static void TryDelete(string d) { try { if (Directory.Exists(d)) Directory.Delete(d, true); } catch { } }
        static void TryDeleteFile(string f) { try { if (File.Exists(f)) File.Delete(f); } catch { } }

        public static void Launch(string dir)
        {
            try { Process.Start(new ProcessStartInfo(Path.Combine(dir, ExeName)) { UseShellExecute = true, WorkingDirectory = dir }); } catch { }
        }

        public static string FormatBytes(long b)
        {
            string[] u = { "B", "KB", "MB", "GB" }; double v = b; int i = 0;
            while (v >= 1024 && i < u.Length - 1) { v /= 1024; i++; }
            var c = System.Globalization.CultureInfo.GetCultureInfo(Text.It ? "it-IT" : "en-US");
            return v.ToString("0.#", c) + " " + u[i];
        }
    }

    /// <summary>Vista in sola lettura su una parte di un file (l'archivio in coda all'eseguibile).</summary>
    sealed class SubStream : Stream
    {
        readonly Stream _s; readonly long _start, _len; long _pos;
        public SubStream(Stream s, long start, long len) { _s = s; _start = start; _len = len; }
        public override bool CanRead => true; public override bool CanSeek => true; public override bool CanWrite => false;
        public override long Length => _len;
        public override long Position { get => _pos; set => _pos = Math.Max(0, Math.Min(_len, value)); }
        public override int Read(byte[] buffer, int offset, int count)
        {
            if (_pos >= _len) return 0;
            _s.Seek(_start + _pos, SeekOrigin.Begin);
            int n = _s.Read(buffer, offset, (int)Math.Min(count, _len - _pos));
            _pos += n; return n;
        }
        public override long Seek(long offset, SeekOrigin origin)
        {
            Position = origin == SeekOrigin.Begin ? offset : origin == SeekOrigin.Current ? _pos + offset : _len + offset;
            return _pos;
        }
        public override void Flush() { }
        public override void SetLength(long value) => throw new NotSupportedException();
        public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();
    }

    /// <summary>Collegamenti .lnk con l'interfaccia COM di Windows (senza dipendenze esterne).</summary>
    static class ShellLink
    {
        [ComImport, Guid("00021401-0000-0000-C000-000000000046")] class CShellLink { }
        [ComImport, InterfaceType(ComInterfaceType.InterfaceIsIUnknown), Guid("000214F9-0000-0000-C000-000000000046")]
        interface IShellLinkW
        {
            void GetPath([Out, MarshalAs(UnmanagedType.LPWStr)] StringBuilder pszFile, int cch, IntPtr pfd, int fFlags);
            void GetIDList(out IntPtr ppidl); void SetIDList(IntPtr pidl);
            void GetDescription([Out, MarshalAs(UnmanagedType.LPWStr)] StringBuilder pszName, int cch);
            void SetDescription([MarshalAs(UnmanagedType.LPWStr)] string pszName);
            void GetWorkingDirectory([Out, MarshalAs(UnmanagedType.LPWStr)] StringBuilder pszDir, int cch);
            void SetWorkingDirectory([MarshalAs(UnmanagedType.LPWStr)] string pszDir);
            void GetArguments([Out, MarshalAs(UnmanagedType.LPWStr)] StringBuilder pszArgs, int cch);
            void SetArguments([MarshalAs(UnmanagedType.LPWStr)] string pszArgs);
            void GetHotkey(out short pwHotkey); void SetHotkey(short wHotkey);
            void GetShowCmd(out int piShowCmd); void SetShowCmd(int iShowCmd);
            void GetIconLocation([Out, MarshalAs(UnmanagedType.LPWStr)] StringBuilder pszIconPath, int cch, out int piIcon);
            void SetIconLocation([MarshalAs(UnmanagedType.LPWStr)] string pszIconPath, int iIcon);
            void SetRelativePath([MarshalAs(UnmanagedType.LPWStr)] string pszPathRel, int dwReserved);
            void Resolve(IntPtr hwnd, int fFlags);
            void SetPath([MarshalAs(UnmanagedType.LPWStr)] string pszFile);
        }

        public static void Create(string lnk, string target, string workDir, string description)
        {
            var link = (IShellLinkW)new CShellLink();
            link.SetPath(target);
            link.SetWorkingDirectory(workDir);
            link.SetDescription(description);
            link.SetIconLocation(target, 0);
            Directory.CreateDirectory(Path.GetDirectoryName(lnk));
            ((System.Runtime.InteropServices.ComTypes.IPersistFile)link).Save(lnk, true);
            Marshal.FinalReleaseComObject(link);
        }
    }
}
