#!/usr/bin/env node
/**
 * Syncs PC fonts/i18n/icon into tizen-tv/, validates JS & config.xml,
 * and builds valid W3C/Samsung Tizen `.wgt` packages (zero external deps).
 */
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const tizenDir = path.resolve(__dirname, '..');
const repoRoot = path.resolve(tizenDir, '..');
const distDir = path.join(repoRoot, 'dist');

function readRootVersion() {
  const gradlePath = path.join(repoRoot, 'build.gradle.kts');
  if (fs.existsSync(gradlePath)) {
    const m = fs.readFileSync(gradlePath, 'utf8').match(/^version\s*=\s*"([^"]+)"/m);
    if (m) return m[1];
  }
  const pkg = JSON.parse(fs.readFileSync(path.join(tizenDir, 'package.json'), 'utf8'));
  return pkg.version || '3.9.0';
}

function syncAssets(version) {
  const resDir = path.join(repoRoot, 'src', 'main', 'resources');
  if (fs.existsSync(path.join(resDir, 'fonts'))) {
    fs.mkdirSync(path.join(tizenDir, 'fonts'), { recursive: true });
    for (const f of fs.readdirSync(path.join(resDir, 'fonts'))) {
      if (f.endsWith('.ttf') || f.startsWith('OFL-')) {
        fs.copyFileSync(path.join(resDir, 'fonts', f), path.join(tizenDir, 'fonts', f));
      }
    }
  }
  if (fs.existsSync(path.join(resDir, 'icon.png'))) {
    fs.copyFileSync(path.join(resDir, 'icon.png'), path.join(tizenDir, 'icon.png'));
  }
  if (fs.existsSync(path.join(resDir, 'i18n'))) {
    const data = {};
    for (const lang of ['en', 'es', 'de', 'pt', 'it', 'ar']) {
      const p = path.join(resDir, 'i18n', `${lang}.json`);
      if (fs.existsSync(p)) data[lang] = JSON.parse(fs.readFileSync(p, 'utf8'));
    }
    const out = '/* Auto-generated from PC src/main/resources/i18n/*.json for 1:1 translation parity */\n' +
      'window.MONCLOUDI_I18N = ' + JSON.stringify(data) + ';\n';
    fs.writeFileSync(path.join(tizenDir, 'js', 'i18n-data.js'), out, 'utf8');
  }

  // Keep config.xml, package.json, and js/core.js synchronized with root version
  const cfgPath = path.join(tizenDir, 'config.xml');
  // Ancrer le remplacement sur la balise <widget> : ne jamais toucher la déclaration <?xml version="1.0" ?>
  const cfg = fs.readFileSync(cfgPath, 'utf8').replace(/(<widget\b[^>]*?\sversion=")[^"]*(")/, `$1${version}$2`);
  fs.writeFileSync(cfgPath, cfg, 'utf8');

  const corePath = path.join(tizenDir, 'js', 'core.js');
  const core = fs.readFileSync(corePath, 'utf8').replace(/var APP_VERSION = '[^']+';/, `var APP_VERSION = '${version}';`);
  fs.writeFileSync(corePath, core, 'utf8');

  const pkgPath = path.join(tizenDir, 'package.json');
  const pkg = JSON.parse(fs.readFileSync(pkgPath, 'utf8'));
  pkg.version = version;
  fs.writeFileSync(pkgPath, JSON.stringify(pkg, null, 2) + '\n', 'utf8');
}

/**
 * Validation XML minimale de config.xml (Node n'a pas de DOMParser) :
 * déclaration <?xml version="1.0"?>, équilibrage des balises, racine unique,
 * et version du <widget> alignée sur package.json.
 */
function validateConfigXml(cfg) {
  const decl = cfg.match(/^\uFEFF?<\?xml\s+version="([^"]+)"[^?]*\?>/);
  if (!decl) throw new Error('config.xml: déclaration XML absente ou mal formée (attendu <?xml version="1.0" ...?>)');
  if (decl[1] !== '1.0') {
    throw new Error(`config.xml: version de déclaration XML invalide "${decl[1]}" (attendu "1.0") — fichier XML mal formé`);
  }

  // Équilibre des balises : on ignore <?...?>, <!--...--> et <![CDATA[...]]>
  const stripped = cfg
    .replace(/<\?[\s\S]*?\?>/g, '')
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/<!\[CDATA\[[\s\S]*?\]\]>/g, '');
  const stack = [];
  const tagRe = /<(\/?)([A-Za-z_][\w:.-]*)((?:"[^"]*"|'[^']*'|[^>"'])*)>/g;
  let m;
  let roots = 0;
  while ((m = tagRe.exec(stripped)) !== null) {
    const closing = m[1] === '/';
    const name = m[2];
    const attrs = m[3] || '';
    if (!closing && /\/\s*$/.test(attrs)) continue; // balise auto-fermante
    if (closing) {
      const open = stack.pop();
      if (open !== name) {
        throw new Error(`config.xml: balise </${name}> sans ouverture correspondante (sommet de pile: ${open ? '<' + open + '>' : 'aucune'})`);
      }
      if (stack.length === 0) roots++;
    } else {
      stack.push(name);
    }
  }
  if (stack.length !== 0) throw new Error(`config.xml: balise(s) non fermée(s): ${stack.join(', ')}`);
  if (roots !== 1) throw new Error(`config.xml: le document doit avoir exactement un élément racine (trouvé: ${roots})`);

  // Version du <widget> alignée sur package.json
  const widgetMatch = cfg.match(/<widget\b[^>]*?\sversion="([^"]+)"/);
  if (!widgetMatch) throw new Error('config.xml: attribut version manquant sur la balise <widget>');
  const pkg = JSON.parse(fs.readFileSync(path.join(tizenDir, 'package.json'), 'utf8'));
  if (widgetMatch[1] !== pkg.version) {
    throw new Error(`config.xml: version du widget "${widgetMatch[1]}" différente de package.json "${pkg.version}"`);
  }
}

