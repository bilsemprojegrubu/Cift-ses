// Siteyi gerçek Chromium'da uçtan uca dener.
// Kurulum: PulseAudio'da 3 sanal ses cihazı (varsayilan, kulaklik1, kulaklik2), Xvfb sanal ekran.
// Ton sekmesi "varsayilan"a çalar; site sesi yakalayıp Kulaklik1 ve Kulaklik2'ye verir;
// her cihazın çıkışı ayrı kaydedilip gerçekten ses gidiyor mu ölçülür.
const { chromium } = require('playwright');
const { execFileSync, spawn } = require('child_process');
const base = process.argv[2] || 'http://localhost:8765';
let fails = 0;
const pass = (m) => console.log('PASS: ' + m);
const fail = (m) => { console.log('FAIL: ' + m); fails++; };

// Bir ses cihazının çıkışını 1 sn kaydedip ses seviyesini (RMS, 0-1) döndürür.
function sinkLevel(sink) {
  let raw;
  try {
    raw = execFileSync('timeout', ['1', 'parec', '-d', sink + '.monitor', '--format=s16le', '--rate=44100', '--channels=2', '--raw'], { maxBuffer: 1 << 24 });
  } catch (e) { raw = e.stdout || Buffer.alloc(0); }   // timeout ile bitince çıkış kodu sıfır değil
  let sum = 0, n = 0;
  for (let i = 0; i + 1 < raw.length; i += 2) { const v = raw.readInt16LE(i) / 32768; sum += v * v; n++; }
  return n ? Math.sqrt(sum / n) : 0;
}

// İki cihazın çıkışını aynı anda kaydeder, bip başlangıçlarını bulur, aradaki farkı (ms) döndürür.
function recordRaw(sink, sec) {
  return new Promise((res) => {
    const chunks = [];
    const p = spawn('parec', ['-d', sink + '.monitor', '--format=s16le', '--rate=44100', '--channels=1', '--raw', '--latency-msec=5']);
    p.stdout.on('data', (d) => chunks.push(d));
    setTimeout(() => p.kill(), sec * 1000);
    p.on('close', () => res(Buffer.concat(chunks)));
  });
}
function onsets(raw) {
  const win = 44; const out = []; let quiet = 0;   // ~1 ms pencereler
  for (let i = 0; i + win * 2 <= raw.length; i += win * 2) {
    let s = 0; for (let j = 0; j < win; j++) { const v = raw.readInt16LE(i + j * 2) / 32768; s += v * v; }
    const loud = Math.sqrt(s / win) > 0.05;
    if (loud && quiet > 100) out.push(i / 2 / 44.1);   // 100 ms sessizlikten sonra başlayan bip (ms)
    quiet = loud ? 0 : quiet + 1;
  }
  return out;
}
async function measureOffset() {
  const [a, b] = await Promise.all([recordRaw('varsayilan', 4), recordRaw('kulaklik1', 4)]);
  const oa = onsets(a), ob = onsets(b);
  const diffs = [];
  for (const t of oa) { const m = ob.find((u) => u >= t - 5 && u < t + 400); if (m !== undefined) diffs.push(m - t); }
  diffs.sort((x, y) => x - y);
  return { n: diffs.length, median: diffs.length ? diffs[Math.floor(diffs.length / 2)] : null, all: diffs.map((d) => Math.round(d)) };
}

