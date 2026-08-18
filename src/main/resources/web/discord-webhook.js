(() => {
  'use strict';

  // Talks to /api/webhook/* and drives the "Discord Webhook" card on the
  // Notifications & Updates tab. Exposes window.FPDiscordWebhook for app.js.

  const $ = (id) => document.getElementById(id);

  async function api(path, options = {}) {
    const res = await fetch(path, {
      credentials: 'same-origin',
      headers: options.body ? { 'Content-Type': 'application/json' } : {},
      ...options,
    });
    let json = null;
    try { json = await res.json(); } catch (e) { /* not json, fine */ }
    if (!res.ok) {
      throw new Error((json && json.error) || `Request failed (${res.status})`);
    }
    return json;
  }

  function setStatus(configured, preview) {
    const dot = $('webhook-status-dot');
    const text = $('webhook-status-text');
    if (!dot || !text) return;
    dot.classList.toggle('online', configured);
    dot.classList.toggle('offline', !configured);
    text.textContent = configured ? `Connected (${preview || 'saved'})` : 'Not connected';
    $('webhook-save-btn').textContent = configured ? 'Update' : 'Connect';
    $('webhook-test-btn').disabled = !configured;
    $('webhook-remove-btn').disabled = !configured;
  }

  async function refreshStatus() {
    try {
      const s = await api('/api/webhook/status');
      setStatus(s.configured, s.urlPreview);
      if (!s.configured) $('webhook-url-input').value = '';
    } catch (e) {
      setStatus(false);
    }
  }

  async function saveWebhook() {
    const url = $('webhook-url-input').value.trim();
    if (!url) {
      await FPModal.alert('Enter a Discord webhook URL first.');
      return;
    }
    const btn = $('webhook-save-btn');
    btn.disabled = true;
    try {
      await api('/api/webhook/set', { method: 'POST', body: JSON.stringify({ url }) });
      $('webhook-url-input').value = '';
      await refreshStatus();
    } catch (e) {
      await FPModal.alert('Could not save webhook: ' + e.message);
    } finally {
      btn.disabled = false;
    }
  }

  async function testWebhook() {
    const btn = $('webhook-test-btn');
    btn.disabled = true;
    try {
      await api('/api/webhook/test', { method: 'POST' });
      await FPModal.alert('Test embed sent - check your Discord channel!');
    } catch (e) {
      await FPModal.alert('Could not send test message: ' + e.message);
    } finally {
      btn.disabled = false;
    }
  }

  async function removeWebhook() {
    if (!(await FPModal.confirm('Disconnect this Discord webhook? Notifications will stop forwarding.', {
      title: 'Disconnect webhook', danger: true, okLabel: 'Disconnect',
    }))) return;
    try {
      await api('/api/webhook/remove', { method: 'POST' });
      await refreshStatus();
    } catch (e) {
      await FPModal.alert('Could not disconnect: ' + e.message);
    }
  }

  function init() {
    $('webhook-save-btn').addEventListener('click', saveWebhook);
    $('webhook-test-btn').addEventListener('click', testWebhook);
    $('webhook-remove-btn').addEventListener('click', removeWebhook);
    $('webhook-url-input').addEventListener('keydown', (e) => { if (e.key === 'Enter') saveWebhook(); });
  }

  document.addEventListener('DOMContentLoaded', init);

  window.FPDiscordWebhook = { refreshStatus };
})();
