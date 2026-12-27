// Core tests: node --test test/core.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { startHeavy } from '../src/core/heavy-client.mjs';
import { Keyring } from '../src/core/keyring.mjs';
import { SafeReader, writeSafeFile, CHUNK } from '../src/core/safefile.mjs';
import { SafeStore, cleanName, kindOf, guessMime, NOTE_MIME } from '../src/core/store.mjs';
import { writeBackup, extractBackup, openExtracted, mergeBackup, adoptBackup } from '../src/core/backup.mjs';
import { seal, open, random } from '../src/core/util.mjs';
import * as Engine from '../src/core/vault-engine.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const heavy = startHeavy(new URL('../src/core/heavy.mjs', import.meta.url));
const root = fs.mkdtempSync(path.join(os.tmpdir(), 'vsafe-desktop-'));
const dir = (n) => path.join(root, `${n}-${crypto.randomBytes(3).toString('hex')}`);
const binder = () => { const key = random(32); return { seal: async (d) => { const n = random(12); return Buffer.concat([n, seal(key, n, null, d)]); }, open: async (d) => open(key, d.subarray(0, 12), null, d.subarray(12)) }; };
const tools = { kdf: heavy.kdf, binder: binder() };
const PASSWORD = 'pass word né 10';
const code = (c) => (e) => e.code === c;
test.after(() => { heavy.stop(); fs.rmSync(root, { recursive: true, force: true }); });

test('password: opens, counts the wrong ones, waits longer and longer', async () => {
  const { keyring, master } = await Keyring.create(PASSWORD, tools);
  assert.deepEqual(await keyring.openPassword(PASSWORD.normalize('NFD')), master);
  for (let i = 1; i <= 6; i += 1) {
    await assert.rejects(keyring.openPassword('not this one'), code('auth')); assert.equal(keyring.fails, i);
    const wait = keyring.lockUntil - Date.now();
    if (i < 5) assert.ok(wait < 0); else assert.ok(Math.abs(wait - 30000 * (i - 4)) < 3000);
  }
  assert.equal(keyring.json.log.length, 6);
  await keyring.openPassword(PASSWORD); assert.equal(keyring.fails, 0); assert.equal(keyring.lockUntil, 0);
  await keyring.setPassword(master, 'a new password'); await assert.rejects(keyring.openPassword(PASSWORD), code('auth'));
  assert.deepEqual(await keyring.openPassword('a new password'), master);
  await assert.rejects(Keyring.create('short', tools), code('weakPassword'));
});

test('PIN and pattern: tied to this computer, five attempts', async () => {
  const { keyring, master } = await Keyring.create(PASSWORD, tools);
  await keyring.setSecret('pin', master, '123456'); await keyring.setSecret('pat', master, '01258');
  assert.equal(keyring.json.pin.length, 6);
  assert.deepEqual(await keyring.openSecret('pin', '123456'), master); assert.deepEqual(await keyring.openSecret('pat', '01258'), master);
  const elsewhere = Keyring.parse(JSON.stringify(keyring.json), { kdf: heavy.kdf, binder: binder() });
  await assert.rejects(elsewhere.openSecret('pin', '123456'), code('noDevice')); assert.equal(elsewhere.attemptsLeft('pin'), 5);
  for (let i = 4; i >= 1; i -= 1) { await assert.rejects(keyring.openSecret('pin', '000000'), code('auth')); assert.equal(keyring.attemptsLeft('pin'), i); }
  await assert.rejects(keyring.openSecret('pin', '000000'), code('lockedOut')); assert.equal(keyring.has('pin'), false);
  await assert.rejects(keyring.openSecret('pin', '123456'), code('lockedOut'));
  for (const bad of ['123', '12a4', '1234567890123']) await assert.rejects(keyring.setSecret('pin', master, bad), code('input'));
  await assert.rejects(keyring.setSecret('pat', master, '0011'), code('input'));
  const p = keyring.portable().json; for (const k of ['pin', 'pat', 'bio', 'fails', 'lockUntil', 'log']) assert.ok(!(k in p));
});

test('biometric key: opens only with the right key', async () => {
  const { keyring, master } = await Keyring.create(PASSWORD, tools); const kek = random(32);
  keyring.setBio(master, kek, { type: 'hello' }); assert.deepEqual(keyring.openBio(kek), master);
  assert.throws(() => keyring.openBio(random(32)), code('auth'));
});