(async () => {
  const browser = await chromium.launch({
    headless: false,   // tam Chromium (sekme ses yakalaması için), Xvfb altında
    args: ['--autoplay-policy=no-user-gesture-required', '--auto-select-tab-capture-source-by-title=Ton Testi'],
  });
  const ctx = await browser.newContext({ permissions: ['microphone'] });
  const ton = await ctx.newPage();
  await ton.goto(base + '/scripts/ton.html');
  const page = await ctx.newPage();
  const logs = [];
  page.on('pageerror', (e) => logs.push('HATA: ' + e.message));
  await page.goto(base + '/site/index.html');

  (await page.isHidden('#unsupported')) ? pass('Tarayıcı destekleniyor') : fail('Desteklenmiyor dendi');

  await page.click('#labels');
  await page.waitForTimeout(1500);
  const devs = await page.$$eval('#devices .dev span', (els) => els.map((e) => e.firstChild.textContent));
  console.log('   çıkışlar:', JSON.stringify(devs));
  const i1 = devs.findIndex((d) => d.includes('Kulaklik1'));
  const i2 = devs.findIndex((d) => d.includes('Kulaklik2'));
  (i1 >= 0 && i2 >= 0) ? pass('İki kulaklık adıyla listelendi') : fail('Kulaklık adları listelenmedi');

  const before1 = sinkLevel('kulaklik1'), before2 = sinkLevel('kulaklik2'), def = sinkLevel('varsayilan');
  console.log(`   başlamadan önce: varsayilan=${def.toFixed(3)} kulaklik1=${before1.toFixed(3)} kulaklik2=${before2.toFixed(3)}`);
  def > 0.01 ? pass('Ton sekmesi varsayılan cihaza çalıyor') : fail('Ton sekmesi ses üretmiyor');
  (before1 < 0.001 && before2 < 0.001) ? pass('Başlamadan önce kulaklıklar sessiz') : fail('Kulaklıklarda önceden ses var');

  await page.check(`#devices .dev input >> nth=${i1}`);
  await page.check(`#devices .dev input >> nth=${i2}`);
  if (process.env.SAFE === '1') await page.check('#safe');   // güvenli modu dene
  await page.click('#start');
  await page.waitForTimeout(3000);
  const level = await page.evaluate(() => window.__level || 0);
  console.log('   durum:', await page.textContent('#status'));
  console.log('   sayfadaki seviye:', level.toFixed(3), '|', await page.textContent('#latency'));
  level > 0.01 ? pass('Başka sekmenin sesi yakalandı') : fail('Ses yakalanmadı');

  const after1 = sinkLevel('kulaklik1'), after2 = sinkLevel('kulaklik2');
  console.log(`   çalışırken: kulaklik1=${after1.toFixed(3)} kulaklik2=${after2.toFixed(3)}`);
  after1 > 0.01 ? pass('Kulaklik1\'e gerçekten ses gidiyor') : fail('Kulaklik1\'e ses gitmiyor');
  after2 > 0.01 ? pass('Kulaklik2\'ye gerçekten ses gidiyor') : fail('Kulaklik2\'ye ses gitmiyor');

  await ton.evaluate(() => window.beepMode());
  await page.waitForTimeout(300);
  const off = await measureOffset();
  console.log('   ikinci kulaklığın gecikmesi (asıl sese göre):', JSON.stringify(off));
  (off.n >= 3) ? pass('Gecikme ölçüldü: ikinci kulaklık asıl sesten yaklaşık ' + Math.round(off.median) + ' ms geride') : fail('Gecikme ölçülemedi');

  await page.click('#stop');
  await page.waitForTimeout(800);
  const stop1 = sinkLevel('kulaklik1'), stop2 = sinkLevel('kulaklik2');
  console.log(`   durdurunca: kulaklik1=${stop1.toFixed(3)} kulaklik2=${stop2.toFixed(3)}`);
  (stop1 < 0.001 && stop2 < 0.001) ? pass('Durdurunca kulaklıklar sustu') : fail('Durdurunca ses kesilmedi');
  logs.length ? fail('Sayfa hatası: ' + logs.join(' | ')) : pass('Sayfada JavaScript hatası yok');

  await browser.close();
  console.log('== ÖZET: ' + fails + ' başarısız ==');
  process.exit(fails ? 1 : 0);
})().catch((e) => { console.log('FAIL: ' + e.message); process.exit(1); });
