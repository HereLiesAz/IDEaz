// IDEaz browser platform glue called from Kotlin/Wasm (see webMain/.../WebPlatform.kt).
(function (root) {
  'use strict';

  // ---------- Credential store ----------
  // Secrets are encrypted with AES-GCM (256-bit, fresh 96-bit IV per write) under a
  // CryptoKey generated with extractable=false and kept in IndexedDB. Script on this
  // origin can still ask WebCrypto to decrypt with it - so this protects against the
  // key being copied out (exports, disk dumps of the raw secret), NOT against XSS on
  // this origin, and it is not hardware-backed. See docs/web.md.
  function open() {
    return new Promise((resolve, reject) => {
      const r = indexedDB.open('ideaz-secure', 1);
      r.onupgradeneeded = () => { r.result.createObjectStore('keys'); r.result.createObjectStore('secrets'); };
      r.onsuccess = () => resolve(r.result);
      r.onerror = () => reject(r.error);
    });
  }
  function op(store, mode, fn) {
    return open().then(db => new Promise((resolve, reject) => {
      const tx = db.transaction(store, mode);
      const r = fn(tx.objectStore(store));
      tx.oncomplete = () => resolve(r && r.result);
      tx.onerror = () => reject(tx.error);
    }));
  }
  // Get-or-create, atomically. Two first saves (overlapping calls, or two tabs) used to each
  // generate a key and overwrite 'master', leaving one value encrypted under a lost key.
  // A candidate is generated outside the transaction (IndexedDB transactions can't span
  // awaits); inside one readwrite transaction a stored key wins and the candidate is only
  // added when none exists. Within a page, callers share one promise.
  let masterKeyPromise = null;
  function masterKey() {
    if (!masterKeyPromise) masterKeyPromise = loadOrCreateMasterKey().catch(e => { masterKeyPromise = null; throw e; });
    return masterKeyPromise;
  }
  async function loadOrCreateMasterKey() {
    const existing = await op('keys', 'readonly', s => s.get('master'));
    if (existing) return existing;
    const candidate = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
    const db = await open();
    return new Promise((resolve, reject) => {
      const tx = db.transaction('keys', 'readwrite');
      const store = tx.objectStore('keys');
      let winner = null;
      const read = store.get('master');
      read.onsuccess = () => {
        if (read.result) { winner = read.result; return; }
        winner = candidate;
        store.add(candidate, 'master');
      };
      tx.oncomplete = () => resolve(winner);
      // Another tab committed first: add() fails and aborts, so re-read and use its key.
      tx.onabort = () => op('keys', 'readonly', s => s.get('master')).then(k => k ? resolve(k) : reject(tx.error), reject);
    });
  }
  const enc = new TextEncoder(), dec = new TextDecoder();

  root.IdeazCredentials = {
    async put(name, value) {
      if (value == null || value === '') { await op('secrets', 'readwrite', s => s.delete(name)); return; }
      const key = await masterKey();
      const iv = crypto.getRandomValues(new Uint8Array(12));
      const ct = await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, key, enc.encode(value));
      await op('secrets', 'readwrite', s => s.put({ iv, ct }, name));
    },
    async get(name) {
      const row = await op('secrets', 'readonly', s => s.get(name));
      if (!row) return null;
      const key = await masterKey();
      try { return dec.decode(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: row.iv }, key, row.ct)); }
      catch (e) { return null; }
    },
    async keyIsExtractable() { return (await masterKey()).extractable; },
  };

  // ---------- Preview iframe ----------
  // Compose for Web draws to a canvas, so the preview is a real <iframe> laid over
  // the canvas at the rectangle Compose reserves for it.
  //
  // Project code is untrusted and must never run in IDEaz's origin (it would see
  // the credential store). Two ways in, both opaque-origin:
  //  - service worker (normal): /preview/<project>/index.html, served from storage
  //    with `Content-Security-Policy: sandbox allow-scripts ...`. The iframe itself
  //    carries no sandbox attribute because a sandboxed iframe's navigation skips
  //    the service worker in Chromium.
  //  - srcdoc (no worker controlling the page yet, e.g. first visit): the same
  //    inlined HTML with the iframe's sandbox attribute set.
  let frame = null;
  function ensureFrame() {
    if (frame) return frame;
    frame = document.createElement('iframe');
    frame.id = 'ideaz-preview';
    frame.title = 'Project preview';
    Object.assign(frame.style, { position: 'fixed', border: '1px solid #444', background: '#fff', zIndex: 10, display: 'none' });
    document.body.appendChild(frame);
    return frame;
  }
  root.IdeazPreview = {
    async show(project, x, y, w, h, bust) {
      const f = ensureFrame();
      Object.assign(f.style, { left: x + 'px', top: y + 'px', width: w + 'px', height: h + 'px', display: 'block' });
      const viaWorker = !!(navigator.serviceWorker && navigator.serviceWorker.controller);
      const key = project + '#' + bust + '#' + viaWorker;
      if (f.dataset.key === key) return;
      f.dataset.key = key;
      f.dataset.mode = viaWorker ? 'service-worker' : 'srcdoc';
      if (viaWorker) {
        f.removeAttribute('sandbox');
        f.removeAttribute('srcdoc');
        f.src = new URL('preview/' + encodeURIComponent(project) + '/index.html?v=' + bust, document.baseURI).href;
      } else {
        const html = (await root.IdeazFs.read(project + '/index.html')) || '<p>This project has no index.html.</p>';
        f.setAttribute('sandbox', 'allow-scripts allow-forms allow-modals');
        f.removeAttribute('src');
        f.srcdoc = await root.IdeazFs.inlineHtml(project, html);
      }
    },
    hide() { if (frame) frame.style.display = 'none'; },
  };
})(globalThis);