test('VSSAFE01: every size, random access, tampering', async () => {
  const d = dir('files'); fs.mkdirSync(d); const key = random(32);
  for (const size of [0, 1, CHUNK - 1, CHUNK, CHUNK + 1, CHUNK * 3 + 77]) {
    const data = crypto.randomBytes(size); const f = path.join(d, `f${size}`);
    // odd pieces, as a real stream gives them
    async function* pieces() { for (let i = 0; i < data.length; i += 60001) yield data.subarray(i, i + 60001); }
    assert.equal(await writeSafeFile(pieces(), f, key, { a: 'è' }), size);
    const r = await SafeReader.open(f, key); assert.equal(r.size, size); assert.equal(r.meta.a, 'è'); assert.deepEqual(await r.readAll(), data);
    for (const [a, b] of [[0, 1], [CHUNK - 3, CHUNK + 3], [size - 5, size]]) if (a >= 0 && b <= size) { const got = []; for await (const x of r.stream(a, b)) got.push(x); assert.deepEqual(Buffer.concat(got), data.subarray(a, b)); }
    await r.close();
  }
  const good = fs.readFileSync(path.join(d, `f${CHUNK * 3 + 77}`)); const readBad = async (bytes, k = key) => { const f = dir('bad'); fs.writeFileSync(f, bytes); const r = await SafeReader.open(f, k); try { return await r.readAll(); } finally { await r.close(); } };
  await assert.rejects(readBad(good, random(32)), code('auth'));
  for (const at of [9, 13, 22, 30, 5000, good.length - 1]) { const b = Buffer.from(good); b[at] ^= 1; await assert.rejects(readBad(b)); }
  const first = 24 + good.readUInt32BE(20); const block = CHUNK + 16;
  await assert.rejects(readBad(good.subarray(0, first + block * 2)), code('auth')); // cut exactly between blocks
  const swapped = Buffer.from(good); good.copy(swapped, first, first + block, first + 2 * block); good.copy(swapped, first + block, first, first + block);
  await assert.rejects(readBad(swapped), code('auth'));
});

test('store: items, notes, lost index, orphans, delete', async () => {
  const d = dir('safe'); const s = new SafeStore(d, tools); await s.create(PASSWORD);
  const photo = crypto.randomBytes(300000);
  const a = await s.add(photo, { name: 'Holiday: 1/2.jpg', details: { w: 10, h: 20 }, thumb: Buffer.from('jpeg') });
  assert.equal(a.kind, 'photo'); assert.equal(a.name, 'Holiday_ 1_2.jpg');
  const n = await s.add(Buffer.from('ciao'), { name: 'Nota', mime: NOTE_MIME }); await s.replace(n.id, Buffer.from('ciao ciao'));
  a.fav = true; await s.saveIndex();
  assert.ok(!fs.readFileSync(path.join(d, 'index.bin')).includes('Holiday'));
  s.lock(); await assert.rejects(s.read(a.id), code('locked'));
  const t = new SafeStore(d, tools); await t.loadKeyring(); await t.open(await t.keyring.openPassword(PASSWORD));
  assert.equal(t.items.length, 2); assert.equal(t.find(a.id).fav, true); assert.deepEqual(await t.read(a.id), photo); assert.equal((await t.read(n.id)).toString(), 'ciao ciao'); t.lock();
  for (const damage of [() => fs.rmSync(path.join(d, 'index.bin')), () => fs.writeFileSync(path.join(d, 'index.bin'), 'xx')]) {
    damage(); fs.writeFileSync(path.join(d, 'items', 'half.part'), 'x');
    const u = new SafeStore(d, tools); await u.loadKeyring(); await u.open(await u.keyring.openPassword(PASSWORD));
    assert.equal(u.items.length, 2); assert.equal(u.find(a.id).thumb, true); assert.equal(u.find(a.id).w, 10); assert.ok(!fs.existsSync(path.join(d, 'items', 'half.part')));
    u.lock();
  }
  await t.open(await t.keyring.openPassword(PASSWORD)); await t.remove([a.id]); assert.equal(fs.readdirSync(path.join(d, 'items')).length, 1); assert.equal(fs.readdirSync(path.join(d, 'thumbs')).length, 0);
  await t.erase(); assert.ok(!fs.existsSync(d));
});

