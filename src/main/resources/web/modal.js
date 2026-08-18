(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);

  function ensureMarkup() {
    if ($('generic-modal')) return;
    const overlay = document.createElement('div');
    overlay.id = 'generic-modal';
    overlay.className = 'modal-overlay hidden';
    overlay.innerHTML = `
      <div class="modal-box">
        <h3 id="generic-modal-title"></h3>
        <p id="generic-modal-message" class="generic-modal-message"></p>
        <input type="text" id="generic-modal-input" class="hidden">
        <div class="modal-actions">
          <button id="generic-modal-cancel" class="fm-btn">Cancel</button>
          <button id="generic-modal-ok" class="fm-btn fm-btn-accent">OK</button>
        </div>
      </div>`;
    document.body.appendChild(overlay);
  }

  function open({ title, message, input = false, inputValue = '', danger = false, okLabel = 'OK', showCancel = true }) {
    ensureMarkup();
    return new Promise((resolve) => {
      const overlay = $('generic-modal');
      const okBtn = $('generic-modal-ok');
      const cancelBtn = $('generic-modal-cancel');
      const inputEl = $('generic-modal-input');

      $('generic-modal-title').textContent = title;
      $('generic-modal-message').textContent = message;
      $('generic-modal-message').classList.toggle('hidden', !message);

      inputEl.classList.toggle('hidden', !input);
      inputEl.value = input ? inputValue : '';

      cancelBtn.classList.toggle('hidden', !showCancel);
      okBtn.textContent = okLabel;
      okBtn.classList.toggle('modal-btn-danger', danger);

      overlay.classList.remove('hidden');
      if (input) {
        inputEl.focus();
        inputEl.select();
      } else {
        okBtn.focus();
      }

      function cleanup(result) {
        overlay.classList.add('hidden');
        okBtn.classList.remove('modal-btn-danger');
        okBtn.removeEventListener('click', onOk);
        cancelBtn.removeEventListener('click', onCancel);
        overlay.removeEventListener('mousedown', onOverlayClick);
        document.removeEventListener('keydown', onKeydown);
        resolve(result);
      }
      function onOk() { cleanup(input ? inputEl.value : true); }
      function onCancel() { cleanup(input ? null : false); }
      function onOverlayClick(e) { if (e.target === overlay) onCancel(); }
      function onKeydown(e) {
        if (e.key === 'Enter') { e.preventDefault(); onOk(); }
        else if (e.key === 'Escape') { e.preventDefault(); onCancel(); }
      }

      okBtn.addEventListener('click', onOk);
      cancelBtn.addEventListener('click', onCancel);
      overlay.addEventListener('mousedown', onOverlayClick);
      document.addEventListener('keydown', onKeydown);
    });
  }

  window.FPModal = {
    alert(message, title = 'Notice') {
      return open({ title, message, showCancel: false, okLabel: 'OK' });
    },
    confirm(message, { title = 'Please confirm', danger = false, okLabel = 'Confirm' } = {}) {
      return open({ title, message, showCancel: true, okLabel, danger });
    },
    prompt(message, defaultValue = '', title = 'Input required') {
      return open({ title, message, input: true, inputValue: defaultValue, showCancel: true, okLabel: 'OK' });
    },
  };

  const COOKIE_CONSENT_KEY = 'fnp_cookie_consent_accepted';

  function showCookieConsent() {
    if (localStorage.getItem(COOKIE_CONSENT_KEY) === '1') return;

    const overlay = document.createElement('div');
    overlay.id = 'cookie-consent-modal';
    overlay.className = 'modal-overlay';
    overlay.innerHTML = `
      <div class="modal-box cookie-consent-box">
        <div class="cookie-consent-icon">🍪</div>
        <h3>We Use Cookies</h3>
        <p class="generic-modal-message">
          FancyPanel stores a small session cookie in your browser so you stay logged in
          between visits, and uses your browser's local storage to remember preferences
          like this one. Nothing here is shared with anyone outside this server - it's a
          self-hosted panel, not a tracking network.
        </p>
        <p class="generic-modal-message cookie-consent-fine-print">
          By continuing to use this panel, you agree to this use of cookies and local
          storage on this device.
        </p>
        <div class="modal-actions">
          <button id="cookie-consent-accept" class="fm-btn fm-btn-accent">Got it, thanks</button>
        </div>
      </div>`;
    document.body.appendChild(overlay);

    $('cookie-consent-accept').addEventListener('click', () => {
      localStorage.setItem(COOKIE_CONSENT_KEY, '1');
      overlay.remove();
    });
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', showCookieConsent);
  } else {
    showCookieConsent();
  }
})();
