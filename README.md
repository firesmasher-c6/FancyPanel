# FancyPanel 1.2.4

**a free, self-hosted web control panel for your Minecraft server. No Pterodactyl, no third-party hosting dashboard, no paywalls.**

Drop the plugin in, open your server's IP in a browser, and you've got a full control panel: live console, real-time performance graphs, power controls, a file manager, server configuration, and a plugin installer — all running from inside the server itself.

## Requirements

- **Server software:** Paper (or a Paper fork — Purpur, Pufferfish, DivineMC, Leaves, Canvas, etc.)
- **Minecraft version:** 1.21.1+
- **Java:** 21 or newer

## Installation

1. Download `FancyPanel.jar` from this release.
2. Drop it into your server's `plugins/` folder.
3. Start (or restart) your server.
4. Open `http://YOUR_SERVER_IP:PORT`/`http://YOUR_IP_SUBDOMAIN:PORT` in a browser and log in.

Your panel password and access options live in `fancypanel.yml`, generated automatically on first launch — check the console output after your first boot for the default login details.

## What's in 1.2.4

### Dashboard
- 📜 **More Themes** - Select your favorite themes! Choose any between, The default theme, windows 10 or 7 styling or try the pterodactyl panel theme!

### Permission Tiers

| Tier    | Console        | Files        | Commands | Power | User Management |
|---------|----------------|--------------|----------|-------|------------------|
| Regular | View only      | View only    | ❌       | ❌    | ❌               |
| Staff   | View only      | View + Edit  | ❌       | ❌    | ❌               |
| Dev     | View + Run     | Full         | ✅       | ✅    | ❌               |
| Owner   | Full           | Full         | ✅       | ✅    | ✅               |

## Known Limitations

- The `.yml`/`.yaml` config editor only edits simple one-line scalar values (`key: value`). Lists, flow collections (`[...]`/`{...}`), and multi-line block scalars are intentionally left untouched — those still need the Monaco editor.
- The Configuration tab's auto-detection covers well-known server/software files and one level deep into each plugin's own data folder; deeply nested plugin configs need to be opened manually via the custom path field or the File Manager.

## Community & Support

- 💬 **[Join our Discord](https://discord.com/invite/DdujB2ZNKv)** — get help, share feedback, and hang out with other server owners.
- 🌐 **[CodeStuff](https://codestuff.pages.dev/)** — check out our other projects.
- 🧩 **[Try Coder](https://modrinth.com/plugin/coder/)** — another plugin from CodeStuff, worth a look.

---

*FancyPanel is developed by CodeStuff. If you enjoy the plugin, consider leaving a rating or starring the project — it genuinely helps!*