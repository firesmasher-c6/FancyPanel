(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const PERM_RANK = { REGULAR: 0, STAFF: 1, DEV: 2, OWNER: 3 };

  let editor = null;

  function getFilePathFromUrl() {
    const prefix = '/editor/files/';
    const path = decodeURI(location.pathname);
    if (!path.startsWith(prefix)) return null;
    const rest = path.slice(prefix.length).replace(/^\/+/, '');
    return rest || null;
  }

  function guessLanguage(path) {
    const ext = path.split('.').pop().toLowerCase();
    const map = {
      yml: 'yaml', yaml: 'yaml', json: 'json', js: 'javascript', ts: 'typescript',
      java: 'java', xml: 'xml', html: 'html', css: 'css', md: 'markdown',
      properties: 'ini', txt: 'plaintext', log: 'plaintext', sh: 'shell',
    };
    return map[ext] || 'plaintext';
  }

  async function api(path, options = {}) {
    const res = await fetch(path, {
      credentials: 'same-origin',
      headers: options.body ? { 'Content-Type': 'application/json' } : {},
      ...options,
    });
    let json = null;
    try { json = await res.json(); } catch (e) { /* not json, fine */ }
    if (!res.ok) {
      const err = new Error((json && json.error) || `Request failed (${res.status})`);
      err.status = res.status;
      throw err;
    }
    return json;
  }

  function showEmpty(message, showLoginLink) {
    $('ed-monaco').classList.add('hidden');
    const empty = $('ed-empty');
    empty.classList.remove('hidden');
    empty.innerHTML = `<div>${message}</div>` + (showLoginLink ? '<a href="/">Go to the login screen</a>' : '');
  }

  function ensureMonaco() {
    return new Promise((resolve) => {
      require.config({ paths: { vs: 'https://cdnjs.cloudflare.com/ajax/libs/monaco-editor/0.49.0/min/vs' } });
      require(['vs/editor/editor.main'], () => {
        editor = monaco.editor.create($('ed-monaco'), {
          value: '',
          language: 'plaintext',
          theme: 'vs-dark',
          automaticLayout: true,
          minimap: { enabled: false },
        });
        resolve();
      });
    });
  }

  async function save(path) {
    const btn = $('ed-save');
    btn.disabled = true;
    btn.textContent = 'Saving…';
    try {
      await api('/api/files/write', {
        method: 'POST',
        body: JSON.stringify({ path, content: editor.getValue() }),
      });
      $('ed-status').textContent = 'Saved just now';
    } catch (e) {
      await FPModal.alert('Could not save: ' + e.message);
    } finally {
      btn.disabled = false;
      btn.textContent = 'Save';
    }
  }

  (async () => {
    const path = getFilePathFromUrl();
    if (!path) {
      $('ed-name').textContent = 'No file selected';
      showEmpty('This page opens a specific file, e.g. <code>/editor/files/server.properties</code>.', false);
      if (window.BootLoading) window.BootLoading.hide();
      return;
    }

    let session;
    try {
      session = await api('/api/session');
    } catch (e) {
      $('ed-name').textContent = path;
      showEmpty("You're not logged in. Log in on the main panel, then reopen this tab.", true);
      if (window.BootLoading) window.BootLoading.hide();
      return;
    }

    $('ed-name').textContent = path;
    $('ed-status').textContent = `Signed in as ${session.username} (${session.permission})`;

    const canWrite = (PERM_RANK[session.permission] ?? 0) >= PERM_RANK.STAFF;

    let content;
    try {
      const result = await api(`/api/files/read?path=${encodeURIComponent(path)}`);
      content = result.content;
    } catch (e) {
      showEmpty('Could not open this file: ' + e.message + ' (binary files and files over 5 MiB can\'t be opened in the editor)', false);
      if (window.BootLoading) window.BootLoading.hide();
      return;
    }

    $('ed-monaco').classList.remove('hidden');
    await ensureMonaco();
    monaco.editor.setModelLanguage(editor.getModel(), guessLanguage(path));
    editor.setValue(content);

    if (canWrite) {
      $('ed-save').disabled = false;
      $('ed-save').addEventListener('click', () => save(path));
      editor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyS, () => save(path));
    } else {
      $('ed-save').title = 'Your permission tier can\'t save changes';
      $('ed-status').textContent += ' · read-only';
    }

    if (window.BootLoading) window.BootLoading.hide();
  })();
})();