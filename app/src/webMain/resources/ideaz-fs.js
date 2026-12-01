// IDEaz browser project storage. Loaded by the page (<script>) and by the
// service worker (importScripts), so both see the same files: the page edits
// them, the worker serves them to the preview iframe under /preview/.
//
// Primary backend: the Origin Private File System (navigator.storage.getDirectory()).
// Fallback: an IndexedDB object store keyed by path, used when OPFS or
// FileSystemFileHandle.createWritable() is missing (older Safari, some
// private-browsing modes, worker contexts without OPFS).
(function (root) {
  'use strict';
  const ROOT_DIR = 'ideaz-projects';

  function norm(path) {
    const parts = String(path || '').replace(/\\/g, '/').split('/').filter(p => p && p !== '.');
    if (parts.some(p => p === '..')) throw new Error('Path escapes the project store: ' + path);
    return parts;
  }

  // ---------- OPFS ----------
  const opfs = {
    name: 'opfs',
    async root() {
      const top = await navigator.storage.getDirectory();
      return top.getDirectoryHandle(ROOT_DIR, { create: true });
    },
    async dir(parts, create) {
      let d = await this.root();
      for (const p of parts) d = await d.getDirectoryHandle(p, { create });
      return d;
    },
    async read(path) {
      const parts = norm(path);
      try {
        const d = await this.dir(parts.slice(0, -1), false);
        const fh = await d.getFileHandle(parts[parts.length - 1]);
        return await (await fh.getFile()).text();
      } catch (e) { return null; }
    },
    async readBlob(path) {
      const parts = norm(path);
      try {
        const d = await this.dir(parts.slice(0, -1), false);
        const fh = await d.getFileHandle(parts[parts.length - 1]);
        return await fh.getFile();
      } catch (e) { return null; }
    },
    async write(path, text) {
      const parts = norm(path);
      const d = await this.dir(parts.slice(0, -1), true);
      const fh = await d.getFileHandle(parts[parts.length - 1], { create: true });
      const w = await fh.createWritable();
      await w.write(text);
      await w.close();
    },
    async list(path) {
      const parts = norm(path);
      let d;
      try { d = await this.dir(parts, false); } catch (e) { return []; }
      const out = [];
      for await (const [name, h] of d.entries()) {
        out.push({ name, path: parts.concat(name).join('/'), isDirectory: h.kind === 'directory' });
      }
      return out;
    },
    async remove(path) {
      const parts = norm(path);
      if (!parts.length) return;
      try {
        const d = await this.dir(parts.slice(0, -1), false);
        await d.removeEntry(parts[parts.length - 1], { recursive: true });
      } catch (e) { /* absent */ }
    },
    async mkdirs(path) { await this.dir(norm(path), true); },
  };

  // ---------- IndexedDB fallback ----------
  function idbOpen() {
    return new Promise((resolve, reject) => {
      const req = indexedDB.open('ideaz-files', 1);
      req.onupgradeneeded = () => req.result.createObjectStore('files', { keyPath: 'path' });
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
  }
  function idbTx(mode, fn) {
    return idbOpen().then(db => new Promise((resolve, reject) => {
      const tx = db.transaction('files', mode);
      const store = tx.objectStore('files');
      let result;
      Promise.resolve(fn(store, r => { result = r; })).catch(reject);
      tx.oncomplete = () => resolve(result);
      tx.onerror = () => reject(tx.error);
    }));
  }
  function req(r) { return new Promise((res, rej) => { r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error); }); }
  const idb = {
    name: 'indexeddb',
    async read(path) {
      const p = norm(path).join('/');
      return idbTx('readonly', async (s, set) => { const v = await req(s.get(p)); set(v && !v.isDirectory ? v.text : null); });
    },
    async readBlob(path) {
      const t = await this.read(path);
      return t == null ? null : new Blob([t]);
    },
    async mkdirs(path) {
      const parts = norm(path);
      await idbTx('readwrite', s => {
        for (let i = 1; i <= parts.length; i++) s.put({ path: parts.slice(0, i).join('/'), isDirectory: true });
      });
    },
    async write(path, text) {
      const parts = norm(path);
      await this.mkdirs(parts.slice(0, -1).join('/'));
      await idbTx('readwrite', s => { s.put({ path: parts.join('/'), isDirectory: false, text: String(text) }); });
    },
    async all() { return idbTx('readonly', async (s, set) => set(await req(s.getAll()))); },
    async list(path) {
      const prefix = norm(path).join('/');
      const rows = await this.all();
      return rows.filter(r => {
        const parent = r.path.includes('/') ? r.path.slice(0, r.path.lastIndexOf('/')) : '';
        return parent === prefix && r.path !== prefix;
      }).map(r => ({ name: r.path.slice(r.path.lastIndexOf('/') + 1), path: r.path, isDirectory: !!r.isDirectory }));
    },
    async remove(path) {
      const p = norm(path).join('/');
      if (!p) return;
      const rows = await this.all();
      await idbTx('readwrite', s => {
        for (const r of rows) if (r.path === p || r.path.startsWith(p + '/')) s.delete(r.path);
      });
    },
  };

  let chosen = null;
  async function backend() {
    if (chosen) return chosen;
    try {
      if (root.navigator && navigator.storage && navigator.storage.getDirectory &&
          root.FileSystemFileHandle && 'createWritable' in FileSystemFileHandle.prototype) {
        await opfs.root();
        chosen = opfs;
        return chosen;
      }
    } catch (e) { /* fall through */ }
    chosen = idb;
    return chosen;
  }

  function sortEntries(list) {
    return list.sort((a, b) => (a.isDirectory === b.isDirectory ? a.name.localeCompare(b.name) : (a.isDirectory ? -1 : 1)));
  }

  // The preview runs in an opaque origin (CSP sandbox), and Chromium does not
  // route an opaque-origin document's subresource requests through the service
  // worker. So local stylesheets and scripts are inlined into the HTML before it
  // is served. Absolute URLs (https:, //cdn) are left alone and load normally.
  // dir: the HTML file's directory in the store, e.g. "demo-site".
  const LOCAL = /^(?![a-z][a-z0-9+.-]*:|\/\/|#)/i;
  function join(dir, rel) { return norm(dir + '/' + rel.split(/[?#]/)[0]).join('/'); }
  async function inlineHtml(dir, html) {
    const read = async rel => { try { return await (await backend()).read(join(dir, rel)); } catch (e) { return null; } };
    const links = [...html.matchAll(/<link\b[^>]*\brel=["']?stylesheet["']?[^>]*>/gi)];
    for (const m of links) {
      const href = (m[0].match(/\bhref=["']([^"']+)["']/i) || [])[1];
      if (!href || !LOCAL.test(href)) continue;
      const css = await read(href);
      if (css != null) html = html.replace(m[0], () => '<style data-src="' + href + '">' + css.replace(/<\/style/gi, '<\\/style') + '</style>');
    }
    const scripts = [...html.matchAll(/<script\b([^>]*)\bsrc=["']([^"']+)["']([^>]*)>\s*<\/script>/gi)];
    // `defer` does nothing on an inline classic script, so a deferred script inlined in
    // place would run before the body exists. Deferred scripts run after parsing, in
    // document order: move them, in order, to the end of <body>. (Module scripts are
    // deferred even when inline, so they stay put.)
    const deferred = [];
    for (const m of scripts) {
      if (!LOCAL.test(m[2])) continue;
      const js = await read(m[2]);
      if (js == null) continue;
      const attrs = m[1] + m[3];
      const tag = '<script' + attrs + ' data-src="' + m[2] + '">' + js.replace(/<\/script/gi, '<\\/script') + '</script>';
      const isModule = /\btype=["']?module\b/i.test(attrs);
      if (!isModule && /\bdefer\b/i.test(attrs)) {
        html = html.replace(m[0], () => '');
        deferred.push(tag);
      } else {
        html = html.replace(m[0], () => tag);
      }
    }
    if (deferred.length) {
      const block = deferred.join('\n');
      html = /<\/body>/i.test(html) ? html.replace(/<\/body>/i, () => block + '\n</body>') : html + '\n' + block;
    }
    return html;
  }

  root.IdeazFs = {
    inlineHtml,
    backendName: async () => (await backend()).name,
    read: async p => (await backend()).read(p),
    readBlob: async p => (await backend()).readBlob(p),
    write: async (p, t) => (await backend()).write(p, t),
    list: async p => JSON.stringify(sortEntries(await (await backend()).list(p))),
    remove: async p => (await backend()).remove(p),
    mkdirs: async p => (await backend()).mkdirs(p),
    // For tests: force the fallback.
    _forceIndexedDb: () => { chosen = idb; },
  };
})(typeof self !== 'undefined' ? self : globalThis);
