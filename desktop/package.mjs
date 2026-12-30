// Makes the files people download, from the official Electron programs. Run it on the system it is for:
//   node build.mjs && node package.mjs [x64|arm64]      (default: the processor of this computer)
//   Windows  VaultSafe-<v>-Windows-<arch>-setup.exe   (before: native\hello\build.cmd <arch>, dotnet build setup -c Release)
//   macOS    VaultSafe-<v>-macOS-<Apple-silicon|Intel>.dmg
//   Linux    VaultSafe-<v>-Linux-<arch>.tar.gz
import { execFileSync } from 'node:child_process';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { downloadArtifact } from '@electron/get';
import { flipFuses, FuseV1Options, FuseVersion } from '@electron/fuses';

process.chdir(import.meta.dirname);
const require = createRequire(import.meta.url);
const VERSION = JSON.parse(fs.readFileSync('package.json', 'utf8')).version;
const ELECTRON = JSON.parse(fs.readFileSync('node_modules/electron/package.json', 'utf8')).version;
const os = process.platform; const arch = process.argv[2] || process.arch;
const DIST = path.resolve('dist'); const WORK = path.join(DIST, `work-${os}-${arch}`);
const run = (cmd, args, o = {}) => execFileSync(cmd, args, { stdio: 'inherit', ...o });
const KEEP = ['en-US', 'en', 'it']; // languages of Chromium's own texts; the app has English and Italian

fs.mkdirSync(DIST, { recursive: true });
if (fs.existsSync(WORK)) throw new Error(`Remove ${WORK} first`);
fs.mkdirSync(WORK);
const zip = await downloadArtifact({ version: ELECTRON, artifactName: 'electron', platform: os, arch });

// no Node.js or debugging doors into the program that opens the safe
const lockDown = (file) => flipFuses(file, {
  version: FuseVersion.V1, resetAdHocDarwinSignature: false,
  [FuseV1Options.RunAsNode]: false,
  [FuseV1Options.EnableNodeOptionsEnvironmentVariable]: false,
  [FuseV1Options.EnableNodeCliInspectArguments]: false,
  [FuseV1Options.EnableCookieEncryption]: false,
  [FuseV1Options.GrantFileProtocolExtraPrivileges]: false,
});
function addApp(resources) {
  fs.rmSync(path.join(resources, 'default_app.asar'), { force: true });
  fs.cpSync('app', path.join(resources, 'app'), { recursive: true });
  fs.copyFileSync('../LICENSE', path.join(resources, 'app', 'LICENSE.txt'));
}
function done(file) {
  const hash = crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
  console.log(`${path.basename(file)}  ${(fs.statSync(file).size / 1048576).toFixed(1)} MB  sha256 ${hash}`);
}

