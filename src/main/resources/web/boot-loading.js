(() => {
  'use strict';

  const FACTS = [
    'Did you know FancyPanel was built for servers that don\'t have a real server panel?',
    'FancyPanel runs as a single plugin - no separate daemon, no extra process, no Docker required.',
    'The Plugin Installer talks directly to Modrinth and Hangar, so you never have to leave the panel to find a plugin.',
    'The console you\'re about to see is a live tail of the real server log, not a polling loop.',
    'Sub-users can be scoped down to read-only access - handy for giving a moderator eyes on the console without giving them the keys.',
    'The file editor is powered by Monaco, the same editor that powers VS Code.',
    'Regular-permission users get an IP-redacted console, so player IPs never leak to eyes that shouldn\'t see them.',
    'The Software tab can swap your server between Paper, Purpur, Fabric, Vanilla, Forge, and Velocity without touching a terminal.',
    'FancyPanel keeps an activity log of every meaningful action taken from the panel, not just logins.',
    'Every plugin install is checksum-verified against what Modrinth or Hangar reports before it\'s allowed near your plugins/ folder.',
    'You\'re looking at a panel that costs nothing extra to run - it\'s just a plugin sitting on hardware you already have.',
    'The theme you picked (or didn\'t) is stored in a cookie, so this loading screen already knew whether to go light or dark.',
  ];

  let idx = Math.floor(Math.random() * FACTS.length);
  let intervalId = null;

  function paint() {
    const el = document.getElementById('boot-loading-fact');
    if (!el) return;
    el.classList.add('boot-fact-swap');
    setTimeout(() => {
      el.textContent = FACTS[idx];
      el.classList.remove('boot-fact-swap');
    }, 220);
    idx = (idx + 1) % FACTS.length;
  }

  function start() {
    paint();
    intervalId = setInterval(paint, 3200);
  }

  function hide() {
    if (intervalId) {
      clearInterval(intervalId);
      intervalId = null;
    }
    const overlay = document.getElementById('boot-loading');
    if (!overlay) return;
    overlay.classList.add('boot-loading-hidden');
    setTimeout(() => overlay.remove(), 400);
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', start);
  } else {
    start();
  }

  setTimeout(hide, 15000);

  window.BootLoading = { hide };
})();