(() => {
  'use strict';

  const state = {
    session: null,
    isOwner: false,
    currentPath: '.',
    openFile: null,
    editor: null,
    monacoReady: false,
    charts: { cpu: [], ram: [], tps: [] },
    pluginInstallVersions: [],
    pluginInstallProjectId: null,
    pluginConfirmHandler: null,
  };

  const $ = (id) => document.getElementById(id);

  async function api(path, options = {}) {
    const res = await fetch(path, {
      credentials: 'same-origin',
      headers: options.body ? { 'Content-Type': 'application/json' } : {},
      ...options,
    });
    let json = null;
    try { json = await res.json(); } catch (e) {  }
    if (!res.ok) {
      throw new Error((json && json.error) || `Request failed (${res.status})`);
    }
    return json;
  }

  function showApp() {
    $('login-screen').classList.add('hidden');
    $('app-screen').classList.remove('hidden');
    $('whoami-name').textContent = state.session.username;
    $('whoami-perm').textContent = state.session.permission;
    $('status-text').textContent = 'Connecting…';
    const initials = state.session.username.trim().slice(0, 2).toUpperCase() || '?';
    $('whoami-avatar').textContent = initials;
    $('whoami-avatar').title = state.session.username;
    $('account-card').title = state.session.username;
    applyPermissionUi();
    applyHashRoute();
    startStatsPolling();
    startConsoleStream();
    loadFileList('.');
    loadConsoleHistory();
  }

  const PERM_RANK = { REGULAR: 0, STAFF: 1, DEV: 2, OWNER: 3 };

  function applyPermissionUi() {
    const perm = state.session.permission;
    const rank = PERM_RANK[perm] ?? 0;
    state.isOwner = perm === 'OWNER';
    const consoleInputDisabled = rank < 2;
    $('console-input').disabled = consoleInputDisabled;
    $('console-send').disabled = consoleInputDisabled;
    ['btn-start', 'btn-restart', 'btn-kill', 'btn-start-2', 'btn-restart-2', 'btn-kill-2'].forEach(id => {
      $(id).disabled = rank < 2;
    });
    $('file-upload-btn').disabled = rank < 2;
    $('file-new-folder').disabled = rank < 1;
    $('file-new-file').disabled = rank < 1;
    $('file-from-url-btn').disabled = !state.isOwner;
    $('plugin-upload-btn').disabled = !state.isOwner;
    $('plugin-upload-btn').title = state.isOwner ? '' : 'Owner only';
    $('nav-section-admin').classList.toggle('hidden', perm !== 'OWNER');
    $('nav-software-btn').classList.toggle('hidden', !state.isOwner);
    $('nav-databases-btn').classList.toggle('hidden', !state.isOwner);
    $('nav-notifications-btn').classList.toggle('hidden', rank < 2);
    syncTaskbarPinned();
  }

  $('login-btn').addEventListener('click', doLogin);
  $('login-password').addEventListener('keydown', (e) => { if (e.key === 'Enter') doLogin(); });

  async function doLogin() {
    $('login-error').textContent = '';
    const username = $('login-username').value.trim();
    const password = $('login-password').value;
    if (!username) {
      $('login-error').textContent = "Enter your username.";
      return;
    }
    try {
      const result = await api('/api/login', { method: 'POST', body: JSON.stringify({ username, password }) });
      state.session = result;
      rememberCredentials(username, password);
      showApp();
    } catch (e) {
      $('login-error').textContent = e.message;
    }
  }

  $('logout-btn').addEventListener('click', async () => {
    await api('/api/logout', { method: 'POST' });
    forgetCredentials();
    location.reload();
  });

  const SIDEBAR_COLLAPSED_KEY = 'fp-sidebar-collapsed';
  const sidebarEl = $('app-sidebar');
  const sidebarToggleBtn = $('sidebar-toggle-btn');
  function setSidebarCollapsed(collapsed) {
    sidebarEl.classList.toggle('collapsed', collapsed);
    sidebarToggleBtn.title = collapsed ? 'Expand sidebar' : 'Collapse sidebar';
    sidebarToggleBtn.setAttribute('aria-label', sidebarToggleBtn.title);
    localStorage.setItem(SIDEBAR_COLLAPSED_KEY, collapsed ? '1' : '0');
  }
  setSidebarCollapsed(localStorage.getItem(SIDEBAR_COLLAPSED_KEY) === '1');
  sidebarToggleBtn.addEventListener('click', () => {
    setSidebarCollapsed(!sidebarEl.classList.contains('collapsed'));
  });

  const winStartBtn = $('win10-start-btn');
  function setStartMenuOpen(open) {
    sidebarEl.classList.toggle('start-menu-open', open);
    winStartBtn.setAttribute('aria-expanded', open ? 'true' : 'false');
  }
  winStartBtn.addEventListener('click', (e) => {
    e.stopPropagation();
    setStartMenuOpen(!sidebarEl.classList.contains('start-menu-open'));
  });
  winStartBtn.addEventListener('keydown', (e) => {
    if (e.key === 'Enter' || e.key === ' ') {
      e.preventDefault();
      setStartMenuOpen(!sidebarEl.classList.contains('start-menu-open'));
    }
  });
  document.addEventListener('click', (e) => {
    if (!sidebarEl.classList.contains('start-menu-open')) return;
    if (sidebarEl.contains(e.target)) return;
    setStartMenuOpen(false);
  });
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape') setStartMenuOpen(false);
  });
  document.querySelectorAll('.nav-btn').forEach(btn => {
    btn.addEventListener('click', () => setStartMenuOpen(false));
  });

  const THEME_COOKIE = 'fp-theme';

  function getCookie(name) {
    const m = document.cookie.match(new RegExp('(?:^|; )' + name + '=([^;]*)'));
    return m ? decodeURIComponent(m[1]) : null;
  }
  function setCookie(name, value) {
    document.cookie = `${name}=${encodeURIComponent(value)}; path=/; max-age=31536000; SameSite=Lax`;
  }

  const REMEMBER_USER_COOKIE = 'fnp_remember_user';
  const REMEMBER_PASS_COOKIE = 'fnp_remember_pass';

  function rememberCredentials(username, password) {
    setCookie(REMEMBER_USER_COOKIE, username);
    setCookie(REMEMBER_PASS_COOKIE, password);
  }

  function forgetCredentials() {
    document.cookie = `${REMEMBER_USER_COOKIE}=; path=/; max-age=0`;
    document.cookie = `${REMEMBER_PASS_COOKIE}=; path=/; max-age=0`;
  }

  async function tryAutoLogin() {
    const username = getCookie(REMEMBER_USER_COOKIE);
    const password = getCookie(REMEMBER_PASS_COOKIE);
    if (!username || password === null) return false;
    try {
      const result = await api('/api/login', { method: 'POST', body: JSON.stringify({ username, password }) });
      state.session = result;
      return true;
    } catch (e) {

      forgetCredentials();
      return false;
    }
  }

  function resolveTheme(choice) {
    if (choice === 'light' || choice === 'dark') return choice;
    const prefersLight = window.matchMedia && window.matchMedia('(prefers-color-scheme: light)').matches;
    return prefersLight ? 'light' : 'dark';
  }

  function applyTheme(choice) {
    document.documentElement.setAttribute('data-theme', resolveTheme(choice));
  }

  function getThemeChoice() {
    const saved = getCookie(THEME_COOKIE);
    return (saved === 'dark' || saved === 'light' || saved === 'system') ? saved : 'dark';
  }

  function setThemeChoice(choice) {
    setCookie(THEME_COOKIE, choice);
    applyTheme(choice);
    document.querySelectorAll('#theme-option-group .theme-option').forEach(btn => {
      btn.classList.toggle('active', btn.dataset.themeChoice === choice);
    });
  }

  if (window.matchMedia) {
    window.matchMedia('(prefers-color-scheme: light)').addEventListener('change', () => {
      if (getThemeChoice() === 'system') applyTheme('system');
    });
  }

  document.querySelectorAll('#theme-option-group .theme-option').forEach(btn => {
    btn.addEventListener('click', () => setThemeChoice(btn.dataset.themeChoice));
  });

  setThemeChoice(getThemeChoice());

  const THEME_CSS_COOKIE = 'fp-theme-css';
  const VALID_CSS_THEMES = ['default', 'windows10', 'windows7', 'pterodactyl'];
  const themeStylesheetEl = $('theme-stylesheet');

  function getCssTheme() {
    const saved = getCookie(THEME_CSS_COOKIE);
    return VALID_CSS_THEMES.includes(saved) ? saved : 'default';
  }

  function setCssTheme(name) {
    setCookie(THEME_CSS_COOKIE, name);
    themeStylesheetEl.setAttribute('href', `/assets/themes/${name}.css`);
    document.querySelectorAll('#theme-css-group .theme-option').forEach(btn => {
      btn.classList.toggle('active', btn.dataset.themeCss === name);
    });
  }

  document.querySelectorAll('#theme-css-group .theme-option').forEach(btn => {
    btn.addEventListener('click', () => setCssTheme(btn.dataset.themeCss));
  });

  setCssTheme(getCssTheme());

  document.querySelectorAll('.nav-section-label').forEach(btn => {
    btn.addEventListener('click', () => {
      if (sidebarEl.classList.contains('collapsed')) return;
      btn.closest('.nav-section').classList.toggle('collapsed');
    });
  });

  // --- Hash-based page routing -------------------------------------------
  // Maps internal tab ids (data-tab) to shareable/bookmarkable URL hashes.
  const TAB_TO_HASH = {
    'general': 'general',
    'console': 'console',
    'files': 'file-manager',
    'server-info': 'server-info',
    'startup': 'startup',
    'configuration': 'configuration',
    'plugin-installer': 'plugin-installer',
    'plugin-manager': 'plugin-manager',
    'software': 'software',
    'databases': 'sqlite',
    'notifications': 'notifications',
    'players': 'players',
    'subusers': 'sub-users',
    'activity': 'activity-manager',
    'themes': 'themes',
    'theme-mode': 'theme-mode',
  };
  const HASH_TO_TAB = Object.fromEntries(Object.entries(TAB_TO_HASH).map(([tab, hash]) => [hash, tab]));
  const DEFAULT_TAB = 'general';

  function tabLoaders(tab) {
    if (tab === 'players') loadPlayers();
    if (tab === 'server-info') loadServerInfo();
    if (tab === 'startup') loadStartupInfo();
    if (tab === 'configuration') loadConfigList();
    if (tab === 'plugin-manager') loadPluginManager();
    if (tab === 'plugin-installer') loadPluginManager();
    if (tab === 'subusers') loadSubUsers();
    if (tab === 'activity') loadActivity();
    if (tab === 'software') loadSoftwareList();
    if (tab === 'databases') loadDatabases();
    if (tab === 'notifications') loadNotifications();
  }

  // Returns true if the nav-btn for a tab exists and is not hidden by
  // permissions (either the button itself or its parent section is hidden).
  function isTabAccessible(tab) {
    const btn = document.querySelector(`.nav-btn[data-tab="${tab}"]`);
    if (!btn) return false;
    if (btn.classList.contains('hidden')) return false;
    const section = btn.closest('.nav-section');
    if (section && section.classList.contains('hidden')) return false;
    return true;
  }

  // Activates a tab in the UI without touching the URL hash (used when we're
  // reacting to a hash that already matches, or restoring on load).
  function activateTab(tab) {
    const btn = document.querySelector(`.nav-btn[data-tab="${tab}"]`);
    if (!btn) return false;
    document.querySelectorAll('.nav-btn').forEach(b => b.classList.remove('active'));
    document.querySelectorAll('.tab').forEach(t => t.classList.remove('active'));
    btn.classList.add('active');
    const section = btn.closest('.nav-section');
    if (section) section.classList.remove('collapsed');
    $('tab-' + tab).classList.add('active');
    tabLoaders(tab);
    syncTaskbarPinned();
    return true;
  }

  // Selects a tab, permission-checked, and reflects it in the URL hash.
  function selectTab(tab) {
    if (!isTabAccessible(tab)) tab = DEFAULT_TAB;
    const hash = '#' + (TAB_TO_HASH[tab] || DEFAULT_TAB);
    if (location.hash !== hash) {
      location.hash = hash;
      // The hashchange listener below will call activateTab().
      return;
    }
    activateTab(tab);
  }

  // Applies whatever tab the current URL hash points to (permission-checked).
  // Falls back to the default tab, correcting the URL if needed.
  function applyHashRoute() {
    const slug = location.hash.replace(/^#/, '');
    let tab = HASH_TO_TAB[slug];
    if (!tab || !isTabAccessible(tab)) {
      tab = DEFAULT_TAB;
      const correctHash = '#' + TAB_TO_HASH[DEFAULT_TAB];
      if (location.hash !== correctHash) {
        history.replaceState(null, '', correctHash);
      }
    }
    activateTab(tab);
  }

  window.addEventListener('hashchange', applyHashRoute);

  document.querySelectorAll('.nav-btn').forEach(btn => {
    btn.addEventListener('click', () => {
      selectTab(btn.dataset.tab);
    });
  });

  // --- Windows 10 theme: pinned taskbar icons ------------------------------
  // In the windows10 theme's desktop "taskbar" layout, opening the Start
  // menu turns <nav> into a fixed popup, pulling it (and its icons) out of
  // the taskbar row. Other themes never toggle .start-menu-open visually,
  // so this is inert (and invisible, see windows10.css) everywhere else.
  // We keep a lightweight mirror of the icon buttons pinned in the taskbar
  // so it doesn't go empty while the popup is open.
  const taskbarPinned = document.createElement('div');
  taskbarPinned.className = 'taskbar-pinned-icons';
  // Hidden by default via inline style so it has zero effect on themes that
  // don't know about this class (default, pterodactyl, windows7). Only
  // windows10.css targets .taskbar-pinned-icons, and it does so with
  // !important specifically so it can override this inline style when it
  // needs to show/hide the mirror itself.
  taskbarPinned.style.display = 'none';
  (() => {
    const navEl = document.querySelector('#app-sidebar > nav');
    if (!navEl) return;
    document.querySelectorAll('.nav-btn').forEach(btn => {
      const clone = btn.cloneNode(true);
      clone.removeAttribute('id');
      clone.tabIndex = -1;
      clone.addEventListener('click', () => {
        selectTab(btn.dataset.tab);
        setStartMenuOpen(false);
      });
      taskbarPinned.appendChild(clone);
    });
    navEl.insertAdjacentElement('afterend', taskbarPinned);
  })();

  function syncTaskbarPinned() {
    document.querySelectorAll('#app-sidebar > nav .nav-btn').forEach(btn => {
      const clone = taskbarPinned.querySelector(`.nav-btn[data-tab="${btn.dataset.tab}"]`);
      if (!clone) return;
      const section = btn.closest('.nav-section');
      const hidden = btn.classList.contains('hidden') || !!(section && section.classList.contains('hidden'));
      clone.classList.toggle('hidden', hidden);
      clone.classList.toggle('active', btn.classList.contains('active'));
    });
  }

  function fmtBytes(n) {
    if (n < 0 || n == null) return '--';
    const units = ['B', 'KB', 'MB', 'GB', 'TB'];
    let i = 0;
    while (n >= 1024 && i < units.length - 1) { n /= 1024; i++; }
    return `${n.toFixed(1)} ${units[i]}`;
  }

  async function pollStats() {
    try {
      const s = await api('/api/stats');
      $('stat-cpu').textContent = s.cpuProcess >= 0 ? `${s.cpuProcess.toFixed(1)}%` : 'n/a';
      $('stat-ram').textContent = `${fmtBytes(s.ramUsed)} / ${fmtBytes(s.ramMax)}`;
      $('stat-storage').textContent = `${fmtBytes(s.diskUsed)} / ${fmtBytes(s.diskTotal)}`;
      $('stat-tps').textContent = s.tps >= 0 ? s.tps.toFixed(2) : 'n/a';
      $('stat-players').textContent = `${s.online} / ${s.maxPlayers}`;
      setStatus(true);
      updateAnalyticsCharts(s);
    } catch (e) {
      setStatus(false);
    }
  }
  function setStatus(online) {
    const dot = $('status-dot');
    const text = $('status-text');
    dot.classList.toggle('online', online);
    dot.classList.toggle('offline', !online);
    text.textContent = online ? 'Server online' : 'Connection lost';
  }
  function startStatsPolling() {
    pollStats();
    setInterval(pollStats, 3000);
  }

  const CHART_HISTORY_LENGTH = 40;

  function pushChartPoint(key, value) {
    const series = state.charts[key];
    series.push(value);
    if (series.length > CHART_HISTORY_LENGTH) series.shift();
  }

  function renderChart(svgId, labelsId, points, { max, min = 0, color, format, fill = true }) {
    const svg = $(svgId);
    const labelsEl = $(labelsId);
    const w = 300, h = 96;
    const inset = 2;
    const plotW = w - inset * 2;
    const plotH = h - inset * 2;

    if (points.length === 0) {
      svg.innerHTML = '';
      labelsEl.innerHTML = '';
      return;
    }

    const effectiveMax = max != null ? max : Math.max(...points, 1);
    const range = (effectiveMax - min) || 1;
    const stepX = points.length > 1 ? plotW / (points.length - 1) : 0;

    const coords = points.map((v, i) => {
      const x = inset + i * stepX;
      const y = inset + plotH - Math.max(0, Math.min(1, (v - min) / range)) * plotH;
      return [x, y];
    });

    const linePath = coords
      .map(([x, y], i) => `${i === 0 ? 'M' : 'L'}${x.toFixed(1)},${y.toFixed(1)}`)
      .join(' ');
    const last = coords[coords.length - 1];
    const areaPath = `${linePath} L${last[0].toFixed(1)},${h} L0,${h} Z`;
    const gradId = `${svgId}-grad`;

    svg.innerHTML = `
      ${fill ? `
      <defs>
        <linearGradient id="${gradId}" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stop-color="${color}" stop-opacity="0.35"></stop>
          <stop offset="100%" stop-color="${color}" stop-opacity="0"></stop>
        </linearGradient>
      </defs>
      <path d="${areaPath}" fill="url(#${gradId})" stroke="none"></path>
      ` : ''}
      <path d="${linePath}" fill="none" stroke="${color}" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"></path>
    `;

    labelsEl.innerHTML = '';
    const rungs = 4;
    for (let i = 0; i <= rungs; i++) {
      const value = effectiveMax - (range * i / rungs);
      const label = document.createElement('div');
      label.className = 'analytics-y-label';
      label.textContent = format ? format(value) : value.toFixed(0);
      labelsEl.appendChild(label);
    }
  }

  function updateAnalyticsCharts(s) {
    pushChartPoint('cpu', s.cpuProcess >= 0 ? s.cpuProcess : 0);
    pushChartPoint('ram', s.ramUsed || 0);
    pushChartPoint('tps', s.tps >= 0 ? s.tps : 0);

    renderChart('chart-cpu', 'chart-cpu-labels', state.charts.cpu, {
      max: 100, color: '#a374ff', format: (v) => `${v.toFixed(1)}%`, fill: false,
    });
    renderChart('chart-ram', 'chart-ram-labels', state.charts.ram, {
      max: s.ramMax > 0 ? s.ramMax : 1, color: '#5ec8ff', format: (v) => fmtBytes(v), fill: false,
    });
    const tpsColor = s.tps >= 18 ? '#4dd08a' : s.tps >= 15 ? '#e6b445' : '#f0576d';
    renderChart('chart-tps', 'chart-tps-labels', state.charts.tps, {
      max: 20, color: tpsColor, format: (v) => v.toFixed(2),
    });
  }

  function startConsoleStream() {
    const source = new EventSource('/api/console/stream');
    const general = $('console-general');
    const full = $('console-full');
    source.onmessage = (evt) => {
      appendConsoleLine(general, evt.data);
      appendConsoleLine(full, evt.data);
    };
    source.onerror = () => {

    };
  }

  const ANSI_CLASS_MAP = {
    '30': 'ansi-black', '31': 'ansi-red', '32': 'ansi-green', '33': 'ansi-yellow',
    '34': 'ansi-blue', '35': 'ansi-magenta', '36': 'ansi-cyan', '37': 'ansi-white',
    '90': 'ansi-bright-black', '91': 'ansi-bright-red', '92': 'ansi-bright-green',
    '93': 'ansi-bright-yellow', '94': 'ansi-bright-blue', '95': 'ansi-bright-magenta',
    '96': 'ansi-bright-cyan', '97': 'ansi-bright-white'
  };
  const ANSI_ESCAPE_RE = /\x1b\[([0-9;]*)m/g;

  function escapeHtml(str) {
    return str.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  }

  function ansiLineToHtml(line) {
    let html = '';
    let openSpans = 0;
    let bold = false;
    let lastIndex = 0;
    ANSI_ESCAPE_RE.lastIndex = 0;
    let match;
    while ((match = ANSI_ESCAPE_RE.exec(line)) !== null) {
      html += escapeHtml(line.slice(lastIndex, match.index));
      lastIndex = ANSI_ESCAPE_RE.lastIndex;
      const codes = match[1] === '' ? ['0'] : match[1].split(';');
      for (const code of codes) {
        if (code === '0' || code === '') {
          while (openSpans > 0) { html += '</span>'; openSpans--; }
          bold = false;
        } else if (code === '1') {
          html += '<span class="ansi-bold">';
          openSpans++;
          bold = true;
        } else if (ANSI_CLASS_MAP[code]) {
          html += `<span class="${ANSI_CLASS_MAP[code]}">`;
          openSpans++;
        }
      }
    }
    html += escapeHtml(line.slice(lastIndex));
    while (openSpans > 0) { html += '</span>'; openSpans--; }
    return html;
  }

  function detectLogLevel(line) {
    if (/\b(ERROR|SEVERE)\b/.test(line)) return 'error';
    if (/\bWARN(ING)?\b/.test(line)) return 'warn';
    return null;
  }

  function appendConsoleLine(el, line) {
    const atBottom = el.scrollTop + el.clientHeight >= el.scrollHeight - 20;
    const level = detectLogLevel(line);
    const cls = level ? `log-line log-${level}` : 'log-line';
    el.insertAdjacentHTML('beforeend', `<span class="${cls}">${ansiLineToHtml(line)}</span>\n`);
    if (atBottom) el.scrollTop = el.scrollHeight;
  }

  let consoleHistory = [];
  let consoleHistoryPos = null;
  let consoleHistoryDraft = '';

  function loadConsoleHistory() {
    api('/api/console/history').then((h) => { consoleHistory = h || []; }).catch(() => {});
  }

  function consoleHistoryUp(input) {
    if (consoleHistory.length === 0) return;
    if (consoleHistoryPos === null) {
      consoleHistoryDraft = input.value;
      consoleHistoryPos = consoleHistory.length;
    }
    if (consoleHistoryPos > 0) consoleHistoryPos--;
    input.value = consoleHistory[consoleHistoryPos];
    requestAnimationFrame(() => input.setSelectionRange(input.value.length, input.value.length));
  }

  function consoleHistoryDown(input) {
    if (consoleHistoryPos === null) return;
    consoleHistoryPos++;
    if (consoleHistoryPos >= consoleHistory.length) {
      consoleHistoryPos = null;
      input.value = consoleHistoryDraft;
    } else {
      input.value = consoleHistory[consoleHistoryPos];
    }
  }

  function consoleHistoryTabComplete(input) {
    const prefix = input.value;
    if (!prefix) return;
    for (let i = consoleHistory.length - 1; i >= 0; i--) {
      if (consoleHistory[i] !== prefix && consoleHistory[i].startsWith(prefix)) {
        input.value = consoleHistory[i];
        requestAnimationFrame(() => input.setSelectionRange(input.value.length, input.value.length));
        return;
      }
    }
  }

  function sendConsoleCommand() {
    const input = $('console-input');
    const command = input.value.trim();
    if (!command) return;
    input.value = '';
    consoleHistoryPos = null;
    consoleHistoryDraft = '';
    if (consoleHistory[consoleHistory.length - 1] !== command) consoleHistory.push(command);
    api('/api/console/command', { method: 'POST', body: JSON.stringify({ command }) }).catch(e => {
      appendConsoleLine($('console-full'), `[panel] error: ${e.message}`);
    });
  }
  $('console-send').addEventListener('click', sendConsoleCommand);
  $('console-input').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') sendConsoleCommand();
    else if (e.key === 'ArrowUp') { e.preventDefault(); consoleHistoryUp(e.target); }
    else if (e.key === 'ArrowDown') { e.preventDefault(); consoleHistoryDown(e.target); }
    else if (e.key === 'Tab') { e.preventDefault(); consoleHistoryTabComplete(e.target); }
  });

  async function power(action) {
    if (action === 'kill' && !(await FPModal.confirm('This will hard-kill the server process immediately. Continue?', { title: 'Kill server', danger: true, okLabel: 'Kill' }))) return;
    if (action === 'restart' && !(await FPModal.confirm('Restart the server now?', { title: 'Restart server', okLabel: 'Restart' }))) return;
    try {
      const r = await api(`/api/power/${action}`, { method: 'POST' });
      if (r && r.message) await FPModal.alert(r.message);
    } catch (e) {
      await FPModal.alert(e.message);
    }
  }
  ['btn-start', 'btn-start-2'].forEach(id => $(id).addEventListener('click', () => power('start')));
  ['btn-restart', 'btn-restart-2'].forEach(id => $(id).addEventListener('click', () => power('restart')));
  ['btn-kill', 'btn-kill-2'].forEach(id => $(id).addEventListener('click', () => power('kill')));

  async function loadFileList(path) {
    try {
      const entries = await api(`/api/files/list?path=${encodeURIComponent(path)}`);
      state.currentPath = path;
      renderCrumb(path);
      renderFileList(entries, path);
    } catch (e) {
      await FPModal.alert('Could not list files: ' + e.message);
    }
  }

  function renderCrumb(path) {
    const crumb = $('file-path-crumb');
    crumb.innerHTML = '';
    const rootSeg = document.createElement('span');
    rootSeg.className = 'fm-crumb-seg' + (path === '.' ? ' current' : '');
    rootSeg.textContent = '/';
    rootSeg.addEventListener('click', () => loadFileList('.'));
    crumb.appendChild(rootSeg);

    if (path === '.') return;
    const parts = path.split('/').filter(Boolean);
    let acc = '';
    parts.forEach((part, i) => {
      acc = acc ? `${acc}/${part}` : part;
      const sep = document.createElement('span');
      sep.className = 'fm-crumb-sep';
      sep.textContent = '/';
      crumb.appendChild(sep);
      const seg = document.createElement('span');
      seg.className = 'fm-crumb-seg' + (i === parts.length - 1 ? ' current' : '');
      seg.textContent = part;
      const targetPath = acc;
      seg.addEventListener('click', () => loadFileList(targetPath));
      crumb.appendChild(seg);
    });
  }

  function renderFileList(entries, path) {
    const list = $('file-list');
    list.innerHTML = '';

    if (path !== '.') {
      const up = document.createElement('div');
      up.className = 'file-row file-row-up';
      up.innerHTML = `${FileIcons.renderUp()}<span>..</span>`;
      up.addEventListener('click', () => {
        const parent = path.split('/').slice(0, -1).join('/') || '.';
        loadFileList(parent);
      });
      list.appendChild(up);
    }

    const sorted = [...entries].sort((a, b) => {
      if (a.directory !== b.directory) return a.directory ? -1 : 1;
      return a.name.localeCompare(b.name);
    });

    if (sorted.length === 0 && path === '.') {
      const empty = document.createElement('div');
      empty.className = 'file-empty';
      empty.textContent = 'This folder is empty.';
      list.appendChild(empty);
      return;
    }

    for (const entry of sorted) {
      const row = document.createElement('div');
      row.className = 'file-row';
      row.innerHTML = `${FileIcons.render(entry.name, entry.directory)}
                        <span class="file-name">${escapeHtml(entry.name)}</span>
                        <span class="size">${entry.directory ? '' : fmtBytes(entry.size)}</span>`;
      row.addEventListener('click', () => {
        if (entry.directory) loadFileList(entry.path);
        else openFile(entry.path);
      });
      row.addEventListener('contextmenu', (e) => {
        e.preventDefault();
        openContextMenu(e, entry);
      });
      list.appendChild(row);
    }
  }

  let ctxEntry = null;

  function openContextMenu(evt, entry) {
    ctxEntry = entry;
    const menu = $('fm-context-menu');
    const rank = PERM_RANK[state.session.permission] ?? 0;

    $('fm-ctx-open').classList.toggle('hidden', entry.directory);
    $('fm-ctx-download').classList.toggle('hidden', entry.directory);
    $('fm-ctx-rename').classList.toggle('hidden', !state.isOwner);
    $('fm-ctx-delete').classList.toggle('hidden', rank < 2);

    menu.classList.remove('hidden');
    const x = Math.min(evt.clientX, window.innerWidth - 180);
    const y = Math.min(evt.clientY, window.innerHeight - 140);
    menu.style.left = `${x}px`;
    menu.style.top = `${y}px`;
  }

  function closeContextMenu() {
    $('fm-context-menu').classList.add('hidden');
    ctxEntry = null;
  }

  document.addEventListener('click', (e) => {
    if (!$('fm-context-menu').contains(e.target)) closeContextMenu();
  });
  document.addEventListener('scroll', closeContextMenu, true);
  window.addEventListener('blur', closeContextMenu);

  $('fm-ctx-open').addEventListener('click', () => {
    if (ctxEntry) {
      if (ctxEntry.directory) loadFileList(ctxEntry.path);
      else openFile(ctxEntry.path);
    }
    closeContextMenu();
  });

  $('fm-ctx-download').addEventListener('click', () => {
    if (ctxEntry && !ctxEntry.directory) {
      window.open(`/api/files/download?path=${encodeURIComponent(ctxEntry.path)}`, '_blank');
    }
    closeContextMenu();
  });

  $('fm-ctx-rename').addEventListener('click', async () => {
    const entry = ctxEntry;
    closeContextMenu();
    if (!entry || !state.isOwner) return;
    const newName = await FPModal.prompt(`Rename "${entry.name}" to:`, entry.name, 'Rename');
    if (newName === null || newName.trim() === '' || newName.trim() === entry.name) return;
    renameEntry(entry, newName.trim());
  });

  async function renameEntry(entry, newName) {
    try {
      const result = await api('/api/files/rename', {
        method: 'POST',
        body: JSON.stringify({ path: entry.path, newName }),
      });

      if (state.openFile === entry.path) {
        state.openFile = result.path;
        $('file-editor-name').textContent = result.path;
      }
      loadFileList(state.currentPath);
    } catch (e) {
      await FPModal.alert('Could not rename: ' + e.message);
    }
  }

  $('fm-ctx-delete').addEventListener('click', async () => {
    const entry = ctxEntry;
    closeContextMenu();
    if (!entry) return;
    const kind = entry.directory ? 'folder' : 'file';
    if (!(await FPModal.confirm(`Permanently delete the ${kind} "${entry.name}"? This can't be undone.`, { title: 'Delete', danger: true, okLabel: 'Delete' }))) return;
    try {
      await api('/api/files/delete', { method: 'POST', body: JSON.stringify({ path: entry.path }) });
      if (state.openFile === entry.path) {
        state.openFile = null;
        $('file-editor-wrap').classList.add('hidden');
      }
      loadFileList(state.currentPath);
    } catch (e) {
      await FPModal.alert('Could not delete: ' + e.message);
    }
  });

  function escapeHtml(s) {
    return s.replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  }

  async function openFile(path) {
    try {
      const result = await api(`/api/files/read?path=${encodeURIComponent(path)}`);
      state.openFile = path;
      $('file-editor-name').textContent = path;
      $('file-editor-wrap').classList.remove('hidden');
      await ensureMonaco();
      const language = guessLanguage(path);
      if (state.editor) {
        monaco.editor.setModelLanguage(state.editor.getModel(), language);
        state.editor.setValue(result.content);
      }
    } catch (e) {
      await FPModal.alert('Could not open file: ' + e.message + '\n(binary files and files over 5 MiB can\'t be opened in the editor)');
    }
  }

  function navigateToFile(path) {
    const filesBtn = document.querySelector('.nav-btn[data-tab="files"]');
    if (filesBtn) filesBtn.click();
    const parent = path.includes('/') ? path.split('/').slice(0, -1).join('/') : '.';
    loadFileList(parent || '.');
    openFile(path);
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

  function ensureMonaco() {
    if (state.monacoReady) return Promise.resolve();
    return new Promise((resolve) => {
      require.config({ paths: { vs: 'https://cdnjs.cloudflare.com/ajax/libs/monaco-editor/0.49.0/min/vs' } });
      require(['vs/editor/editor.main'], () => {
        state.editor = monaco.editor.create($('monaco-editor'), {
          value: '',
          language: 'plaintext',
          theme: 'vs-dark',
          automaticLayout: true,
          minimap: { enabled: false },
        });
        state.monacoReady = true;
        resolve();
      });
    });
  }

  $('file-editor-save').addEventListener('click', async () => {
    if (!state.openFile || !state.editor) return;
    try {
      await api('/api/files/write', {
        method: 'POST',
        body: JSON.stringify({ path: state.openFile, content: state.editor.getValue() }),
      });
    } catch (e) {
      await FPModal.alert('Could not save: ' + e.message);
    }
  });

  $('file-editor-close').addEventListener('click', () => {
    state.openFile = null;
    $('file-editor-wrap').classList.add('hidden');
  });

  $('file-editor-fullscreen').addEventListener('click', () => {
    if (!state.openFile) return;
    const encodedPath = state.openFile.split('/').map(encodeURIComponent).join('/');
    window.open(`/editor/files/${encodedPath}`, '_blank');
  });

  $('file-new-folder').addEventListener('click', async () => {
    const name = await FPModal.prompt('New folder name:', '', 'New Folder');
    if (!name) return;
    const path = (state.currentPath === '.' ? '' : state.currentPath + '/') + name;
    try {
      await api('/api/files/mkdir', { method: 'POST', body: JSON.stringify({ path }) });
      loadFileList(state.currentPath);
    } catch (e) {
      await FPModal.alert('Could not create folder: ' + e.message);
    }
  });

  $('file-new-file').addEventListener('click', async () => {
    const name = await FPModal.prompt('New file name:', '', 'New File');
    if (!name) return;
    const path = (state.currentPath === '.' ? '' : state.currentPath + '/') + name;
    try {
      await api('/api/files/write', { method: 'POST', body: JSON.stringify({ path, content: '' }) });
      await loadFileList(state.currentPath);
      await openFile(path);
    } catch (e) {
      await FPModal.alert('Could not create file: ' + e.message);
    }
  });

  $('file-upload-btn').addEventListener('click', () => $('file-upload-input').click());
  $('file-upload-input').addEventListener('change', async (e) => {
    const file = e.target.files[0];
    if (!file) return;
    const form = new FormData();
    form.append('path', state.currentPath);
    form.append('file', file);
    try {
      await fetch('/api/files/upload', { method: 'POST', body: form, credentials: 'same-origin' });
      loadFileList(state.currentPath);
    } catch (err) {
      await FPModal.alert('Upload failed: ' + err.message);
    } finally {
      e.target.value = '';
    }
  });

  // ------------------------------------------------------------------
  // File Manager - "Get Source From URL" (downloads a direct link straight
  // into the current folder, server-side, capped at 50 MB)
  // ------------------------------------------------------------------
  let fileFromUrlNameEdited = false;

  function splitFilenameFromUrl(urlStr) {
    try {
      const u = new URL(urlStr);
      const last = decodeURIComponent(u.pathname.split('/').filter(Boolean).pop() || '');
      const dot = last.lastIndexOf('.');
      if (!last) return null;
      if (dot > 0) return { name: last.slice(0, dot), ext: last.slice(dot + 1) };
      return { name: last, ext: '' };
    } catch (e) {
      return null;
    }
  }

  $('file-from-url-btn').addEventListener('click', () => {
    fileFromUrlNameEdited = false;
    $('file-from-url-input').value = '';
    $('file-from-url-path').value = state.currentPath === '.' ? '' : state.currentPath;
    $('file-from-url-name').value = '';
    $('file-from-url-ext').value = '';
    $('file-from-url-error').textContent = '';
    showModal('file-from-url-modal');
    $('file-from-url-input').focus();
  });

  $('file-from-url-input').addEventListener('input', (e) => {
    if (fileFromUrlNameEdited) return;
    const parsed = splitFilenameFromUrl(e.target.value.trim());
    if (parsed) {
      $('file-from-url-name').value = parsed.name;
      $('file-from-url-ext').value = parsed.ext;
    }
  });
  ['file-from-url-name', 'file-from-url-ext'].forEach((id) => {
    $(id).addEventListener('input', () => { fileFromUrlNameEdited = true; });
  });

  $('file-from-url-cancel').addEventListener('click', () => hideModal('file-from-url-modal'));

  $('file-from-url-confirm').addEventListener('click', async () => {
    const url = $('file-from-url-input').value.trim();
    const path = $('file-from-url-path').value.trim();
    const name = $('file-from-url-name').value.trim();
    const ext = $('file-from-url-ext').value.trim().replace(/^\.+/, '');
    const errEl = $('file-from-url-error');
    errEl.textContent = '';

    if (!/^https?:\/\//i.test(url)) {
      errEl.textContent = 'Enter a direct http:// or https:// URL.';
      return;
    }
    if (!name) {
      errEl.textContent = 'Enter a filename.';
      return;
    }
    const filename = ext ? `${name}.${ext}` : name;

    const btn = $('file-from-url-confirm');
    btn.disabled = true;
    btn.textContent = 'Downloading…';
    try {
      await api('/api/files/download-url', {
        method: 'POST',
        body: JSON.stringify({ url, path, filename }),
      });
      hideModal('file-from-url-modal');
      loadFileList(state.currentPath);
    } catch (e) {
      errEl.textContent = e.message;
    } finally {
      btn.disabled = false;
      btn.textContent = 'Download';
    }
  });

  function fmtDuration(ms) {
    let s = Math.floor(ms / 1000);
    const d = Math.floor(s / 86400); s -= d * 86400;
    const h = Math.floor(s / 3600); s -= h * 3600;
    const m = Math.floor(s / 60); s -= m * 60;
    const parts = [];
    if (d) parts.push(`${d}d`);
    if (h || d) parts.push(`${h}h`);
    parts.push(`${m}m`);
    return parts.join(' ');
  }

  function setMeterFill(id, percent) {
    const el = $(id);
    if (!el) return;
    const pct = Math.max(0, Math.min(100, percent || 0));
    el.style.width = `${pct}%`;
    el.classList.remove('warn', 'crit');
    if (pct >= 90) el.classList.add('crit');
    else if (pct >= 70) el.classList.add('warn');
  }

  async function loadServerInfo() {
    try {
      const info = await api('/api/server/info');
      $('info-public-ip').textContent = info.publicIp;
      $('info-bind-address').textContent = info.bindAddress;
      $('info-server-port').textContent = info.serverPort;
      $('info-panel-port').textContent = info.panelPort;
      $('info-software').textContent = info.serverSoftware;
      $('info-mc-version').textContent = info.minecraftVersion;
      $('info-bukkit-version').textContent = info.bukkitVersion;
      $('info-build').textContent = info.serverVersion;
      $('info-java-version').textContent = info.javaVersion;
      $('info-java-vendor').textContent = info.javaVendor;
      $('info-jvm-name').textContent = info.jvmName;
      $('info-jvm-uptime').textContent = fmtDuration(info.jvmUptimeMs);

      // Hardware & Resources
      $('info-cpu-model').textContent = info.cpuModel;
      $('info-cpu-cores').textContent = info.cpuCoreCount;
      $('info-cpu-threads').textContent = info.cpuThreadCount;
      $('info-cpu-usage').textContent = info.cpuUsagePercent >= 0 ? `${info.cpuUsagePercent.toFixed(1)}%` : 'n/a';

      const ramPct = info.systemRamTotalBytes > 0 ? (info.systemRamUsedBytes / info.systemRamTotalBytes) * 100 : 0;
      $('info-ram-summary').textContent = `${fmtBytes(info.systemRamUsedBytes)} / ${fmtBytes(info.systemRamTotalBytes)}`;
      setMeterFill('info-ram-fill', ramPct);
      $('info-ram-available').textContent = `${fmtBytes(info.systemRamAvailableBytes)} available`;

      const heapPct = info.heapMaxBytes > 0 ? (info.heapUsedBytes / info.heapMaxBytes) * 100 : 0;
      $('info-heap-summary').textContent = `${fmtBytes(info.heapUsedBytes)} / ${fmtBytes(info.heapMaxBytes)}`;
      setMeterFill('info-heap-fill', heapPct);
      $('info-heap-allocated').textContent = `${fmtBytes(info.heapAllocatedBytes)} allocated`;

      $('info-disk-summary').textContent = `${fmtBytes(info.diskUsedBytes)} / ${fmtBytes(info.diskTotalBytes)}`;
      setMeterFill('info-disk-fill', info.diskUsagePercent);
      $('info-disk-free').textContent = `${fmtBytes(info.diskFreeBytes)} free`;

      // Server Runtime
      $('info-server-uptime').textContent = fmtDuration(info.serverUptimeMs);
      $('info-runtime-software').textContent = info.serverSoftware;
      $('info-runtime-mc-version').textContent = info.minecraftVersion;
      $('info-online-mode').textContent = info.onlineMode ? 'Online' : 'Offline (cracked)';
      $('info-whitelist').textContent = info.whitelistEnabled ? 'Enabled' : 'Disabled';
      $('info-max-players').textContent = info.maxPlayers;
      $('info-online-players').textContent = info.onlinePlayers;
      $('info-view-distance').textContent = info.viewDistance >= 0 ? info.viewDistance : 'n/a';
      $('info-sim-distance').textContent = info.simulationDistance >= 0 ? info.simulationDistance : 'n/a';
      $('info-world-count').textContent = info.worldCount;
      $('info-loaded-chunks').textContent = info.loadedChunkCount;
      $('info-entity-count').textContent = info.entityCount;
      $('info-loaded-plugins').textContent = info.loadedPluginCount;

      renderWorldsList(info.worldNames || []);
    } catch (e) {
      await FPModal.alert('Could not load server information: ' + e.message);
    }
    loadServerStorage();
  }

  function renderWorldsList(names) {
    const container = $('info-worlds-list');
    if (!names.length) {
      container.innerHTML = '<div class="info-sublist-row"><span class="info-sublist-name">No worlds loaded</span></div>';
      return;
    }
    container.innerHTML = names.map(name => `
      <div class="info-sublist-row" data-world="${name}">
        <span class="info-sublist-name">${name}</span>
        <span class="storage-folder-size" data-world-size="${name}">--</span>
      </div>
    `).join('');
  }

  async function loadServerStorage() {
    try {
      const storage = await api('/api/server/storage');

      $('info-storage-disk-summary').textContent = `${fmtBytes(storage.diskUsedBytes)} / ${fmtBytes(storage.diskTotalBytes)}`;
      setMeterFill('info-storage-disk-fill', storage.diskUsagePercent);
      $('info-server-dir-size').textContent = fmtBytes(storage.serverDirSizeBytes);

      const folders = storage.folders || [];
      const foldersEl = $('info-storage-folders');
      if (!folders.length) {
        foldersEl.innerHTML = '<p class="config-empty">Server directory is empty.</p>';
      } else {
        const maxSize = Math.max(...folders.map(f => f.sizeBytes), 1);
        foldersEl.innerHTML = folders.map(f => `
          <div class="storage-folder-row">
            <span class="storage-folder-name">${f.directory ? f.name + '/' : f.name}</span>
            <div class="storage-folder-bar-wrap"><div class="storage-folder-bar" style="width:${(f.sizeBytes / maxSize) * 100}%"></div></div>
            <span class="storage-folder-size">${fmtBytes(f.sizeBytes)}</span>
            <span class="storage-folder-percent">${f.percent.toFixed(1)}%</span>
          </div>
        `).join('');
      }

      const largest = storage.largestFiles || [];
      const largestWrap = $('info-storage-largest-wrap');
      if (largest.length) {
        largestWrap.classList.remove('hidden');
        $('info-storage-largest').innerHTML = largest.map(f => `
          <div class="storage-folder-row">
            <span class="storage-folder-name">${f.path}</span>
            <span class="storage-folder-size">${fmtBytes(f.sizeBytes)}</span>
          </div>
        `).join('');
      } else {
        largestWrap.classList.add('hidden');
      }

      (storage.worlds || []).forEach(w => {
        const el = document.querySelector(`[data-world-size="${w.name}"]`);
        if (el) el.textContent = fmtBytes(w.sizeBytes);
      });
    } catch (e) {
      $('info-storage-folders').innerHTML = `<p class="config-empty">Could not load storage details: ${e.message}</p>`;
    }
  }

  $('server-info-refresh-btn').addEventListener('click', loadServerInfo);

  let startupMonaco = null;
  let startupMonacoLoading = null;

  function ensureStartupMonaco() {
    if (startupMonaco) return Promise.resolve(startupMonaco);
    if (startupMonacoLoading) return startupMonacoLoading;
    startupMonacoLoading = new Promise((resolve) => {
      require.config({ paths: { vs: 'https://cdnjs.cloudflare.com/ajax/libs/monaco-editor/0.49.0/min/vs' } });
      require(['vs/editor/editor.main'], () => {
        startupMonaco = monaco.editor.create($('startup-command-monaco'), {
          value: '',
          language: 'shell',
          theme: 'vs-dark',
          automaticLayout: true,
          minimap: { enabled: false },
          readOnly: true,
        });
        resolve(startupMonaco);
      });
    });
    return startupMonacoLoading;
  }

  async function loadStartupInfo() {
    const filenameEl = $('startup-command-filename');
    const statusEl = $('startup-command-status');
    const editBtn = $('startup-edit-btn');
    const saveBtn = $('startup-save-btn');
    const createBtn = $('startup-create-btn');
    const monacoWrap = $('startup-command-monaco');

    const rank = PERM_RANK[state.session.permission] ?? 0;
    const canWrite = rank >= PERM_RANK.STAFF;

    try {
      const s = await api('/api/server/startup');

      $('startup-java-version').textContent = s.javaVersion || '--';
      $('startup-java-vendor').textContent = s.javaVendor || '--';
      $('startup-jvm-name').textContent = s.jvmName || '--';

      if (s.exists) {
        filenameEl.textContent = s.fileName;
        filenameEl.classList.remove('startup-command-empty');
        createBtn.classList.add('hidden');
        monacoWrap.classList.remove('hidden');
        statusEl.textContent = s.executable ? '' : '(not executable)';

        const ed = await ensureStartupMonaco();
        ed.setValue(s.command || '');
        ed.updateOptions({ readOnly: true });
        editBtn.classList.toggle('hidden', !canWrite);
        saveBtn.classList.add('hidden');
      } else {
        filenameEl.textContent = `${s.fileName} not found`;
        filenameEl.classList.add('startup-command-empty');
        statusEl.textContent = '';
        monacoWrap.classList.add('hidden');
        editBtn.classList.add('hidden');
        saveBtn.classList.add('hidden');
        createBtn.classList.toggle('hidden', state.session.permission !== 'OWNER');
      }
    } catch (e) {
      filenameEl.textContent = `Could not load startup info: ${e.message}`;
      filenameEl.classList.add('startup-command-empty');
    }
  }

  $('startup-refresh-btn').addEventListener('click', loadStartupInfo);

  $('startup-edit-btn').addEventListener('click', async () => {
    const ed = await ensureStartupMonaco();
    ed.updateOptions({ readOnly: false });
    ed.focus();
    $('startup-edit-btn').classList.add('hidden');
    $('startup-save-btn').classList.remove('hidden');
    $('startup-command-status').textContent = 'Editing…';
  });

  $('startup-save-btn').addEventListener('click', async () => {
    const btn = $('startup-save-btn');
    btn.disabled = true;
    btn.textContent = 'Saving…';
    try {
      const ed = await ensureStartupMonaco();
      await api('/api/files/write', {
        method: 'POST',
        body: JSON.stringify({ path: 'start.sh', content: ed.getValue() }),
      });
      ed.updateOptions({ readOnly: true });
      $('startup-save-btn').classList.add('hidden');
      $('startup-edit-btn').classList.remove('hidden');
      $('startup-command-status').textContent = 'Saved just now';
    } catch (e) {
      alert(`Could not save start.sh: ${e.message}`);
    } finally {
      btn.disabled = false;
      btn.textContent = 'Save';
    }
  });

  $('startup-create-btn').addEventListener('click', async () => {
    const btn = $('startup-create-btn');
    btn.disabled = true;
    try {
      await api('/api/server/startup/create', { method: 'POST', body: '{}' });
      await loadStartupInfo();
    } catch (e) {
      alert(`Could not create startup command: ${e.message}`);
    } finally {
      btn.disabled = false;
    }
  });

  async function loadConfigList() {
    const container = $('config-groups');
    container.innerHTML = '<p class="config-empty">Scanning for configuration files…</p>';
    try {
      const groups = await api('/api/config/list');
      container.innerHTML = '';
      if (!groups || groups.length === 0) {
        container.innerHTML = '<p class="config-empty">No known configuration files were found on this server.</p>';
        return;
      }
      for (const group of groups) {
        const section = document.createElement('div');
        section.className = 'config-group';
        const heading = document.createElement('div');
        heading.className = 'config-group-label';
        heading.textContent = group.category;
        section.appendChild(heading);

        const list = document.createElement('div');
        list.className = 'config-entry-list';
        for (const entry of group.entries) {
          const row = document.createElement('button');
          row.className = 'config-entry';
          row.innerHTML = `<span class="config-entry-icon">▤</span>
                            <span class="config-entry-label">${escapeHtml(entry.label)}</span>
                            <span class="config-entry-path">${escapeHtml(entry.path)}</span>`;
          row.addEventListener('click', () => openConfigEntry(entry.path, entry.label));
          list.appendChild(row);
        }
        section.appendChild(list);
        container.appendChild(section);
      }
    } catch (e) {
      container.innerHTML = '';
      const err = document.createElement('p');
      err.className = 'config-empty';
      err.textContent = 'Could not scan for configuration files: ' + e.message;
      container.appendChild(err);
    }
  }

  $('config-refresh-btn').addEventListener('click', loadConfigList);

  $('config-custom-path-open').addEventListener('click', () => {
    const path = $('config-custom-path-input').value.trim();
    if (!path) return;
    openConfigEntry(path, path.split('/').pop());
  });
  $('config-custom-path-input').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') $('config-custom-path-open').click();
  });

  function openConfigEntry(path, label) {
    const ext = path.toLowerCase().split('.').pop();
    if (ext === 'properties' || ext === 'conf') {
      openStructuredEditor(path, label, 'flat');
    } else if (ext === 'yml' || ext === 'yaml') {
      openStructuredEditor(path, label, 'yaml');
    } else if (ext === 'xml') {
      openStructuredEditor(path, label, 'xml');
    } else {
      navigateToFile(path);
    }
  }

  state.structFile = null;
  state.structKind = null;
  state.structLines = null;
  state.structDoc = null;
  state.structXmlProlog = '';
  state.structFields = null;

  function isBooleanValue(v) {
    return v.toLowerCase() === 'true' || v.toLowerCase() === 'false';
  }

  function parseFlatLines(content) {
    return content.split(/\r\n|\r|\n/).map((raw) => {
      const trimmed = raw.trim();
      if (trimmed === '' || trimmed.startsWith('#') || trimmed.startsWith('!')) {
        return { type: 'other', raw };
      }
      const eq = raw.indexOf('=');
      const colon = raw.indexOf(':');
      const sep = eq === -1 ? colon : (colon === -1 ? eq : Math.min(eq, colon));
      if (sep === -1) return { type: 'other', raw };
      return { type: 'kv', key: raw.slice(0, sep).trim(), value: raw.slice(sep + 1).trim() };
    });
  }

  function fieldsFromFlatLines(lines) {
    const fields = [];
    lines.forEach((line, index) => {
      if (line.type !== 'kv') return;
      fields.push({
        path: line.key,
        get: () => lines[index].value,
        set: (v) => { lines[index].value = v; },
      });
    });
    return fields;
  }

  function parseYamlLines(content) {
    const lines = content.split(/\r\n|\r|\n/);
    const stack = [];
    return lines.map((raw) => {
      const trimmed = raw.trim();
      if (trimmed === '' || trimmed.startsWith('#') || trimmed.startsWith('- ')) {
        return { type: 'other', raw };
      }
      const m = raw.match(/^(\s*)([A-Za-z0-9_.\-]+):(\s*)(.*)$/);
      if (!m) return { type: 'other', raw };
      const [, indentStr, key, sep, rest] = m;
      const indent = indentStr.length;
      while (stack.length && stack[stack.length - 1].indent >= indent) stack.pop();

      const value = rest.trim();
      if (value === '' || value.startsWith('#')) {

        stack.push({ indent, key });
        return { type: 'other', raw };
      }
      const path = [...stack.map((s) => s.key), key].join('.');
      return { type: 'kv', indent: indentStr, key, sep: sep || ' ', value, path };
    });
  }

  function fieldsFromYamlLines(lines) {
    const fields = [];
    lines.forEach((line, index) => {
      if (line.type !== 'kv') return;
      fields.push({
        path: line.path,
        get: () => lines[index].value,
        set: (v) => { lines[index].value = v; },
      });
    });
    return fields;
  }

  // ---- XML: edit leaf element text and attribute values directly on the live DOM ----
  function parseXml(content) {
    const doc = new DOMParser().parseFromString(content, 'application/xml');
    if (doc.querySelector('parsererror')) throw new Error('This file is not valid XML.');
    const prologMatch = content.match(/^\s*<\?xml[^?]*\?>/);
    return { doc, prolog: prologMatch ? prologMatch[0] : '' };
  }

  function elementPath(el) {
    const parts = [];
    let node = el;
    while (node && node.nodeType === 1 && node !== node.ownerDocument.documentElement) {
      let tag = node.tagName;
      const siblings = Array.from(node.parentNode.children).filter((c) => c.tagName === tag);
      if (siblings.length > 1) tag += `[${siblings.indexOf(node)}]`;
      parts.unshift(tag);
      node = node.parentNode;
    }
    if (el.ownerDocument.documentElement) parts.unshift(el.ownerDocument.documentElement.tagName);
    return parts.join('.');
  }

  function fieldsFromXmlDoc(doc) {
    const fields = [];
    const walk = (el) => {
      const childElements = Array.from(el.children);
      if (childElements.length === 0) {
        const text = el.textContent;
        if (text.trim() !== '') {
          fields.push({
            path: elementPath(el),
            get: () => el.textContent,
            set: (v) => { el.textContent = v; },
          });
        }
      } else {
        childElements.forEach(walk);
      }
      Array.from(el.attributes || []).forEach((attr) => {
        fields.push({
          path: `${elementPath(el)}@${attr.name}`,
          get: () => el.getAttribute(attr.name),
          set: (v) => { el.setAttribute(attr.name, v); },
        });
      });
    };
    if (doc.documentElement) walk(doc.documentElement);
    return fields;
  }

  async function openStructuredEditor(path, label, kind) {
    try {
      const result = await api(`/api/files/read?path=${encodeURIComponent(path)}`);
      state.structFile = path;
      state.structKind = kind;
      state.structDoc = null;
      state.structLines = null;

      if (kind === 'flat') {
        state.structLines = parseFlatLines(result.content);
        state.structFields = fieldsFromFlatLines(state.structLines);
      } else if (kind === 'yaml') {
        state.structLines = parseYamlLines(result.content);
        state.structFields = fieldsFromYamlLines(state.structLines);
      } else if (kind === 'xml') {
        const { doc, prolog } = parseXml(result.content);
        state.structDoc = doc;
        state.structXmlProlog = prolog;
        state.structFields = fieldsFromXmlDoc(doc);
      }

      $('properties-editor-name').textContent = label || path;
      $('properties-editor-search').value = '';
      renderStructuredEditor();
      $('properties-editor-wrap').classList.remove('hidden');
      $('properties-editor-wrap').scrollIntoView({ behavior: 'smooth', block: 'start' });
    } catch (e) {
      await FPModal.alert('Could not open file: ' + e.message);
    }
  }

  function renderStructuredEditor() {
    const grid = $('properties-editor-grid');
    grid.innerHTML = '';
    const filter = $('properties-editor-search').value.trim().toLowerCase();

    let shown = 0;
    for (const field of state.structFields) {
      if (filter && !field.path.toLowerCase().includes(filter)) continue;
      shown++;

      const card = document.createElement('div');
      card.className = 'properties-editor-card';

      const keyEl = document.createElement('span');
      keyEl.className = 'properties-editor-key';
      keyEl.textContent = field.path;
      keyEl.title = field.path;
      card.appendChild(keyEl);

      const currentValue = field.get() ?? '';

      if (isBooleanValue(currentValue)) {
        const isOn = currentValue.toLowerCase() === 'true';
        const row = document.createElement('div');
        row.className = 'properties-editor-bool';

        const sw = document.createElement('button');
        sw.type = 'button';
        sw.className = 'properties-editor-switch' + (isOn ? ' on' : '');

        const stateLabel = document.createElement('span');
        stateLabel.className = 'properties-editor-bool-label' + (isOn ? ' on' : '');
        stateLabel.textContent = isOn ? 'Enabled' : 'Disabled';

        sw.addEventListener('click', () => {
          const nowOn = !sw.classList.contains('on');
          sw.classList.toggle('on', nowOn);
          stateLabel.classList.toggle('on', nowOn);
          stateLabel.textContent = nowOn ? 'Enabled' : 'Disabled';
          field.set(nowOn ? 'true' : 'false');
        });

        row.appendChild(sw);
        row.appendChild(stateLabel);
        card.appendChild(row);
      } else {
        const input = document.createElement('input');
        input.type = 'text';
        input.className = 'properties-editor-text';
        input.placeholder = `Enter ${field.path}`;
        input.value = currentValue;
        input.addEventListener('input', () => field.set(input.value));
        card.appendChild(input);
      }

      grid.appendChild(card);
    }

    if (shown === 0) {
      const empty = document.createElement('p');
      empty.className = 'properties-editor-empty';
      empty.textContent = filter ? 'No settings match your search.' : 'This file has no editable settings.';
      grid.appendChild(empty);
    }
  }

  $('properties-editor-search').addEventListener('input', renderStructuredEditor);

  $('properties-editor-save').addEventListener('click', async () => {
    if (!state.structFile) return;
    let content;
    if (state.structKind === 'flat') {
      content = state.structLines
        .map((line) => (line.type === 'kv' ? `${line.key}=${line.value}` : line.raw))
        .join('\n');
    } else if (state.structKind === 'yaml') {
      content = state.structLines
        .map((line) => (line.type === 'kv' ? `${line.indent}${line.key}:${line.sep}${line.value}` : line.raw))
        .join('\n');
    } else if (state.structKind === 'xml') {
      const serialized = new XMLSerializer().serializeToString(state.structDoc);
      content = state.structXmlProlog ? `${state.structXmlProlog}\n${serialized}` : serialized;
    } else {
      return;
    }
    try {
      await api('/api/files/write', {
        method: 'POST',
        body: JSON.stringify({ path: state.structFile, content }),
      });
    } catch (e) {
      await FPModal.alert('Could not save: ' + e.message);
    }
  });

  $('properties-editor-close').addEventListener('click', () => {
    state.structFile = null;
    state.structKind = null;
    state.structLines = null;
    state.structDoc = null;
    state.structFields = null;
    $('properties-editor-wrap').classList.add('hidden');
  });

  const GAMEMODE_LABEL = { SURVIVAL: 'Survival', CREATIVE: 'Creative', ADVENTURE: 'Adventure', SPECTATOR: 'Spectator' };

  async function loadPlayers() {
    if (state.session.permission !== 'OWNER') return;
    try {
      const players = await api('/api/players/list');
      renderPlayers(players);
    } catch (e) {
      await FPModal.alert('Could not load players: ' + e.message);
    }
  }

  function renderPlayers(players) {
    const tbody = $('players-list');
    tbody.innerHTML = '';

    if (players.length === 0) {
      const row = document.createElement('tr');
      row.innerHTML = `<td colspan="5" class="admin-empty">No players online right now.</td>`;
      tbody.appendChild(row);
      return;
    }

    for (const player of players) {
      const row = document.createElement('tr');

      const nameCell = document.createElement('td');
      nameCell.textContent = player.name + (player.op ? ' (op)' : '');
      row.appendChild(nameCell);

      const worldCell = document.createElement('td');
      worldCell.textContent = player.world;
      row.appendChild(worldCell);

      const pingCell = document.createElement('td');
      pingCell.textContent = `${player.ping} ms`;
      row.appendChild(pingCell);

      const gmCell = document.createElement('td');
      const gmSelect = document.createElement('select');
      gmSelect.className = 'admin-perm-select';
      for (const [value, label] of Object.entries(GAMEMODE_LABEL)) {
        const opt = document.createElement('option');
        opt.value = value;
        opt.textContent = label;
        if (value === player.gamemode) opt.selected = true;
        gmSelect.appendChild(opt);
      }
      gmSelect.addEventListener('change', async () => {
        try {
          await api('/api/players/gamemode', {
            method: 'POST',
            body: JSON.stringify({ username: player.name, gamemode: gmSelect.value }),
          });
        } catch (e) {
          await FPModal.alert('Could not change game mode: ' + e.message);
          gmSelect.value = player.gamemode;
        }
      });
      gmCell.appendChild(gmSelect);
      row.appendChild(gmCell);

      const actionCell = document.createElement('td');
      actionCell.className = 'admin-action-cell';

      const opBtn = document.createElement('button');
      opBtn.className = 'fm-btn';
      opBtn.textContent = player.op ? 'De-op' : 'Op';
      opBtn.addEventListener('click', async () => {
        try {
          await api('/api/players/op', {
            method: 'POST',
            body: JSON.stringify({ username: player.name, op: !player.op }),
          });
          loadPlayers();
        } catch (e) {
          await FPModal.alert('Could not change op status: ' + e.message);
        }
      });
      actionCell.appendChild(opBtn);

      const kickBtn = document.createElement('button');
      kickBtn.className = 'fm-btn admin-remove-btn';
      kickBtn.textContent = 'Kick';
      kickBtn.addEventListener('click', async () => {
        if (!(await FPModal.confirm(`Kick "${player.name}" from the server?`, { title: 'Kick player', danger: true, okLabel: 'Kick' }))) return;
        try {
          await api('/api/players/kick', { method: 'POST', body: JSON.stringify({ username: player.name }) });
          loadPlayers();
        } catch (e) {
          await FPModal.alert('Could not kick player: ' + e.message);
        }
      });
      actionCell.appendChild(kickBtn);

      row.appendChild(actionCell);
      tbody.appendChild(row);
    }
  }

  $('players-refresh-btn').addEventListener('click', loadPlayers);

  const PERM_LABEL = { REGULAR: 'Regular', STAFF: 'Staff', DEV: 'Dev', OWNER: 'Owner' };

  async function loadSubUsers() {
    if (state.session.permission !== 'OWNER') return;
    try {
      const users = await api('/api/users/list');
      renderSubUsers(users);
    } catch (e) {
      await FPModal.alert('Could not load sub-users: ' + e.message);
    }
  }

  function renderSubUsers(users) {
    const tbody = $('subuser-list');
    tbody.innerHTML = '';

    if (users.length === 0) {
      const row = document.createElement('tr');
      row.innerHTML = `<td colspan="3" class="admin-empty">No sub-users yet. Everyone logs in as Owner until you add one.</td>`;
      tbody.appendChild(row);
      return;
    }

    for (const user of users) {
      const row = document.createElement('tr');

      const nameCell = document.createElement('td');
      nameCell.textContent = user.username;
      row.appendChild(nameCell);

      const permCell = document.createElement('td');
      const select = document.createElement('select');
      select.className = 'admin-perm-select';
      for (const [value, label] of Object.entries(PERM_LABEL)) {
        const opt = document.createElement('option');
        opt.value = value;
        opt.textContent = label;
        if (value === user.permission) opt.selected = true;
        select.appendChild(opt);
      }
      select.addEventListener('change', async () => {
        try {
          await api('/api/users/edit', {
            method: 'POST',
            body: JSON.stringify({ username: user.username, permission: select.value }),
          });
        } catch (e) {
          await FPModal.alert('Could not update permission: ' + e.message);
          select.value = user.permission;
        }
      });
      permCell.appendChild(select);
      row.appendChild(permCell);

      const actionCell = document.createElement('td');
      actionCell.className = 'admin-action-cell';
      const removeBtn = document.createElement('button');
      removeBtn.className = 'fm-btn admin-remove-btn';
      removeBtn.textContent = 'Remove';
      removeBtn.addEventListener('click', async () => {
        if (!(await FPModal.confirm(`Remove sub-user "${user.username}"?`, { title: 'Remove sub-user', danger: true, okLabel: 'Remove' }))) return;
        try {
          await api('/api/users/remove', { method: 'POST', body: JSON.stringify({ username: user.username }) });
          loadSubUsers();
        } catch (e) {
          await FPModal.alert('Could not remove sub-user: ' + e.message);
        }
      });
      actionCell.appendChild(removeBtn);
      row.appendChild(actionCell);

      tbody.appendChild(row);
    }
  }

  $('subuser-add-btn').addEventListener('click', () => {
    $('subuser-modal-username').value = '';
    $('subuser-modal-permission').value = 'REGULAR';
    $('subuser-modal-error').textContent = '';
    $('subuser-modal').classList.remove('hidden');
    $('subuser-modal-username').focus();
  });

  $('subuser-modal-cancel').addEventListener('click', () => {
    $('subuser-modal').classList.add('hidden');
  });

  $('subuser-modal').addEventListener('click', (e) => {
    if (e.target === $('subuser-modal')) $('subuser-modal').classList.add('hidden');
  });

  $('subuser-modal-save').addEventListener('click', async () => {
    const username = $('subuser-modal-username').value.trim();
    const permission = $('subuser-modal-permission').value;
    if (!username) {
      $('subuser-modal-error').textContent = 'Username can\'t be blank.';
      return;
    }
    try {
      await api('/api/users/add', { method: 'POST', body: JSON.stringify({ username, permission }) });
      $('subuser-modal').classList.add('hidden');
      loadSubUsers();
    } catch (e) {
      $('subuser-modal-error').textContent = e.message;
    }
  });

  // ---------- Databases tab ----------

  async function loadDatabases() {
    if (state.session.permission !== 'OWNER') return;
    try {
      const result = await api('/api/databases');
      $('db-max-count').textContent = result.max;
      renderDatabases(result.databases);
    } catch (e) {
      await FPModal.alert('Could not load databases: ' + e.message);
    }
  }

  function renderDatabases(databases) {
    const tbody = $('db-list');
    tbody.innerHTML = '';

    if (databases.length === 0) {
      const row = document.createElement('tr');
      row.innerHTML = `<td colspan="5" class="admin-empty">No databases yet. Add one to get started.</td>`;
      tbody.appendChild(row);
      return;
    }

    for (const db of databases) {
      const row = document.createElement('tr');

      const nameCell = document.createElement('td');
      nameCell.textContent = db.name;
      row.appendChild(nameCell);

      const descCell = document.createElement('td');
      descCell.textContent = db.description || '—';
      row.appendChild(descCell);

      const sizeCell = document.createElement('td');
      sizeCell.textContent = `${fmtBytes(db.size)} / ${fmtBytes(db.sizeLimit)}`;
      row.appendChild(sizeCell);

      const passCell = document.createElement('td');
      passCell.textContent = db.hasPassword ? 'Protected' : 'None';
      row.appendChild(passCell);

      const importedCell = document.createElement('td');
      if (db.importedDB) {
        const badge = document.createElement('span');
        badge.className = 'db-imported-badge';
        badge.title = db.hash || '';
        badge.textContent = db.hash ? db.hash.slice(0, 10) + '…' : 'Imported';
        importedCell.appendChild(badge);
      } else {
        importedCell.textContent = '—';
      }
      row.appendChild(importedCell);

      row.addEventListener('click', () => openDbEditModal(db));
      tbody.appendChild(row);
    }
  }

  $('db-refresh-btn').addEventListener('click', loadDatabases);

  $('db-import-btn').addEventListener('click', () => $('db-import-file-input').click());

  async function submitDbImport(file, force) {
    const formData = new FormData();
    formData.append('file', file);
    formData.append('force', force ? 'true' : 'false');
    const res = await fetch('/api/databases/import', { method: 'POST', credentials: 'same-origin', body: formData });
    let json = null;
    try { json = await res.json(); } catch (e) { }
    if (!res.ok) {
      throw new Error((json && json.error) || `Import failed (${res.status})`);
    }
    return json;
  }

  $('db-import-file-input').addEventListener('change', async () => {
    const input = $('db-import-file-input');
    const file = input.files && input.files[0];
    input.value = '';
    if (!file) return;

    try {
      let result = await submitDbImport(file, false);
      if (!result.imported && !result.certificateValid) {
        const proceed = await FPModal.confirm(
          `Insecure Database, are you sure you want to import this? Reason: ${result.reason || 'certificate is invalid'}..`,
          { title: 'Insecure Database', danger: true, okLabel: 'Import Anyway' }
        );
        if (!proceed) return;
        result = await submitDbImport(file, true);
      }
      if (result.imported) {
        await FPModal.alert(`Database "${result.name}" imported successfully.`);
        loadDatabases();
      }
    } catch (e) {
      await FPModal.alert('Could not import database: ' + e.message);
    }
  });

  $('db-add-btn').addEventListener('click', () => {
    $('db-add-name').value = '';
    $('db-add-description').value = '';
    $('db-add-password').value = '';
    $('db-add-error').textContent = '';
    $('db-add-modal').classList.remove('hidden');
    $('db-add-name').focus();
  });

  $('db-add-cancel').addEventListener('click', () => $('db-add-modal').classList.add('hidden'));
  $('db-add-modal').addEventListener('click', (e) => {
    if (e.target === $('db-add-modal')) $('db-add-modal').classList.add('hidden');
  });

  $('db-add-save').addEventListener('click', async () => {
    const name = $('db-add-name').value.trim();
    const description = $('db-add-description').value.trim();
    const password = $('db-add-password').value;
    if (!name) {
      $('db-add-error').textContent = "Database name can't be blank.";
      return;
    }
    try {
      await api('/api/databases', { method: 'POST', body: JSON.stringify({ name, description, password }) });
      $('db-add-modal').classList.add('hidden');
      loadDatabases();
    } catch (e) {
      $('db-add-error').textContent = e.message;
    }
  });

  let dbEditTarget = null;

  function closeDbEditModal() {
    $('db-edit-modal').classList.add('hidden');
    dbEditTarget = null;
  }

  function openDbEditModal(db) {
    dbEditTarget = db;
    $('db-edit-modal-title').textContent = db.name;
    $('db-edit-name').value = db.name;
    $('db-edit-description').value = db.description || '';
    $('db-edit-size').textContent = `${fmtBytes(db.size)} / ${fmtBytes(db.sizeLimit)}`;
    $('db-edit-error').textContent = '';

    $('db-edit-imported-banner').classList.toggle('hidden', !db.importedDB);
    $('db-edit-imported-hash').textContent = db.hash || '';

    $('db-edit-password-title').textContent = db.hasPassword ? 'Change Password' : 'Set Password';
    $('db-edit-current-password').value = '';
    $('db-edit-current-password-label').classList.toggle('hidden', !db.hasPassword);
    $('db-edit-current-password').classList.toggle('hidden', !db.hasPassword);
    $('db-edit-new-password').value = '';
    $('db-edit-password-error').textContent = '';

    $('db-edit-open-editor').onclick = () => {
      window.open(`/databases/${encodeURIComponent(dbEditTarget.name)}/table-editor`, '_blank');
    };
    $('db-edit-open-console').onclick = () => {
      window.open(`/databases/${encodeURIComponent(dbEditTarget.name)}/console`, '_blank');
    };
    $('db-edit-export').onclick = () => exportDatabase(dbEditTarget);

    $('db-edit-modal').classList.remove('hidden');
    $('db-edit-name').focus();
  }

  async function exportDatabase(db) {
    let password = null;
    if (db.hasPassword) {
      password = await FPModal.prompt('This database is password protected. Enter the password to export it:', '', 'Password required');
      if (password === null) return;
    }
    try {
      const res = await fetch(`/api/databases/${encodeURIComponent(db.name)}/export`, {
        method: 'POST',
        credentials: 'same-origin',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(password ? { password } : {}),
      });
      if (!res.ok) {
        let msg = `Export failed (${res.status})`;
        try { const j = await res.json(); if (j && j.error) msg = j.error; } catch (e) { }
        throw new Error(msg);
      }
      const blob = await res.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `${db.name}-export.zip`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
    } catch (e) {
      await FPModal.alert('Could not export database: ' + e.message);
    }
  }

  $('db-edit-cancel').addEventListener('click', closeDbEditModal);
  $('db-edit-modal').addEventListener('click', (e) => {
    if (e.target === $('db-edit-modal')) closeDbEditModal();
  });

  $('db-edit-save').addEventListener('click', async () => {
    if (!dbEditTarget) return;
    const newName = $('db-edit-name').value.trim();
    const description = $('db-edit-description').value.trim();
    if (!newName) {
      $('db-edit-error').textContent = "Database name can't be blank.";
      return;
    }
    $('db-edit-error').textContent = '';
    try {
      if (newName !== dbEditTarget.name) {
        await api(`/api/databases/${encodeURIComponent(dbEditTarget.name)}/rename`, {
          method: 'POST',
          body: JSON.stringify({ name: newName }),
        });
        dbEditTarget.name = newName;
      }
      await api(`/api/databases/${encodeURIComponent(dbEditTarget.name)}/description`, {
        method: 'POST',
        body: JSON.stringify({ description }),
      });
      closeDbEditModal();
      loadDatabases();
    } catch (e) {
      $('db-edit-error').textContent = e.message;
    }
  });

  $('db-edit-password-save').addEventListener('click', async () => {
    if (!dbEditTarget) return;
    const currentPassword = $('db-edit-current-password').value;
    const password = $('db-edit-new-password').value;
    $('db-edit-password-error').textContent = '';
    try {
      await api(`/api/databases/${encodeURIComponent(dbEditTarget.name)}/password`, {
        method: 'POST',
        body: JSON.stringify({ currentPassword, password }),
      });
      loadDatabases();
      closeDbEditModal();
    } catch (e) {
      $('db-edit-password-error').textContent = e.message;
    }
  });

  $('db-edit-delete').addEventListener('click', async () => {
    if (!dbEditTarget) return;
    if (!(await FPModal.confirm(`Permanently delete the database "${dbEditTarget.name}"? This can't be undone.`, { title: 'Delete database', danger: true, okLabel: 'Delete' }))) return;
    try {
      await api(`/api/databases/${encodeURIComponent(dbEditTarget.name)}/delete`, { method: 'POST' });
      closeDbEditModal();
      loadDatabases();
    } catch (e) {
      await FPModal.alert('Could not delete database: ' + e.message);
    }
  });

  function timeAgo(ts) {
    const seconds = Math.max(0, Math.floor((Date.now() - ts) / 1000));
    if (seconds < 60) return 'just now';
    const minutes = Math.floor(seconds / 60);
    if (minutes < 60) return `${minutes} minute${minutes === 1 ? '' : 's'} ago`;
    const hours = Math.floor(minutes / 60);
    if (hours < 24) return `${hours} hour${hours === 1 ? '' : 's'} ago`;
    const days = Math.floor(hours / 24);
    return `${days} day${days === 1 ? '' : 's'} ago`;
  }

  $('notifications-refresh-btn').addEventListener('click', loadNotifications);

  async function loadNotifications() {
    try {
      const list = await api('/api/notifications/list');
      renderNotifications(list);
    } catch (e) {
      await FPModal.alert('Could not load notifications: ' + e.message);
    }
    if (window.FPDiscordWebhook) window.FPDiscordWebhook.refreshStatus();
  }

  function renderNotifications(list) {
    const container = $('notifications-list');
    const empty = $('notifications-empty');
    const badge = $('notifications-badge');
    container.innerHTML = '';

    badge.classList.toggle('hidden', list.length === 0);
    badge.textContent = list.length > 9 ? '9+' : String(list.length);
    empty.classList.toggle('hidden', list.length > 0);

    for (const n of list) {
      const item = document.createElement('div');
      item.className = 'notif-item';
      item.innerHTML = `
        <div class="notif-item-icon"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9"/><path d="M13.73 21a2 2 0 0 1-3.46 0"/></svg></div>
        <div class="notif-item-body">
          <p class="notif-item-title">${escapeHtml(n.title)}</p>
          <p class="notif-item-message">${escapeHtml(n.message)}</p>
          <div class="notif-item-time">${timeAgo(n.createdAt)}</div>
          <div class="notif-item-actions">
            ${n.actionLabel ? `<button class="fm-btn fm-btn-accent notif-update-btn">${escapeHtml(n.actionLabel)}</button>` : ''}
            <button class="fm-btn notif-dismiss-btn">Dismiss</button>
          </div>
        </div>`;

      if (n.actionLabel) {
        item.querySelector('.notif-update-btn').addEventListener('click', () => applyNotificationUpdate(n));
      }
      item.querySelector('.notif-dismiss-btn').addEventListener('click', () => dismissNotification(n.id));
      container.appendChild(item);
    }
  }

  async function dismissNotification(id) {
    try {
      await api('/api/notifications/dismiss', { method: 'POST', body: JSON.stringify({ id }) });
      loadNotifications();
    } catch (e) {
      await FPModal.alert('Could not dismiss notification: ' + e.message);
    }
  }

  async function applyNotificationUpdate(n) {
    if (n.type !== 'update') return;
    if (!(await FPModal.confirm('Download and stage the new FancyPanel version now? It will be applied the next time the server restarts.', {
      title: 'Update FancyPanel', okLabel: 'Update',
    }))) return;
    try {
      const r = await api('/api/notifications/update', { method: 'POST' });
      await dismissNotification(n.id);
      await FPModal.alert(`Version ${r.staged} has been staged. Restart the server to finish updating.`);
    } catch (e) {
      await FPModal.alert('Could not apply update: ' + e.message);
    }
  }

  async function loadActivity() {
    if (state.session.permission !== 'OWNER') return;
    try {
      const entries = await api('/api/activity/list');
      renderActivity(entries);
    } catch (e) {
      await FPModal.alert('Could not load activity: ' + e.message);
    }
  }

  function renderActivity(entries) {
    const timeline = $('activity-timeline');
    timeline.innerHTML = '';

    if (entries.length === 0) {
      const empty = document.createElement('div');
      empty.className = 'file-empty';
      empty.textContent = 'No activity recorded yet.';
      timeline.appendChild(empty);
      return;
    }

    for (const entry of entries) {
      const item = document.createElement('div');
      item.className = 'activity-item';
      item.innerHTML = `
        <div class="activity-avatar">${escapeHtml(entry.username.slice(0, 1).toUpperCase())}</div>
        <div class="activity-body">
          <div class="activity-header">
            <span class="activity-user">${escapeHtml(entry.username)}</span>
            <span class="activity-badge">${escapeHtml(entry.action)}</span>
          </div>
          <div class="activity-card">
            <div class="activity-action">${escapeHtml(entry.action)}</div>
            <div class="activity-meta">
              <span class="activity-perm">${escapeHtml(entry.permission)}</span>
              <span class="activity-time">${timeAgo(entry.timestamp)}</span>
            </div>
            ${entry.detail ? `<div class="activity-detail">${escapeHtml(entry.detail)}</div>` : ''}
          </div>
        </div>`;
      timeline.appendChild(item);
    }
  }

  $('activity-refresh-btn').addEventListener('click', loadActivity);

  function showModal(id) { $(id).classList.remove('hidden'); }
  function hideModal(id) { $(id).classList.add('hidden'); closeAllDropdowns(); }

  function pluginIconOrFallback(hit) {
    if (hit.iconUrl) {
      return `<img class="plugin-card-icon" src="${escapeHtml(hit.iconUrl)}" alt="" loading="lazy">`;
    }
    const initials = (hit.title || '?').trim().slice(0, 2).toUpperCase();
    return `<div class="plugin-card-icon-fallback">${escapeHtml(initials)}</div>`;
  }

  function fmtCount(n) {
    if (n >= 1_000_000) return (n / 1_000_000).toFixed(1) + 'M';
    if (n >= 1_000) return (n / 1_000).toFixed(1) + 'K';
    return String(n);
  }

  state.pluginSource = 'modrinth';
  const PLUGIN_SOURCES = [
    { value: 'modrinth', label: 'Modrinth' },
    { value: 'hangar', label: 'Hangar' },
  ];
  const pluginSourceDropdown = initCustomSelect('plugin-source-select');
  bindDropdownToggle(pluginSourceDropdown);

  function selectPluginSource(item) {
    state.pluginSource = item.value;
    pluginSourceDropdown.trigger.querySelector('span:first-child').textContent = item.label;
    $('plugin-search-input').placeholder = `Search plugins on ${item.label}…`;
    setDropdown(pluginSourceDropdown, PLUGIN_SOURCES, state.pluginSource, selectPluginSource);
  }
  setDropdown(pluginSourceDropdown, PLUGIN_SOURCES, state.pluginSource, selectPluginSource);

  async function searchPlugins() {
    const query = $('plugin-search-input').value.trim();
    const source = state.pluginSource;
    const container = $('plugin-search-results');
    container.innerHTML = '<p class="plugin-empty">Searching…</p>';
    try {
      const hits = await api(`/api/plugins/search?q=${encodeURIComponent(query)}&source=${encodeURIComponent(source)}`);
      container.innerHTML = '';
      if (hits.length === 0) {
        container.innerHTML = '<p class="plugin-empty">No plugins found.</p>';
        return;
      }
      for (const hit of hits) {
        const card = document.createElement('div');
        card.className = 'plugin-card';
        card.innerHTML = `
          <div class="plugin-card-head">
            ${pluginIconOrFallback(hit)}
            <div>
              <div class="plugin-card-title">${escapeHtml(hit.title)}</div>
              <div class="plugin-card-author">by ${escapeHtml(hit.author || 'unknown')}</div>
            </div>
          </div>
          <div class="plugin-card-desc">${escapeHtml(hit.description || '')}</div>
          <div class="plugin-card-footer">
            <span class="plugin-card-downloads">${fmtCount(hit.downloads)} downloads</span>
            <span class="spacer"></span>
            <button class="fm-btn fm-btn-accent plugin-install-btn"${state.isOwner ? '' : ' disabled title="Owner only"'}>Install</button>
          </div>`;
        card.querySelector('.plugin-install-btn').addEventListener('click', () => openPluginInstallModal(hit.projectId, hit.title, hit.source || source));
        container.appendChild(card);
      }
    } catch (e) {
      container.innerHTML = '';
      const err = document.createElement('p');
      err.className = 'plugin-empty';
      err.textContent = 'Search failed: ' + e.message;
      container.appendChild(err);
    }
  }

  $('plugin-search-btn').addEventListener('click', searchPlugins);
  $('plugin-search-input').addEventListener('keydown', (e) => { if (e.key === 'Enter') searchPlugins(); });

  async function uploadPluginJar(file) {
    if (!state.isOwner) return;
    if (!file.name.toLowerCase().endsWith('.jar')) {
      await FPModal.alert('Only .jar files can be installed this way.');
      return;
    }
    const btn = $('plugin-upload-btn');
    const originalLabel = btn.textContent;
    btn.disabled = true;
    btn.textContent = 'Uploading…';
    try {
      const form = new FormData();
      form.append('path', 'plugins');
      form.append('file', file);
      await fetch('/api/files/upload', { method: 'POST', body: form, credentials: 'same-origin' });
      await FPModal.alert(`Installed "${file.name}" to plugins/. A server restart is required to load it.`, 'Plugin installed');
      loadPluginManager();
    } catch (e) {
      await FPModal.alert('Upload failed: ' + e.message);
    } finally {
      btn.disabled = !state.isOwner;
      btn.textContent = originalLabel;
    }
  }

  $('plugin-upload-btn').addEventListener('click', () => $('plugin-upload-input').click());
  $('plugin-upload-input').addEventListener('change', (e) => {
    const file = e.target.files[0];
    if (file) uploadPluginJar(file);
    e.target.value = '';
  });

  const pluginUploadCard = $('plugin-upload-card');
  ['dragenter', 'dragover'].forEach(evt => {
    pluginUploadCard.addEventListener(evt, (e) => {
      e.preventDefault();
      if (state.isOwner) pluginUploadCard.classList.add('drag-over');
    });
  });
  ['dragleave', 'dragend'].forEach(evt => {
    pluginUploadCard.addEventListener(evt, () => pluginUploadCard.classList.remove('drag-over'));
  });
  pluginUploadCard.addEventListener('drop', (e) => {
    e.preventDefault();
    pluginUploadCard.classList.remove('drag-over');
    if (!state.isOwner) return;
    const file = e.dataTransfer.files && e.dataTransfer.files[0];
    if (file) uploadPluginJar(file);
  });

  function initCustomSelect(rootId) {
    const root = $(rootId);
    return {
      root,
      trigger: root.querySelector('.custom-select-trigger'),
      panel: root.querySelector('.custom-select-panel'),
    };
  }

  function closeAllDropdowns() {
    document.querySelectorAll('.custom-select.open').forEach((el) => {
      el.classList.remove('open');
      el.querySelector('.custom-select-panel').classList.add('hidden');
    });
  }
  document.addEventListener('click', (e) => {
    if (!e.target.closest('.custom-select')) closeAllDropdowns();
  });

  function setDropdown(dropdown, items, selectedValue, onSelect) {
    dropdown.panel.innerHTML = '';
    if (items.length === 0) {
      const empty = document.createElement('div');
      empty.className = 'custom-select-empty';
      empty.textContent = 'Nothing to select.';
      dropdown.panel.appendChild(empty);
      return;
    }
    for (const item of items) {
      const opt = document.createElement('button');
      opt.type = 'button';
      opt.className = 'custom-select-option' + (item.value === selectedValue ? ' selected' : '');
      opt.innerHTML = item.sub
        ? `${escapeHtml(item.label)}<span class="custom-select-option-sub">${escapeHtml(item.sub)}</span>`
        : escapeHtml(item.label);
      opt.addEventListener('click', (e) => {
        e.stopPropagation();
        closeAllDropdowns();
        if (onSelect) onSelect(item);
      });
      dropdown.panel.appendChild(opt);
    }
  }

  function bindDropdownToggle(dropdown) {
    dropdown.trigger.addEventListener('click', (e) => {
      e.stopPropagation();
      if (dropdown.trigger.disabled) return;
      const isOpen = dropdown.root.classList.contains('open');
      closeAllDropdowns();
      if (!isOpen) {
        dropdown.root.classList.add('open');
        dropdown.panel.classList.remove('hidden');
      }
    });
  }

  const platformDropdown = initCustomSelect('plugin-install-platform-select');
  const versionDropdown = initCustomSelect('plugin-install-version-select');
  bindDropdownToggle(platformDropdown);
  bindDropdownToggle(versionDropdown);

  async function openPluginInstallModal(projectId, title, source) {
    state.pluginInstallProjectId = projectId;
    state.pluginInstallSource = source || 'modrinth';
    state.pluginInstallPlatform = null;
    state.pluginInstallVersions = [];
    state.pluginInstallFilteredVersions = [];
    $('plugin-install-title').textContent = 'Install ' + title;
    $('plugin-install-error').textContent = '';
    $('plugin-install-version-meta').innerHTML = '';
    $('plugin-install-confirm').disabled = true;

    setDropdown(platformDropdown, [], null);
    platformDropdown.trigger.querySelector('span:first-child').textContent = 'Loading platforms…';
    platformDropdown.trigger.disabled = true;
    setDropdown(versionDropdown, [], null);
    versionDropdown.trigger.querySelector('span:first-child').textContent = 'Choose a platform first…';
    versionDropdown.trigger.disabled = true;

    showModal('plugin-install-modal');
    try {
      const versions = await api(`/api/plugins/versions?id=${encodeURIComponent(projectId)}&source=${encodeURIComponent(state.pluginInstallSource)}`);
      state.pluginInstallVersions = versions;
      if (versions.length === 0) {
        platformDropdown.trigger.querySelector('span:first-child').textContent = 'No downloadable files found';
        return;
      }

      const EXCLUDED_LOADERS = new Set(['forge', 'neoforge', 'fabric', 'quilt', 'velocity', 'waterfall', 'bungeecord']);
      const platforms = [...new Set(versions.flatMap((v) => v.loaders))]
        .filter((l) => !EXCLUDED_LOADERS.has(l.toLowerCase()))
        .sort((a, b) => a.localeCompare(b));

      if (platforms.length === 0) {
        platformDropdown.trigger.querySelector('span:first-child').textContent = 'No supported platform found';
        return;
      }

      platformDropdown.trigger.disabled = false;
      platformDropdown.trigger.querySelector('span:first-child').textContent = 'Choose Platform…';
      setDropdown(
        platformDropdown,
        platforms.map((p) => ({ value: p, label: capitalize(p) })),
        null,
        (item) => selectPluginInstallPlatform(item.value, item.label),
      );
    } catch (e) {
      platformDropdown.trigger.querySelector('span:first-child').textContent = 'Could not load versions';
      $('plugin-install-error').textContent = e.message;
    }
  }

  function selectPluginInstallPlatform(platform, label) {
    state.pluginInstallPlatform = platform;
    platformDropdown.trigger.querySelector('span:first-child').textContent = label;

    const filtered = state.pluginInstallVersions.filter((v) =>
      v.loaders.some((l) => l.toLowerCase() === platform.toLowerCase())
    );
    state.pluginInstallFilteredVersions = filtered;

    $('plugin-install-version-meta').innerHTML = '';
    $('plugin-install-confirm').disabled = true;

    if (filtered.length === 0) {
      versionDropdown.trigger.disabled = true;
      versionDropdown.trigger.querySelector('span:first-child').textContent = 'No versions for this platform';
      setDropdown(versionDropdown, [], null);
      return;
    }

    versionDropdown.trigger.disabled = false;
    versionDropdown.trigger.querySelector('span:first-child').textContent = 'Choose Version…';
    setDropdown(
      versionDropdown,
      filtered.map((v, i) => ({
        value: i,
        label: v.name || v.versionNumber,
        sub: `${v.gameVersions.join(', ')} (${v.loaders.join(', ')})`,
      })),
      null,
      (item) => selectPluginInstallVersion(item.value, item.label),
    );
  }

  function selectPluginInstallVersion(index, label) {
    versionDropdown.trigger.querySelector('span:first-child').textContent = label;
    const v = state.pluginInstallFilteredVersions[index];
    if (!v) { $('plugin-install-version-meta').innerHTML = ''; $('plugin-install-confirm').disabled = true; return; }
    state.pluginInstallSelected = v;
    $('plugin-install-version-meta').innerHTML = `
      <div><span>File:</span> ${escapeHtml(v.fileName)}</div>
      <div><span>Size:</span> ${fmtBytes(v.fileSize)}</div>
      <div><span>Game versions:</span> ${escapeHtml(v.gameVersions.join(', ') || 'unspecified')}</div>
      <div><span>Loaders:</span> ${escapeHtml(v.loaders.join(', ') || 'unspecified')}</div>`;
    $('plugin-install-confirm').disabled = false;
  }

  function capitalize(s) { return s.charAt(0).toUpperCase() + s.slice(1); }

  $('plugin-install-cancel').addEventListener('click', () => hideModal('plugin-install-modal'));

  $('plugin-install-confirm').addEventListener('click', async () => {
    const v = state.pluginInstallSelected;
    if (!v) return;
    $('plugin-install-error').textContent = '';
    $('plugin-install-confirm').disabled = true;
    try {
      const result = await api('/api/plugins/install', { method: 'POST', body: JSON.stringify(v) });
      hideModal('plugin-install-modal');
      await FPModal.alert(result.message || 'Installed.', 'Plugin installed');
      if ($('tab-plugin-manager').classList.contains('active')) loadPluginManager();
    } catch (e) {
      $('plugin-install-error').textContent = e.message;
      $('plugin-install-confirm').disabled = false;
    }
  });

  async function loadPluginManager() {
    const grid = $('plugin-manager-grid');
    grid.innerHTML = '<p class="plugin-empty">Scanning plugins/…</p>';
    try {
      const entries = await api('/api/plugins/installed');
      grid.innerHTML = '';
      if (entries.length === 0) {
        grid.innerHTML = '<p class="plugin-empty">No plugins installed.</p>';
        return;
      }
      for (const entry of entries) {
        const card = document.createElement('div');
        card.className = 'plugin-card plugin-mgr-card' + (entry.loaded ? '' : ' unloaded');
        const badge = entry.loaded
          ? `<span class="plugin-mgr-badge loaded">${entry.enabled ? 'Loaded' : 'Disabled'}</span>`
          : `<span class="plugin-mgr-badge unloaded-badge">Not Loaded</span>`;
        const initials = (entry.name || '?').trim().slice(0, 2).toUpperCase();
        card.innerHTML = `
          <div class="plugin-card-head">
            <div class="plugin-card-icon-fallback">${escapeHtml(initials)}</div>
            <div>
              <div class="plugin-card-title">${escapeHtml(entry.name)}</div>
              <div class="plugin-card-author">${escapeHtml(entry.authors || 'unknown author')}</div>
            </div>
          </div>
          <div class="plugin-card-desc">${escapeHtml(entry.description || '')}</div>
          <div class="plugin-card-footer">
            ${badge}
            <span class="plugin-mgr-version">v${escapeHtml(entry.version || '?')}</span>
          </div>
          <div class="plugin-mgr-actions">
            <button class="fm-btn plugin-cleardata-btn"${(state.isOwner && entry.dataFolderPath) ? '' : ' disabled'} title="${entry.dataFolderPath ? '' : 'No data folder found'}">Clear Data</button>
            <button class="fm-btn admin-remove-btn plugin-delete-btn"${state.isOwner ? '' : ' disabled title="Owner only"'}>Delete</button>
          </div>`;
        card.querySelector('.plugin-cleardata-btn').addEventListener('click', () => confirmClearData(entry));
        card.querySelector('.plugin-delete-btn').addEventListener('click', () => confirmDeletePlugin(entry));
        grid.appendChild(card);
      }
    } catch (e) {
      grid.innerHTML = '';
      const err = document.createElement('p');
      err.className = 'plugin-empty';
      err.textContent = 'Could not load plugins: ' + e.message;
      grid.appendChild(err);
    }
  }

  $('plugin-manager-refresh-btn').addEventListener('click', loadPluginManager);

  function openPluginConfirmModal({ title, body, paths, dangerLabel, onConfirm }) {
    $('plugin-confirm-title').textContent = title;
    $('plugin-confirm-body').textContent = body;
    $('plugin-confirm-error').textContent = '';
    $('plugin-confirm-danger').textContent = dangerLabel || 'Delete';
    $('plugin-confirm-paths').innerHTML = paths.map(p => escapeHtml(p)).join('<br>');
    state.pluginConfirmHandler = onConfirm;
    showModal('plugin-confirm-modal');
  }

  $('plugin-confirm-cancel').addEventListener('click', () => hideModal('plugin-confirm-modal'));

  $('plugin-confirm-danger').addEventListener('click', async () => {
    if (!state.pluginConfirmHandler) return;
    $('plugin-confirm-error').textContent = '';
    $('plugin-confirm-danger').disabled = true;
    try {
      await state.pluginConfirmHandler();
      hideModal('plugin-confirm-modal');
      loadPluginManager();
    } catch (e) {
      $('plugin-confirm-error').textContent = e.message;
    } finally {
      $('plugin-confirm-danger').disabled = false;
    }
  });

  function confirmDeletePlugin(entry) {
    const paths = [entry.jarPath, entry.dataFolderPath].filter(Boolean);
    openPluginConfirmModal({
      title: `Delete ${entry.name}`,
      body: entry.dataFolderPath
        ? 'This permanently deletes the plugin\'s jar and its entire data folder. This cannot be undone.'
        : 'This permanently deletes the plugin\'s jar. This cannot be undone.',
      paths,
      dangerLabel: 'Delete',
      onConfirm: () => api('/api/plugins/delete', {
        method: 'POST',
        body: JSON.stringify({ jarPath: entry.jarPath, dataFolderPath: entry.dataFolderPath || null }),
      }),
    });
  }

  function confirmClearData(entry) {
    openPluginConfirmModal({
      title: `Clear Data — ${entry.name}`,
      body: 'This deletes the plugin\'s data folder only - the jar stays installed and will recreate its config on next start.',
      paths: [entry.dataFolderPath],
      dangerLabel: 'Clear Data',
      onConfirm: () => api('/api/plugins/clear-data', {
        method: 'POST',
        body: JSON.stringify({ dataFolderPath: entry.dataFolderPath }),
      }),
    });
  }

  const SOFTWARE_INCOMPATIBLE_DETAIL = {
    fabric: 'Fabric servers run mods loaded through Fabric Loader, not Bukkit/Spigot plugins - there is no plugins/ folder for FancyPanel to run from.',
    vanilla: 'Vanilla is the unmodified server from Mojang - it has no plugin or mod support at all.',
    forge: 'Forge servers run mods loaded through Forge, not Bukkit/Spigot plugins - there is no plugins/ folder for FancyPanel to run from.',
    velocity: 'Velocity is a proxy that sits in front of your servers, not a game server itself - nothing in plugins/ runs on a proxy.',
  };

  async function loadSoftwareList() {
    const grid = $('software-card-grid');
    grid.innerHTML = '<p class="plugin-empty">Loading…</p>';
    try {
      const list = await api('/api/software/list');
      grid.innerHTML = '';
      for (const sw of list) {
        const card = document.createElement('div');
        card.className = 'software-card';
        const badge = sw.bukkitBased
          ? '<span class="software-card-badge compatible">FancyPanel keeps working</span>'
          : '<span class="software-card-badge incompatible">Breaks FancyPanel</span>';
        card.innerHTML = `
          <div class="software-card-head">
            <div class="software-card-icon">${escapeHtml(sw.icon || '?')}</div>
            <div>
              <div class="software-card-title">${escapeHtml(sw.name)}</div>
              ${badge}
            </div>
          </div>
          <div class="software-card-desc">${escapeHtml(sw.description || '')}</div>
          <div class="software-card-footer">
            <span class="spacer"></span>
            <button class="fm-btn fm-btn-accent software-install-btn"${state.isOwner ? '' : ' disabled title="Owner only"'}>Install</button>
          </div>`;
        card.querySelector('.software-install-btn').addEventListener('click', () => startSoftwareInstall(sw));
        grid.appendChild(card);
      }
    } catch (e) {
      grid.innerHTML = '';
      const err = document.createElement('p');
      err.className = 'plugin-empty';
      err.textContent = 'Could not load software list: ' + e.message;
      grid.appendChild(err);
    }
  }

  function startSoftwareInstall(sw) {
    if (!sw.bukkitBased) {
      $('software-incompatible-name').textContent = sw.name;
      $('software-incompatible-detail').textContent = SOFTWARE_INCOMPATIBLE_DETAIL[sw.id] || '';
      showModal('software-incompatible-modal');
      const onContinue = () => {
        $('software-incompatible-continue').removeEventListener('click', onContinue);
        hideModal('software-incompatible-modal');
        openSoftwareInstallModal(sw);
      };
      $('software-incompatible-continue').addEventListener('click', onContinue);
      $('software-incompatible-cancel').onclick = () => hideModal('software-incompatible-modal');
      return;
    }
    openSoftwareInstallModal(sw);
  }

  const softwareVersionDropdown = initCustomSelect('software-install-version-select');
  bindDropdownToggle(softwareVersionDropdown);

  async function openSoftwareInstallModal(sw) {
    state.softwareInstallType = sw.id;
    state.softwareInstallVersion = null;
    $('software-install-title').textContent = 'Install ' + sw.name;
    $('software-install-error').textContent = '';
    $('software-install-confirm').disabled = true;

    setDropdown(softwareVersionDropdown, [], null);
    softwareVersionDropdown.trigger.querySelector('span:first-child').textContent = 'Loading versions…';
    softwareVersionDropdown.trigger.disabled = true;

    showModal('software-install-modal');
    try {
      const versions = await api(`/api/software/versions?type=${encodeURIComponent(sw.id)}`);
      if (versions.length === 0) {
        softwareVersionDropdown.trigger.querySelector('span:first-child').textContent = 'No versions found';
        return;
      }
      softwareVersionDropdown.trigger.disabled = false;
      softwareVersionDropdown.trigger.querySelector('span:first-child').textContent = 'Choose Version…';
      setDropdown(
        softwareVersionDropdown,
        versions.map((v) => ({ value: v, label: v })),
        null,
        (item) => {
          state.softwareInstallVersion = item.value;
          softwareVersionDropdown.trigger.querySelector('span:first-child').textContent = item.label;
          $('software-install-confirm').disabled = false;
        },
      );
    } catch (e) {
      softwareVersionDropdown.trigger.querySelector('span:first-child').textContent = 'Could not load versions';
      $('software-install-error').textContent = e.message;
    }
  }

  $('software-install-cancel').addEventListener('click', () => hideModal('software-install-modal'));

  $('software-install-confirm').addEventListener('click', async () => {
    if (!state.softwareInstallType || !state.softwareInstallVersion) return;
    $('software-install-error').textContent = '';
    $('software-install-confirm').disabled = true;
    try {
      const result = await api('/api/software/install', {
        method: 'POST',
        body: JSON.stringify({ type: state.softwareInstallType, version: state.softwareInstallVersion }),
      });
      hideModal('software-install-modal');
      await FPModal.alert(result.message || 'Installed.', 'Software installed');
    } catch (e) {
      $('software-install-error').textContent = e.message;
    } finally {
      $('software-install-confirm').disabled = false;
    }
  });

  $('promo-banner-close').addEventListener('click', () => {
    $('promo-banner').classList.add('dismissed');
  });

  (async () => {
    try {
      const result = await api('/api/session');
      state.session = result;
      showApp();
    } catch (e) {
      // No valid session cookie (e.g. after a server restart) - fall back to the
      // remembered username/password, if any, before giving up to the login screen.
      if (await tryAutoLogin()) {
        showApp();
      }
    } finally {
      if (window.BootLoading) window.BootLoading.hide();
    }
  })();
})();