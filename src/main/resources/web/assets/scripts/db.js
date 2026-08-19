(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const PERM_RANK = { REGULAR: 0, STAFF: 1, DEV: 2, OWNER: 3 };

  const state = {
    dbName: null,
    mode: null,
    password: null,
    tables: [],
    activeTable: null,
    columns: [],
  };

  function getRouteFromUrl() {
    const path = decodeURI(location.pathname);
    const m = path.match(/^\/databases\/([^/]+)\/(table-editor|console)\/?$/);
    if (!m) return null;
    return { name: m[1], mode: m[2] };
  }

  async function api(path, options = {}) {
    const res = await fetch(path, {
      credentials: 'same-origin',
      headers: options.body ? { 'Content-Type': 'application/json' } : {},
      ...options,
    });
    let json = null;
    try { json = await res.json(); } catch (e) {  }
    if (!res.ok) {
      const err = new Error((json && json.error) || `Request failed (${res.status})`);
      err.status = res.status;
      throw err;
    }
    return json;
  }

  async function dbGet(path) {
    try {
      return await api(path);
    } catch (e) {
      if (e.status === 401) {
        if (!state.password) {
          const pw = await FPModal.prompt('This database is password protected. Enter the password:', '', 'Password required');
          if (pw === null) throw e;
          state.password = pw;
        }
        return dbPost(path, {});
      }
      throw e;
    }
  }

  async function dbPost(path, body) {
    const payload = Object.assign({}, body);
    if (state.password) payload.password = state.password;
    try {
      return await api(path, { method: 'POST', body: JSON.stringify(payload) });
    } catch (e) {
      if (e.status === 401 && !state.password) {
        // Database is password protected and we haven't asked yet.
        const pw = await FPModal.prompt('This database is password protected. Enter the password:', '', 'Password required');
        if (pw === null) throw e;
        state.password = pw;
        return dbPost(path, body);
      }
      if (e.status === 403 && state.password !== null) {
        // We sent a password but it was wrong — ask again.
        state.password = null;
        const pw = await FPModal.prompt('Incorrect password. Try again:', '', 'Password required');
        if (pw === null) throw e;
        state.password = pw;
        return dbPost(path, body);
      }
      throw e;
    }
  }

  function showEmpty(message, showLoginLink) {
    $('db-body').innerHTML = '';
    const empty = document.createElement('div');
    empty.className = 'db-empty';
    empty.id = 'db-empty';
    empty.innerHTML = `<div>${message}</div>` + (showLoginLink ? '<a href="/">Go to the login screen</a>' : '');
    $('db-body').appendChild(empty);
  }

  function setNavActive(mode) {
    $('db-nav-table-editor').classList.toggle('active', mode === 'table-editor');
    $('db-nav-console').classList.toggle('active', mode === 'console');
  }

  function fmtBytes(n) {
    if (n < 0 || n == null) return '--';
    const units = ['B', 'KB', 'MB', 'GB', 'TB'];
    let i = 0;
    while (n >= 1024 && i < units.length - 1) { n /= 1024; i++; }
    return `${n.toFixed(1)} ${units[i]}`;
  }

  async function renderTableEditor() {
    $('db-body').innerHTML = `
      <div class="db-tables-list" id="db-tables-list"></div>
      <div class="db-editor-main" id="db-editor-main">
        <div class="db-empty">Select a table on the left, or create one.</div>
      </div>`;

    const list = $('db-tables-list');
    const addTableBtn = document.createElement('button');
    addTableBtn.className = 'fm-btn fm-btn-accent';
    addTableBtn.style.width = '100%';
    addTableBtn.style.marginBottom = '10px';
    addTableBtn.textContent = '＋ New Table';
    addTableBtn.addEventListener('click', createTableFlow);
    list.appendChild(addTableBtn);

    try {
      const result = await dbGet(`/api/databases/${encodeURIComponent(state.dbName)}/tables/json`);
      state.tables = result.tables || [];
    } catch (e) {
      showEmpty('Could not load tables: ' + e.message, false);
      return;
    }

    renderTablesList();
    if (state.tables.length > 0) {
      selectTable(state.tables[0].name);
    }
  }

  function renderTablesList() {
    const list = $('db-tables-list');
    list.querySelectorAll('.db-table-btn').forEach((b) => b.remove());
    for (const t of state.tables) {
      const btn = document.createElement('button');
      btn.className = 'db-table-btn' + (t.name === state.activeTable ? ' active' : '');
      btn.innerHTML = `${escapeHtml(t.name)}<span class="db-row-count">${t.rowCount}</span>`;
      btn.addEventListener('click', () => selectTable(t.name));
      list.appendChild(btn);
    }
  }

  async function createTableFlow() {
    const name = await FPModal.prompt('New table name:', '', 'New Table');
    if (!name) return;
    const colSpec = await FPModal.prompt('Columns, comma-separated as name:type (types: TEXT, INTEGER, REAL, BLOB, NUMERIC, BOOLEAN, DATETIME). Example: id:INTEGER, name:TEXT', 'id:INTEGER, name:TEXT', 'Columns');
    if (colSpec === null) return;
    const columns = colSpec.split(',').map((s) => s.trim()).filter(Boolean).map((s) => {
      const [colName, colType] = s.split(':').map((x) => (x || '').trim());
      return { name: colName, type: colType || 'TEXT' };
    });
    try {
      await dbPost(`/api/databases/${encodeURIComponent(state.dbName)}/table/create`, { table: name, columns });
      await renderTableEditor();
    } catch (e) {
      await FPModal.alert('Could not create table: ' + e.message);
    }
  }

  async function selectTable(tableName) {
    state.activeTable = tableName;
    renderTablesList();
    const main = $('db-editor-main');
    main.innerHTML = '<div class="db-empty">Loading…</div>';

    let data;
    try {
      data = await dbGet(`/api/databases/${encodeURIComponent(state.dbName)}/table/${encodeURIComponent(tableName)}/json`);
    } catch (e) {
      main.innerHTML = `<div class="db-empty">Could not load table: ${escapeHtml(e.message)}</div>`;
      return;
    }

    state.columns = data.columns;
    main.innerHTML = '';

    const toolbar = document.createElement('div');
    toolbar.className = 'db-editor-toolbar';
    toolbar.innerHTML = `
      <button id="db-add-row-btn" class="fm-btn fm-btn-accent">＋ Add Row</button>
      <button id="db-add-col-btn" class="fm-btn">＋ Add Column</button>
      <button id="db-drop-col-btn" class="fm-btn">Drop Column</button>
      <button id="db-refresh-table-btn" class="fm-btn">↻ Refresh</button>
      <span class="spacer"></span>
      <button id="db-drop-table-btn" class="fm-btn admin-remove-btn">Drop Table</button>
    `;
    main.appendChild(toolbar);

    const gridWrap = document.createElement('div');
    gridWrap.className = 'db-grid-wrap';
    main.appendChild(gridWrap);

    renderGrid(gridWrap, data);

    $('db-refresh-table-btn').addEventListener('click', () => selectTable(tableName));
    $('db-add-row-btn').addEventListener('click', () => addRowFlow(tableName));
    $('db-add-col-btn').addEventListener('click', () => addColumnFlow(tableName));
    $('db-drop-col-btn').addEventListener('click', () => dropColumnFlow(tableName));
    $('db-drop-table-btn').addEventListener('click', () => dropTableFlow(tableName));
  }

  function escapeHtml(s) {
    return String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  }

  function renderGrid(container, data) {
    const table = document.createElement('table');
    table.className = 'db-grid';

    const thead = document.createElement('thead');
    const headRow = document.createElement('tr');
    for (const col of data.columns) {
      const th = document.createElement('th');
      th.textContent = col;
      headRow.appendChild(th);
    }
    const actionTh = document.createElement('th');
    actionTh.textContent = '';
    headRow.appendChild(actionTh);
    thead.appendChild(headRow);
    table.appendChild(thead);

    const tbody = document.createElement('tbody');
    for (const row of data.rows) {
      const tr = document.createElement('tr');
      const rowid = row._rowid_;
      for (const col of data.columns) {
        const td = document.createElement('td');
        if (col === '_rowid_') continue;
        const value = row[col];
        td.textContent = value === null || value === undefined ? '' : value;
        td.contentEditable = 'true';
        td.dataset.col = col;
        td.addEventListener('blur', async () => {
          const newValue = td.textContent;
          if (newValue === (value === null || value === undefined ? '' : String(value))) return;
          try {
            await dbPost(`/api/databases/${encodeURIComponent(state.dbName)}/table/${encodeURIComponent(state.activeTable)}/row/update`, {
              rowid,
              values: { [col]: newValue === '' ? null : newValue },
            });
          } catch (e) {
            await FPModal.alert('Could not save cell: ' + e.message);
            td.textContent = value === null || value === undefined ? '' : value;
          }
        });
        tr.appendChild(td);
      }
      const actionTd = document.createElement('td');
      actionTd.className = 'db-row-action';
      actionTd.textContent = '✕';
      actionTd.title = 'Delete row';
      actionTd.addEventListener('click', async () => {
        if (!(await FPModal.confirm('Delete this row?', { title: 'Delete row', danger: true, okLabel: 'Delete' }))) return;
        try {
          await dbPost(`/api/databases/${encodeURIComponent(state.dbName)}/table/${encodeURIComponent(state.activeTable)}/row/delete`, { rowid });
          selectTable(state.activeTable);
        } catch (e) {
          await FPModal.alert('Could not delete row: ' + e.message);
        }
      });
      tr.appendChild(actionTd);
      tbody.appendChild(tr);
    }
    table.appendChild(tbody);
    container.appendChild(table);

    if (data.truncated) {
      const note = document.createElement('div');
      note.className = 'db-status';
      note.style.padding = '8px 14px';
      note.textContent = 'Showing the first 1000 rows.';
      container.appendChild(note);
    }
  }

  async function addRowFlow(tableName) {
    const values = {};
    for (const col of state.columns) {
      if (col === '_rowid_') continue;
      const v = await FPModal.prompt(`Value for "${col}" (leave blank for NULL):`, '', 'New Row');
      if (v === null) return;
      values[col] = v === '' ? null : v;
    }
    try {
      await dbPost(`/api/databases/${encodeURIComponent(state.dbName)}/table/${encodeURIComponent(tableName)}/row/insert`, { values });
      selectTable(tableName);
    } catch (e) {
      await FPModal.alert('Could not add row: ' + e.message);
    }
  }

  async function addColumnFlow(tableName) {
    const name = await FPModal.prompt('New column name:', '', 'Add Column');
    if (!name) return;
    const type = await FPModal.prompt('Column type (TEXT, INTEGER, REAL, BLOB, NUMERIC, BOOLEAN, DATETIME):', 'TEXT', 'Add Column');
    if (type === null) return;
    try {
      await dbPost(`/api/databases/${encodeURIComponent(state.dbName)}/table/${encodeURIComponent(tableName)}/column/add`, { column: name, type });
      selectTable(tableName);
    } catch (e) {
      await FPModal.alert('Could not add column: ' + e.message);
    }
  }

  async function dropColumnFlow(tableName) {
    const name = await FPModal.prompt('Column name to drop:', '', 'Drop Column');
    if (!name) return;
    if (!(await FPModal.confirm(`Drop column "${name}"? This can't be undone.`, { title: 'Drop column', danger: true, okLabel: 'Drop' }))) return;
    try {
      await dbPost(`/api/databases/${encodeURIComponent(state.dbName)}/table/${encodeURIComponent(tableName)}/column/drop`, { column: name });
      selectTable(tableName);
    } catch (e) {
      await FPModal.alert('Could not drop column: ' + e.message);
    }
  }

  async function dropTableFlow(tableName) {
    if (!(await FPModal.confirm(`Permanently drop table "${tableName}"? This can't be undone.`, { title: 'Drop table', danger: true, okLabel: 'Drop' }))) return;
    try {
      await dbPost(`/api/databases/${encodeURIComponent(state.dbName)}/table/${encodeURIComponent(tableName)}/drop`, {});
      await renderTableEditor();
    } catch (e) {
      await FPModal.alert('Could not drop table: ' + e.message);
    }
  }

  // ------------------------------------------------------------------
  // Console
  // ------------------------------------------------------------------

  let consoleEditor = null;

  function ensureMonaco() {
    return new Promise((resolve) => {
      if (window.monaco) { resolve(); return; }
      require.config({ paths: { vs: 'https://cdnjs.cloudflare.com/ajax/libs/monaco-editor/0.49.0/min/vs' } });
      require(['vs/editor/editor.main'], () => resolve());
    });
  }

  async function renderConsole() {
    $('db-body').innerHTML = `
      <div class="db-console-main">
        <div id="db-console-output" class="console-output big"></div>
        <div class="db-console-input-row">
          <div id="db-console-monaco"></div>
          <div class="db-console-input-actions">
            <span class="db-console-hint">Ctrl/Cmd+Enter to run</span>
            <button id="db-console-run" class="fm-btn fm-btn-accent">Run</button>
          </div>
        </div>
      </div>`;

    const output = $('db-console-output');
    const runBtn = $('db-console-run');

    await ensureMonaco();
    consoleEditor = monaco.editor.create($('db-console-monaco'), {
      value: '',
      language: 'sql',
      theme: 'vs-dark',
      automaticLayout: true,
      minimap: { enabled: false },
      fontSize: 13,
      scrollBeyondLastLine: false,
      wordWrap: 'on',
    });
    consoleEditor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.Enter, () => run());

    function log(html, cls) {
      const line = document.createElement('div');
      if (cls) line.className = cls;
      line.innerHTML = html;
      output.appendChild(line);
      output.scrollTop = output.scrollHeight;
    }

    async function run() {
      const sql = consoleEditor.getValue().trim();
      if (!sql) return;
      log(`<strong>&gt; ${escapeHtml(sql)}</strong>`);
      runBtn.disabled = true;
      try {
        const result = await dbPost(`/api/databases/${encodeURIComponent(state.dbName)}/query`, { sql });
        if (result.columns) {
          if (result.rows.length === 0) {
            log('(0 rows)');
          } else {
            const table = document.createElement('table');
            table.className = 'db-result-table';
            const thead = document.createElement('thead');
            const hr = document.createElement('tr');
            for (const c of result.columns) {
              const th = document.createElement('th');
              th.textContent = c;
              hr.appendChild(th);
            }
            thead.appendChild(hr);
            table.appendChild(thead);
            const tbody = document.createElement('tbody');
            for (const row of result.rows) {
              const tr = document.createElement('tr');
              for (const c of result.columns) {
                const td = document.createElement('td');
                const v = row[c];
                td.textContent = v === null || v === undefined ? 'NULL' : v;
                tr.appendChild(td);
              }
              tbody.appendChild(tr);
            }
            table.appendChild(tbody);
            output.appendChild(table);
            if (result.truncated) log('(showing the first 1000 rows)');
          }
        } else {
          log(`${result.updated} row(s) affected.`);
        }
      } catch (e) {
        log(escapeHtml(e.message), 'error');
      } finally {
        runBtn.disabled = false;
        output.scrollTop = output.scrollHeight;
      }
    }

    runBtn.addEventListener('click', run);
    consoleEditor.focus();
  }

  // ------------------------------------------------------------------
  // Boot
  // ------------------------------------------------------------------

  function wireNav(name) {
    $('db-nav-table-editor').addEventListener('click', (e) => {
      e.preventDefault();
      location.href = `/databases/${encodeURIComponent(name)}/table-editor`;
    });
    $('db-nav-console').addEventListener('click', (e) => {
      e.preventDefault();
      location.href = `/databases/${encodeURIComponent(name)}/console`;
    });
  }

  (async () => {
    const route = getRouteFromUrl();
    if (!route) {
      $('db-name').textContent = 'No database selected';
      showEmpty('This page opens a specific database, e.g. <code>/databases/mydb/table-editor</code>.', false);
      if (window.BootLoading) window.BootLoading.hide();
      return;
    }

    state.dbName = route.name;
    state.mode = route.mode;
    $('db-name').textContent = route.name;
    wireNav(route.name);
    setNavActive(route.mode);

    let session;
    try {
      session = await api('/api/session');
    } catch (e) {
      showEmpty("You're not logged in. Log in on the main panel, then reopen this tab.", true);
      if (window.BootLoading) window.BootLoading.hide();
      return;
    }

    $('db-status').textContent = `Signed in as ${session.username} (${session.permission})`;

    if ((PERM_RANK[session.permission] ?? 0) < PERM_RANK.OWNER) {
      showEmpty("Databases are Owner-only. Your permission tier can't open this page.", false);
      if (window.BootLoading) window.BootLoading.hide();
      return;
    }

    if (route.mode === 'table-editor') {
      await renderTableEditor();
    } else {
      await renderConsole();
    }

    if (window.BootLoading) window.BootLoading.hide();
  })();
})();
