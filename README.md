<img src="product/community/icons/navieaver.png" align="right" width="64"/>

# NaviEaver

**Powered by DBeaver.** A personal fork of [DBeaver Community Edition](https://github.com/dbeaver/dbeaver),
reshaped around one person's daily workflow — a Navicat-like data editor, background scheduled
backups, portable connection transfer, and an AI assistant wired to a self-hosted endpoint.

Everything DBeaver CE does, NaviEaver does: 100+ database drivers out of the box, plus anything
with a JDBC driver. This README only covers what is **different**.

| | |
|---|---|
| Version | NaviEaver **0.1.0** on DBeaver engine **26.1.5** |
| Platform | Eclipse RCP / OSGi · Java 21 · 152 plugins |
| Built for | **Windows** (the scheduler and tray features are win32-gated) |
| Licence | Apache 2.0, same as upstream |

---

## What is different from DBeaver CE

### Data editor, closer to Navicat

- **Inline filter panel** — per-condition rows (`column / operator / value / connector`) instead of
  a raw WHERE box, with a sister **Sort** panel of `column / ASC|DESC` rows.
- **DDL and Value panels as toolbar toggles**, openable at the same time and switchable by tab.
  The Value panel pretty-prints JSON by default.
- Cleaner grid: no row striping, no per-type header icons, nothing painted below the last row.
- The **Data** tab opens first on a table, not Properties.

### Navigator and chrome

- **Cascade auto-expand** — expanding a connection walks one meaningful level at a time
  (connection → databases → schemas → tables) instead of stopping at a folder.
- Light theme by default, with a teal-accented palette; a matching dark theme is selectable
  from *Window > Preferences > General > Appearance*.
- Files/Project Explorer hidden; the table size annotation next to each object hidden.

### Scheduled backups that survive closing the window

Right-click a connection, database or schema → **Scheduled Backup…**. Pick an interval or a fixed
time and an output folder. NaviEaver runs `pg_dump` / `mysqldump` on schedule while the app is
open, and **minimises to the system tray** when the window is closed so the schedule keeps running.

A single **Scheduled Backups** screen lists the schedules and the dump files each one produced,
with restore-to-a-chosen-database, open, reveal and delete. Backup tasks are marked so they never
clutter the generic Database Tasks view.

Requirements: a saved password on the connection, and the native client installed. Windows only
for now.

### Portable connection transfer (`*.nvconn`)

**Database ▸ Export/Import Connections…**, or right-click connections in the navigator. Moves
connections between machines **with** their saved database and SSH passwords, driver properties,
network handlers and referenced key/certificate files, as one passphrase-encrypted file
(PBKDF2-HMAC-SHA256, 600k iterations → AES-256-GCM).

There is no hand-rolled file format: the payload is DBeaver's own `data-sources.json`, written and
read back through the registry's normal serialization path.

### AI assistant — with a local adapter engine

The AI Chat and its engines are upstream's, restored intact and unmodified: **OpenAI** and
**GitHub Copilot** behave exactly as they do in DBeaver.

Alongside them is a third engine, **AI Assist Adapter**, pointing at
`http://localhost:4924/v1` — a companion desktop app that exposes several AI
providers as an OpenAI-compatible server. It is
wire-compatible with OpenAI, so it inherits the whole implementation and only replaces three
defaults: base URL, a placeholder token (the adapter does not authenticate) and a context
window size, since the adapter's model names are not in OpenAI's known-model table.

Kept as its own entry rather than repointing the OpenAI engine at localhost, so picking
"OpenAI" means what it says.

---

## Building

The build is **Maven (Tycho)**, not plain `mvn`, and it needs the `dbeaver-common` repository
checked out **inside this repo's root**.

```cmd
set "JAVA_HOME=C:\path\to\jdk-21"
set "PATH=%JAVA_HOME%\bin;%PATH%"
tools\build.cmd
```

`tools/build.cmd` clones `dbeaver-common` if it is missing, then runs the Tycho aggregate.
A JDK is required — Tycho invokes `javac` directly, so a JRE will fail with
*"No compiler is provided in this environment"*.

**`dbeaver-common` must be pinned.** A plain clone lands on `devel` HEAD, which drifts past what
this fork builds against. See [CLAUDE.md](CLAUDE.md) for the current pin and how to re-derive it
after an upstream sync.

The launcher lands at:

```
product\community\target\products\org.jkiss.dbeaver.core.product\win32\win32\x86_64\navieaver\navieaver.exe
```

Two post-build steps are needed before it runs:

1. `tools\patch-exe-icon.ps1` — Tycho does not embed the icon into the Equinox launcher, so
   without this the .exe ships with the stock Eclipse leaf.
2. Copy a JRE (or a JDK) into `navieaver\jre` — Tycho does not bundle one.

Full build notes, the conflict-resolution playbook for merging upstream, and every trap worth
knowing live in [CLAUDE.md](CLAUDE.md).

## Repository layout

```
plugins/     ~152 OSGi bundles - model (headless) and .ui pairs
features/    Eclipse feature descriptors
product/     the .product definition, brand assets, launcher config
test/        Tycho eclipse-test-plugin modules
tools/       brand-icon rendering, exe icon patcher, build wrappers, tools/checks/
docs/        code style, licence header, upstream developer notes
```

Brand assets are all rendered from [navieaver-master.svg](product/community/icons/navieaver-master.svg)
by `tools/render-brand-icons.ps1` — edit the SVG and re-run the script, never hand-edit the rasters.

## Staying current with upstream

NaviEaver tracks DBeaver CE by merging release tags. The merge playbook — including the fact that
git's rename detection will misfile upstream's AI classes unless you pass `-X no-renames` — is
documented in [CLAUDE.md](CLAUDE.md).

## Credits

NaviEaver is built entirely on [DBeaver](https://github.com/dbeaver/dbeaver) by DBeaver Corp and
its contributors, and would not exist without their work. All upstream copyright notices, plugin
identifiers and licence headers are preserved unchanged.

This is a personal fork maintained by **ducdt1298**. It is not affiliated with, endorsed by, or
supported by DBeaver Corp — please do not report NaviEaver issues to the upstream project.

Licensed under the [Apache License 2.0](LICENSE.md).
