// IDEaz service worker.
//  - App shell (html, js, wasm, manifest, icons): cache-first, refreshed in the
//    background, so the installed PWA starts offline.
//  - /preview/<project>/<path>: served from the project store (OPFS / IndexedDB)
//    via ideaz-fs.js, so the preview iframe loads real relative URLs.
//  - Everything else (AI APIs, the relay, GitHub): straight to the network,
//    never cached.
importScripts('ideaz-fs.js');

const CACHE = 'ideaz-shell-v1';
const SHELL = [
  './', 'index.html', 'manifest.webmanifest', 'ideaz.js', 'ideaz.wasm',
  'ideaz-fs.js', 'ideaz-platform.js', 'icons/icon-192.png', 'icons/icon-512.png', 'icons/icon-maskable-512.png',
];

self.addEventListener('install', event => {
  event.waitUntil(
    caches.open(CACHE)
      // Individual adds: a missing optional file must not abort the install.
      .then(c => Promise.all(SHELL.map(u => c.add(u).catch(() => undefined))))
      .then(() => self.skipWaiting()),
  );
});

self.addEventListener('activate', event => {
  event.waitUntil(
    caches.keys()
      .then(keys => Promise.all(keys.filter(k => k !== CACHE).map(k => caches.delete(k))))
      .then(() => self.clients.claim()),
  );
});

const TYPES = {
  html: 'text/html', css: 'text/css', js: 'text/javascript', mjs: 'text/javascript', json: 'application/json',
  svg: 'image/svg+xml', png: 'image/png', jpg: 'image/jpeg', jpeg: 'image/jpeg', gif: 'image/gif', webp: 'image/webp',
  txt: 'text/plain', md: 'text/plain', ico: 'image/x-icon', webmanifest: 'application/manifest+json',
};

async function servePreview(url) {
  const scope = new URL(self.registration.scope);
  const rel = decodeURIComponent(url.pathname.slice(scope.pathname.length + 'preview/'.length));
  let path = rel.endsWith('/') || rel === '' ? rel + 'index.html' : rel;
  try {
    let blob = await self.IdeazFs.readBlob(path);
    if (!blob) return new Response('Not found in project: ' + path, { status: 404, headers: { 'content-type': 'text/plain' } });
    const ext = path.slice(path.lastIndexOf('.') + 1).toLowerCase();
    if (ext === 'html' || ext === 'htm') {
      const dir = path.includes('/') ? path.slice(0, path.lastIndexOf('/')) : '';
      blob = new Blob([await self.IdeazFs.inlineHtml(dir, await blob.text())]);
    }
    return new Response(blob, {
      headers: {
        'content-type': (TYPES[ext] || 'application/octet-stream') + (/^(html|css|js|mjs|json|txt|md|svg)$/.test(ext) ? '; charset=utf-8' : ''),
        'cache-control': 'no-store',
        // The project is untrusted code: keep it in an opaque origin even if the
        // iframe's own sandbox attribute is ever dropped.
        'content-security-policy': 'sandbox allow-scripts allow-forms allow-modals',
      },
    });
  } catch (e) {
    return new Response('Preview error: ' + e.message, { status: 500, headers: { 'content-type': 'text/plain' } });
  }
}

self.addEventListener('fetch', event => {
  const req = event.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return; // APIs, relay, GitHub: network only.
  const scopePath = new URL(self.registration.scope).pathname;
  if (url.pathname.startsWith(scopePath + 'preview/')) {
    event.respondWith(servePreview(url));
    return;
  }
  event.respondWith(
    caches.open(CACHE).then(async cache => {
      const hit = await cache.match(req, { ignoreSearch: true });
      const fresh = fetch(req).then(res => {
        if (res.ok && res.type === 'basic') cache.put(req, res.clone());
        return res;
      }).catch(() => undefined);
      if (hit) { event.waitUntil(fresh); return hit; }
      const res = await fresh;
      return res || new Response('Offline', { status: 503 });
    }),
  );
});