test('backup: new computer, merge, nothing twice, hostile zips', async () => {
  const s = new SafeStore(dir('one'), tools); await s.create(PASSWORD); await s.keyring.setSecret('pin', s.master, '1234');
  const video = crypto.randomBytes(CHUNK * 2 + 99); await s.add(video, { name: 'clip.mp4', thumb: Buffer.from('t') }); await s.add(Buffer.from('ciao'), { name: 'nota', mime: NOTE_MIME });
  const f = path.join(root, 'b.vsafe'); assert.equal(await writeBackup(s, f), 2); assert.ok(!fs.readFileSync(f).includes('clip.mp4'));
  // left for the Android test (BackupInteropTest)
  const shared = path.join(here, '..', '..', 'app', 'build', 'safe-vectors'); fs.mkdirSync(shared, { recursive: true }); fs.copyFileSync(f, path.join(shared, 'desktop.vsafe')); fs.writeFileSync(path.join(shared, 'desktop-clip.bin'), video);
  const x = dir('x'); await extractBackup(f, x); await assert.rejects(openExtracted(x, 'not the password', tools), code('auth'));
  const o = await openExtracted(x, PASSWORD, tools); assert.equal(o.items.length, 2); assert.equal(o.keyring.has('pin'), false); o.lock();
  const two = dir('two'); await adoptBackup(o, two); const t = new SafeStore(two, tools); await t.loadKeyring(); await t.open(await t.keyring.openPassword(PASSWORD));
  assert.deepEqual(await t.read(t.items.find((i) => i.name === 'clip.mp4').id), video);
  const other = new SafeStore(dir('three'), tools); await other.create('another long password');
  const y = dir('y'); await extractBackup(f, y); const src = await openExtracted(y, PASSWORD, tools); assert.equal(await mergeBackup(src, other), 2); assert.deepEqual(await other.read(other.items.find((i) => i.kind === 'video').id), video); assert.equal(other.items.find((i) => i.kind === 'video').thumb, true);
  assert.equal(await mergeBackup(src, s), 0);
  fs.writeFileSync(path.join(root, 'no.vsafe'), 'not a zip'); await assert.rejects(extractBackup(path.join(root, 'no.vsafe'), dir('z')), code('notBackup'));
  const evil = fs.readFileSync(f); const bytes = Buffer.from(evil.toString('latin1').replaceAll('index.bin', '../ex.bin'), 'latin1'); fs.writeFileSync(path.join(root, 'evil.vsafe'), bytes);
  await assert.rejects(extractBackup(path.join(root, 'evil.vsafe'), dir('z')), code('notBackup')); assert.ok(!fs.existsSync(path.join(root, 'ex.bin')));
});

test('backup made by the Android app', { skip: !fs.existsSync(path.join(here, '../../app/build/safe-vectors/android.vsafe')) }, async () => {
  const v = path.join(here, '../../app/build/safe-vectors'); const x = dir('android'); await extractBackup(path.join(v, 'android.vsafe'), x);
  const s = await openExtracted(x, 'correct horse battery', tools); assert.equal(s.items.length, 3);
  assert.deepEqual(await s.read(s.items.find((i) => i.name === 'clip.mp4').id), fs.readFileSync(path.join(v, 'android-clip.bin')));
  assert.equal((await s.read(s.items.find((i) => i.kind === 'note').id)).toString(), 'Perché no? è così');
});

test('.vault files: made here, opened by the shared engine, and back', async () => {
  const data = Buffer.from('contenuto'); const v = await heavy.run('vault', { bytes: Uint8Array.from(data), name: 'a.txt', mime: 'text/plain', password: 'export password', level: 'massima' });
  const r = await Engine.decryptPasswordVault(v, 'export password', {}); assert.equal(Buffer.from(r.bytes).toString(), 'contenuto'); assert.equal(r.meta.fileName, 'a.txt'); assert.equal(r.meta.securityLevel, 'massima');
  assert.equal(await heavy.run('detect', { bytes: Uint8Array.from(v) }), 'password');
  const b = await heavy.run('openVault', { bytes: Uint8Array.from(v), password: 'export password' }); assert.equal(b.name, 'a.txt'); assert.equal(b.mime, 'text/plain');
  await assert.rejects(heavy.run('openVault', { bytes: Uint8Array.from(v), password: 'wrong' }));
  const keys = await Engine.createKeyFiles('key password 1'); const pub = keys.publicKeyText || keys.publicText || keys.publicKey; const priv = keys.privateKeyText || keys.privateText || keys.privateKey;
  const pq = await heavy.run('forKey', { bytes: Uint8Array.from(data), name: 'b.txt', mime: 'text/plain', publicKey: pub });
  const q = await heavy.run('openPq', { bytes: pq, privateKey: priv, password: 'key password 1' }); assert.equal(q.name, 'b.txt'); assert.equal(Buffer.from(q.bytes).toString(), 'contenuto');
});

test('names and kinds', () => {
  assert.equal(cleanName('..'), 'file'); assert.equal(cleanName('a\u202egpj.exe'), 'a_gpj.exe'); assert.equal(cleanName('x'.repeat(300)).length, 180);
  assert.equal(kindOf(guessMime('a.PDF'), 'a.PDF'), 'doc'); assert.equal(kindOf('', 'x.docx'), 'doc'); assert.equal(kindOf('application/zip', 'x.zip'), 'other');
});