if (os === 'win32') {
  const dir = path.join(WORK, 'app'); fs.mkdirSync(dir);
  const tar = path.join(process.env.SystemRoot, 'System32', 'tar.exe');
  run(tar, ['-xf', zip, '-C', dir]);
  for (const f of fs.readdirSync(path.join(dir, 'locales'))) if (!KEEP.includes(f.replace('.pak', ''))) fs.rmSync(path.join(dir, 'locales', f));
  const exe = path.join(dir, 'Vault Safe.exe'); fs.renameSync(path.join(dir, 'electron.exe'), exe);
  await lockDown(exe);
  // icon, name and version of the program
  const { NtExecutable, NtExecutableResource, Resource, Data } = await import('resedit');
  const pe = NtExecutable.from(fs.readFileSync(exe), { ignoreCert: true }); const res = NtExecutableResource.from(pe);
  const icons = Data.IconFile.from(fs.readFileSync('build/icon.ico')).icons.map((i) => i.data);
  for (const g of Resource.IconGroupEntry.fromEntries(res.entries)) Resource.IconGroupEntry.replaceIconsForResource(res.entries, g.id, g.lang, icons);
  const info = Resource.VersionInfo.fromEntries(res.entries)[0]; const [a, b, c] = VERSION.split('.').map(Number);
  info.setFileVersion(a, b, c, 0); info.setProductVersion(a, b, c, 0);
  for (const lang of info.getAllLanguagesForStringValues()) {
    info.setStringValues(lang, { CompanyName: 'Vault Semplice', FileDescription: 'Vault Safe', ProductName: 'Vault Safe', InternalName: 'Vault Safe', OriginalFilename: 'Vault Safe.exe', LegalCopyright: 'Copyright © 2026 Diego Lacarbonara', FileVersion: VERSION, ProductVersion: VERSION });
  }
  info.outputToResourceEntries(res.entries); res.outputResource(pe); fs.writeFileSync(exe, Buffer.from(pe.generate()));
  addApp(path.join(dir, 'resources'));
  fs.mkdirSync(path.join(dir, 'resources', 'native')); fs.copyFileSync(`native/out/win-${arch}/hello.node`, path.join(dir, 'resources', 'native', 'hello.node'));
  // setup file: [setup][zip][zip length, 8 bytes LE]["VSPAYLD1"]
  const payload = path.join(WORK, 'app.zip'); run(tar, ['-a', '-cf', payload, '--options', 'zip:compression-level=9', '-C', dir, ...fs.readdirSync(dir)]);
  const z = fs.readFileSync(payload); const len = Buffer.alloc(8); len.writeBigUInt64LE(BigInt(z.length));
  const out = path.join(DIST, `VaultSafe-${VERSION}-Windows-${arch === 'arm64' ? 'ARM64' : 'x64'}-setup.exe`);
  fs.writeFileSync(out, Buffer.concat([fs.readFileSync('setup/bin/Release/net48/VaultSafe.Setup.exe'), z, len, Buffer.from('VSPAYLD1')]));
  done(out);
}