function validateApp() {
  const cfg = fs.readFileSync(path.join(tizenDir, 'config.xml'), 'utf8');
  validateConfigXml(cfg);
  if (!cfg.includes('tv-samsung')) throw new Error('config.xml missing tv-samsung profile');
  if (!cfg.includes('<access origin="*"')) throw new Error('config.xml missing wildcard network access');
  if (!fs.existsSync(path.join(tizenDir, 'index.html'))) throw new Error('index.html missing');
  if (!fs.existsSync(path.join(tizenDir, 'icon.png'))) throw new Error('icon.png missing');

  const jsDir = path.join(tizenDir, 'js');
  for (const f of fs.readdirSync(jsDir)) {
    if (!f.endsWith('.js')) continue;
    const src = fs.readFileSync(path.join(jsDir, f), 'utf8');
    new vm.Script(src, { filename: f });
  }
}

// Pure-JS CRC32 + ZIP builder (standard PKZIP 2.0, compatible with Samsung Tizen .wgt loader & SDB)
const CRC_TABLE = new Uint32Array(256);
for (let i = 0; i < 256; i++) {
  let c = i;
  for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
  CRC_TABLE[i] = c >>> 0;
}
function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) c = CRC_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

function createZipBuffer(entries) {
  const localParts = [];
  const centralParts = [];
  let offset = 0;

  for (const { name, data } of entries) {
    const nameBuf = Buffer.from(name, 'utf8');
    const crc = crc32(data);
    const compressed = zlib.deflateRawSync(data, { level: 9 });
    const useDeflate = compressed.length < data.length;
    const payload = useDeflate ? compressed : data;
    const method = useDeflate ? 8 : 0;

    const local = Buffer.alloc(30 + nameBuf.length);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(0, 6);
    local.writeUInt16LE(method, 8);
    local.writeUInt16LE(0, 10);
    local.writeUInt16LE(0x5421, 12);
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(payload.length, 18);
    local.writeUInt32LE(data.length, 22);
    local.writeUInt16LE(nameBuf.length, 26);
    local.writeUInt16LE(0, 28);
    nameBuf.copy(local, 30);

    const central = Buffer.alloc(46 + nameBuf.length);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(0, 8);
    central.writeUInt16LE(method, 10);
    central.writeUInt16LE(0, 12);
    central.writeUInt16LE(0x5421, 14);
    central.writeUInt32LE(crc, 16);
    central.writeUInt32LE(payload.length, 20);
    central.writeUInt32LE(data.length, 24);
    central.writeUInt16LE(nameBuf.length, 28);
    central.writeUInt16LE(0, 30);
    central.writeUInt16LE(0, 32);
    central.writeUInt16LE(0, 34);
    central.writeUInt16LE(0, 36);
    central.writeUInt32LE(0, 38);
    central.writeUInt32LE(offset, 42);
    nameBuf.copy(central, 46);

    localParts.push(local, payload);
    centralParts.push(central);
    offset += local.length + payload.length;
  }

  const centralBuf = Buffer.concat(centralParts);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(0, 4);
  eocd.writeUInt16LE(0, 6);
  eocd.writeUInt16LE(entries.length, 8);
  eocd.writeUInt16LE(entries.length, 10);
  eocd.writeUInt32LE(centralBuf.length, 12);
  eocd.writeUInt32LE(offset, 16);
  eocd.writeUInt16LE(0, 20);

  return Buffer.concat([...localParts, centralBuf, eocd]);
}

function collectWgtEntries() {
  const include = ['config.xml', 'index.html', 'icon.png', 'css', 'js', 'fonts'];
  const entries = [];
  function walk(rel) {
    const abs = path.join(tizenDir, rel);
    if (!fs.existsSync(abs)) return;
    const st = fs.statSync(abs);
    if (st.isDirectory()) {
      for (const child of fs.readdirSync(abs).sort()) {
        walk(path.join(rel, child));
      }
    } else {
      entries.push({ name: rel.replace(/\\/g, '/'), data: fs.readFileSync(abs) });
    }
  }
  for (const item of include) walk(item);
  return entries;
}

const version = readRootVersion();
syncAssets(version);
validateApp();

if (process.argv.includes('--sync-only')) {
  console.log(`Synced Samsung Tizen assets for v${version}`);
  process.exit(0);
}

fs.mkdirSync(distDir, { recursive: true });
const entries = collectWgtEntries();
const zipBuf = createZipBuffer(entries);
const versionedPath = path.join(distDir, `MonCloudi-${version}-samsung-tizen.wgt`);
const evergreenPath = path.join(distDir, 'MonCloudi-samsung-tizen.wgt');
fs.writeFileSync(versionedPath, zipBuf);
fs.writeFileSync(evergreenPath, zipBuf);

console.log(`Built ${path.basename(versionedPath)} (${(zipBuf.length / 1024).toFixed(1)} KB, ${entries.length} files)`);
