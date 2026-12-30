// macOS, while developing: gives the Electron program in node_modules the name and the icon of Vault Safe, so the Dock does not show "Electron".
// Nothing to do with the files people download: those are made by package.mjs.
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const NAME = 'Vault Safe'; const here = import.meta.dirname; const dir = path.join(here, 'node_modules/electron'); const old = path.join(dir, 'dist/Electron.app');
if (process.platform === 'darwin' && fs.existsSync(old)) {
  const app = path.join(dir, `dist/${NAME}.app`); fs.renameSync(old, app); fs.writeFileSync(path.join(dir, 'path.txt'), `${NAME}.app/Contents/MacOS/Electron`);
  const info = path.join(app, 'Contents/Info.plist'); const set = (k, v) => execFileSync('plutil', ['-replace', k, '-string', v, info]);
  set('CFBundleName', NAME); set('CFBundleDisplayName', NAME); set('CFBundleIdentifier', 'com.vaultsemplice.safe.desktop.dev');
  execFileSync('sips', ['-s', 'format', 'icns', '-z', '512', '512', path.join(here, 'build/icon.png'), '--out', path.join(app, 'Contents/Resources/electron.icns')], { stdio: 'ignore' });
  execFileSync('codesign', ['--force', '--deep', '--sign', '-', app], { stdio: 'ignore' });
}
