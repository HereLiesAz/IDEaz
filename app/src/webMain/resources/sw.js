// IDEaz service worker.
//
// App shell: one immutable cache per build, `ideaz-shell-<version>`. The build
// (`stampPwaShell` in app/build.gradle.kts) replaces the version placeholder below
// with a hash of every shipped file and writes shell.json listing them.
//  - install precaches the whole list with cache.addAll, which is atomic: either
//    every file lands or the install fails and the previous worker keeps serving.
//  - activate deletes older shell caches only after checking the new one is
//    complete.
//  - fetch serves shell files from this worker's own cache version only, so a
//    page never gets index.html from one build and the wasm from another. Misses
//    go to the network and are not written back.
// /preview/<project>/<path> is served from the project store (OPFS / IndexedDB).
// Everything else (AI APIs, the relay, GitHub) goes straight to the network.
importScripts('ideaz-fs.js');

const VERSION = '__IDEAZ_SHELL_VERSION__';
const CACHE = 'ideaz-shell-' + VERSION;
const PREFIX = 'ideaz-shell-';

async function shellList() {
  const res = await fetch('shell.json?v=' + VERSION, { cache: 'no-store' });
  if (!res.ok) throw new Error('shell.json: HTTP ' + res.status);
  const manifest = await res.json();
  if (manifest.version !== VERSION) throw new Error('shell.json is from another build');
  return ['./'].concat(manifest.files);
}

self.addEventListener('install', event => {
  event.waitUntil((async () => {
    const files = await shellList();
    const requests = files.map(f => new Request(f, { cache: 'reload' }));
    await caches.delete(CACHE); // a half-written cache from an earlier failed attempt
    const cache = await caches.open(CACHE);
    try {
      await cache.addAll(requests);
    } catch (e) {
      await caches.delete(CACHE);
      throw e;
    }
    await self.skipWaiting();
  })());
});

self.addEventListener('activate', event => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE);
    const files = await shellList();
    const present = await Promise.all(files.map(f => cache.match(f)));
    if (present.some(r => !r)) throw new Error('Shell cache incomplete; keeping older caches');
    const keys = await caches.keys();
    await Promise.all(keys.filter(k => k.startsWith(PREFIX) && k !== CACHE).map(k => caches.delete(k)));
    await self.clients.claim();
  })());
});

const TYPES = {
  html: 'text/html', css: 'text/css', js: 'text/javascript', mjs: 'text/javascript', json: 'application/json',
  svg: 'image/svg+xml', png: 'image/png', jpg: 'image/jpeg', jpeg: 'image/jpeg', gif: 'image/gif', webp: 'image/webp',
  txt: 'text/plain', md: 'text/plain', ico: 'image/x-icon', webmanifest: 'application/manifest+json',
};

async function servePreview(url) {
  const scope = new URL(self.registration.scope);
  const rel = decodeURIComponent(url.pathname.slice(scope.pathname.length + 'preview/'.length));
  const path = rel.endsWith('/') || rel === '' ? rel + 'index.html' : rel;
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
        // The project is untrusted code: keep it in an opaque origin.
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
  event.respondWith((async () => {
    const cache = await caches.open(CACHE);
    const hit = await cache.match(req, { ignoreSearch: true });
    return hit || fetch(req);
  })());
});
