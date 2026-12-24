// An old Maker has to turn itself into the newest released one. Usage: node tests/update.js path\\to\\old\\Maker.exe
const { spawn } = require('child_process'), fs = require('fs'), path = require('path'), os = require('os'), assert = require('assert');
const exe = path.resolve(process.argv[2]), sum = () => { try { return require('crypto').createHash('sha256').update(fs.readFileSync(exe)).digest('hex'); } catch { return ''; } }, nap = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  const token = process.env.GH_TOKEN, l = await (await fetch('https://api.github.com/repos/Expstudiooficial/Atlarilicos/releases?per_page=40', { headers: token ? { Authorization: `Bearer ${token}` } : {} })).json();
  const r = l.filter(r => !r.draft && !r.prerelease && /^maker-v[\d.]+$/.test(r.tag_name)).sort((a, b) => b.tag_name.localeCompare(a.tag_name, 'en', { numeric: true }))[0], want = r.assets.find(a => a.name === 'Maker.exe').digest.replace('sha256:', '');
  assert.notEqual(sum(), want);
  // GitHub sometimes refuses computers that share an address, so there are a few tries.
  for (let k = 0; k < 4 && sum() !== want; k++) { const p = spawn(exe, [], { stdio: 'inherit' }); for (let i = 0; i < 40 && sum() !== want; i++) await nap(1000); await nap(1500); p.kill(); await nap(1500); }
  assert.equal(sum(), want, 'the old program did not become the released one'); console.log('ok   an old Maker turns into ' + r.tag_name + ' by itself');
  const p = spawn(exe, [], { stdio: 'inherit' }); let gone = null; p.on('exit', c => gone = c); await nap(6000); assert.equal(gone, null); p.kill(); console.log('ok   and it starts');
})().catch(e => { console.error(e); process.exit(1); });