if (os === 'darwin') {
  const root = path.join(WORK, 'Vault Safe'); fs.mkdirSync(root);
  run('ditto', ['-x', '-k', zip, WORK]);
  const app = path.join(root, 'Vault Safe.app'); fs.renameSync(path.join(WORK, 'Electron.app'), app);
  const res = path.join(app, 'Contents', 'Resources');
  await lockDown(app); // before the program gets its own name
  fs.renameSync(path.join(app, 'Contents/MacOS/Electron'), path.join(app, 'Contents/MacOS/Vault Safe'));
  // the helper processes too, or Activity Monitor calls them "Electron Helper"
  const frameworks = path.join(app, 'Contents/Frameworks');
  for (const f of fs.readdirSync(frameworks).filter((n) => n.startsWith('Electron Helper'))) {
    const own = path.basename(f, '.app').replace('Electron', 'Vault Safe'); const dir = path.join(frameworks, `${own}.app`); fs.renameSync(path.join(frameworks, f), dir);
    fs.renameSync(path.join(dir, 'Contents/MacOS', path.basename(f, '.app')), path.join(dir, 'Contents/MacOS', own));
    const info = path.join(dir, 'Contents/Info.plist'); const h = require('plist').parse(fs.readFileSync(info, 'utf8')); const kind = /\((\w+)\)/.exec(own)?.[1];
    Object.assign(h, { CFBundleName: own, CFBundleDisplayName: own, CFBundleExecutable: own, CFBundleIdentifier: `com.vaultsemplice.safe.desktop.helper${kind ? `.${kind}` : ''}`, CFBundleShortVersionString: VERSION, CFBundleVersion: VERSION });
    fs.writeFileSync(info, require('plist').build(h));
  }
  for (const f of fs.readdirSync(res)) if (f.endsWith('.lproj') && !KEEP.includes(f.replace('.lproj', ''))) fs.rmSync(path.join(res, f), { recursive: true });
  const plist = require('plist'); const file = path.join(app, 'Contents/Info.plist'); const p = plist.parse(fs.readFileSync(file, 'utf8'));
  Object.assign(p, {
    CFBundleName: 'Vault Safe', CFBundleDisplayName: 'Vault Safe', CFBundleExecutable: 'Vault Safe', CFBundleIdentifier: 'com.vaultsemplice.safe.desktop', CFBundleIconFile: 'icon.icns',
    CFBundleShortVersionString: VERSION, CFBundleVersion: VERSION, LSApplicationCategoryType: 'public.app-category.utilities', NSHumanReadableCopyright: 'Copyright © 2026 Diego Lacarbonara',
    NSCameraUsageDescription: 'To take photos and videos straight into the safe. They stay on this Mac.', NSMicrophoneUsageDescription: 'For the sound of the videos recorded into the safe. They stay on this Mac.',
    CFBundleDocumentTypes: [{ CFBundleTypeName: 'Vault Safe backup', CFBundleTypeRole: 'Editor', LSHandlerRank: 'Owner', LSItemContentTypes: ['com.vaultsemplice.vsafe'], CFBundleTypeIconFile: 'icon.icns' }],
    UTExportedTypeDeclarations: [{ UTTypeIdentifier: 'com.vaultsemplice.vsafe', UTTypeDescription: 'Vault Safe backup', UTTypeConformsTo: ['public.data'], UTTypeTagSpecification: { 'public.filename-extension': ['vsafe'] } }],
  });
  delete p.ElectronAsarIntegrity; delete p.NSBluetoothAlwaysUsageDescription; delete p.NSBluetoothPeripheralUsageDescription; delete p.NSAppTransportSecurity;
  fs.writeFileSync(file, plist.build(p));
  const set = path.join(WORK, 'icon.iconset'); fs.mkdirSync(set);
  for (const s of [16, 32, 128, 256, 512]) { fs.copyFileSync(`build/iconset/${s}.png`, `${set}/icon_${s}x${s}.png`); fs.copyFileSync(`build/iconset/${s * 2}.png`, `${set}/icon_${s}x${s}@2x.png`); }
  run('iconutil', ['-c', 'icns', '-o', path.join(res, 'icon.icns'), set]); fs.rmSync(path.join(res, 'electron.icns'), { force: true });
  addApp(res);
  const native = path.join(res, 'native'); fs.mkdirSync(native); const helper = path.join(native, 'vault-safe-touchid');
  run('swiftc', ['-O', '-target', `${arch === 'arm64' ? 'arm64' : 'x86_64'}-apple-macos13.0`, 'native/touchid/main.swift', '-o', helper]); run('strip', [helper]);
  // signed on this machine without a certificate: macOS asks for a confirmation the first time (see the help on the site)
  run('codesign', ['--force', '--sign', '-', '--identifier', 'com.vaultsemplice.safe.desktop.touchid', helper]);
  run('codesign', ['--force', '--deep', '--sign', '-', app]); run('codesign', ['--verify', '--deep', '--strict', app]);
  fs.symlinkSync('/Applications', path.join(root, 'Applications'));
  const out = path.join(DIST, `VaultSafe-${VERSION}-macOS-${arch === 'arm64' ? 'Apple-silicon' : 'Intel'}.dmg`);
  run('hdiutil', ['create', '-volname', 'Vault Safe', '-srcfolder', root, '-fs', 'HFS+', '-format', 'UDZO', '-imagekey', 'zlib-level=9', '-ov', out]);
  done(out);
}

if (os === 'linux') {
  const name = `VaultSafe-${VERSION}-Linux-${arch}`; const dir = path.join(WORK, name); fs.mkdirSync(dir);
  run('unzip', ['-q', zip, '-d', dir]);
  for (const f of fs.readdirSync(path.join(dir, 'locales'))) if (!KEEP.includes(f.replace('.pak', ''))) fs.rmSync(path.join(dir, 'locales', f));
  fs.rmSync(path.join(dir, 'chrome-sandbox'), { force: true }); // would need root: the launcher uses the sandbox of user namespaces
  fs.renameSync(path.join(dir, 'electron'), path.join(dir, 'vault-safe-bin')); await lockDown(path.join(dir, 'vault-safe-bin'));
  addApp(path.join(dir, 'resources')); fs.copyFileSync('build/icon.png', path.join(dir, 'vault-safe.png'));
  for (const [from, to] of [['launcher.sh', 'vault-safe'], ['install.sh', 'install.sh'], ['uninstall.sh', 'uninstall.sh']]) { fs.copyFileSync(`linux/${from}`, path.join(dir, to)); fs.chmodSync(path.join(dir, to), 0o755); }
  fs.copyFileSync('linux/README.txt', path.join(dir, 'README.txt'));
  const out = path.join(DIST, `${name}.tar.gz`);
  run('tar', ['--owner=0', '--group=0', '-I', 'gzip -9', '-cf', out, '-C', WORK, name]);
  done(out);
}
