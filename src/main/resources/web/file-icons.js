(function () {
  const ICON_BASE = 'icons/';

  const NAME_ICON = {
    '.console_history': 'console_history.svg',
  };

  const EXT_ICON = {
    yaml: 'gear.svg', yml: 'gear.svg', properties: 'gear.svg', conf: 'gear.svg', ini: 'gear.svg', toml: 'gear.svg',

    json: 'json.svg', jsonc: 'jsonc.svg', json5: 'json5.svg',

    html: 'tags.svg', htm: 'tags.svg', jsx: 'tags.svg', tsx: 'tags.svg',

    xml: 'xml.svg',

    py: 'python.svg', pyw: 'python.svg',
    java: 'java.svg',
    lua: 'lua.svg',
    js: 'js.svg', mjs: 'js.svg', cjs: 'js.svg',
    ts: 'ts.svg',

    exe: 'executable.svg', dmg: 'executable.svg', deb: 'executable.svg', jar: 'executable.svg', msi: 'executable.svg',

    zip: 'archive.svg', tar: 'archive.svg', tgz: 'archive.svg', gz: 'archive.svg', '7z': 'archive.svg',

    dat: 'dat.svg', dat_old: 'dat_old.svg',

    lock: 'lock.svg',

    md: 'md.svg', markdown: 'md.svg',
    txt: 'txt.svg',

    key: 'key.svg', pem: 'cert.svg', crt: 'cert.svg', cer: 'cert.svg', csr: 'cert.svg',

    log: 'log.svg',

    env: 'env.svg',
  };

  function extensionOf(name) {
    const lower = name.toLowerCase();
    if (lower.endsWith('.tar.gz')) return 'tar.gz';
    const dot = lower.lastIndexOf('.');
    return dot === -1 ? '' : lower.slice(dot + 1);
  }

  function iconFileFor(name) {
    const lower = name.toLowerCase();
    if (NAME_ICON[lower]) return NAME_ICON[lower];
    if (EXT_ICON[lower.replace(/^\./, '')]) return EXT_ICON[lower.replace(/^\./, '')];
    const ext = extensionOf(name);
    if (ext === 'tar.gz') return 'archive.svg';
    return EXT_ICON[ext] || null;
  }

  function render(name, isDirectory) {
    if (isDirectory) {
      return `<img class="file-icon-img" src="${ICON_BASE}folder-closed.svg" alt="">`;
    }
    const icon = iconFileFor(name);
    if (icon) {
      return `<img class="file-icon-img" src="${ICON_BASE}${icon}" alt="">`;
    }
    return `<span class="icon icon-file"></span>`;
  }

  function renderUp() {
    return `<img class="file-icon-img" src="${ICON_BASE}folder-open.svg" alt="">`;
  }

  window.FileIcons = { render, renderUp };
})();
