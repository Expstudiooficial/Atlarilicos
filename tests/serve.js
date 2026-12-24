// A tiny file server for trying the screens in a browser.
const http = require('http'), fs = require('fs'), path = require('path');
const T = { html: 'text/html', js: 'text/javascript', css: 'text/css', wasm: 'application/wasm', webp: 'image/webp', svg: 'image/svg+xml' };
module.exports = port => new Promise(ok => { const root = path.join(__dirname, '../ui'); const s = http.createServer((q, r) => { const f = path.join(root, path.normalize(decodeURIComponent(q.url.split('?')[0])).replace(/^\/+$/, 'index.html')); if (!f.startsWith(root) || !fs.existsSync(f)) { r.writeHead(404); return r.end(); } r.writeHead(200, { 'content-type': T[f.split('.').pop()] || 'application/octet-stream' }); fs.createReadStream(f).pipe(r); }); s.listen(port, '127.0.0.1', () => ok(s)); });
if (require.main === module) module.exports(8123).then(() => console.log('http://127.0.0.1:8123'));
