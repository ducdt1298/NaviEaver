<div align="center">

<img src="product/community/icons/navieaver.png" width="96" alt="NaviEaver icon">

# NaviEaver

**DBeaver, with a Navicat-style data editor, scheduled backups and portable connections.**

[![Latest release](https://img.shields.io/github/v/release/ducdt1298/NaviEaver?label=release)](https://github.com/ducdt1298/NaviEaver/releases/latest)
![Platform](https://img.shields.io/badge/platform-Windows%20x64-informational)
![DBeaver CE](https://img.shields.io/badge/DBeaver%20CE-26.1.5-382923?logo=dbeaver&logoColor=white)
![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)
![License](https://img.shields.io/badge/license-Apache%202.0-blue)

[Install](#install) · [Features](#features) · [Build from source](#build-from-source) · [Staying current with upstream](#staying-current-with-upstream) · [Documentation](#documentation)

<br>

<img src="docs/images/data-editor.png" alt="The Album table open on its Data tab in NaviEaver, with the Filter panel above the grid and the AI chat beside it" width="100%">

</div>

## Why NaviEaver

NaviEaver is a fork of [DBeaver Community Edition](https://github.com/dbeaver/dbeaver). It keeps
everything DBeaver CE does, including its 100+ database drivers, and changes the parts you touch
every day: how you filter a table, where a table opens, how the navigator expands, and how backups
and connections get from one place to another.

| | DBeaver CE | NaviEaver |
|---|---|---|
| **Filtering rows** | A WHERE clause typed into a text box | One row per condition: column, operator, value, AND/OR |
| **Opening a table** | Opens on Properties, or the tab last used for that kind of object | Always opens on Data |
| **Navigator** | Each folder is expanded by hand | Connection → databases → schemas → tables, one level per click |
| **Backups** | Run by hand. CE has no task scheduler | On a schedule, and they keep running from the system tray after you close the window |
| **Moving connections** | Export a whole project | Pick connections and get one passphrase-encrypted file that also carries their SSH keys and certificates |
| **AI chat** | OpenAI or GitHub Copilot | Those two, plus a local OpenAI-compatible endpoint that needs no API key |

| Feature | Databases |
|---|---|
| **Data editor, navigator, AI chat, connection transfer** | Every database DBeaver CE supports: PostgreSQL · MySQL · MariaDB · SQL Server · Oracle · SQLite · ClickHouse · and anything else with a JDBC driver |
| **Scheduled backup and restore** | PostgreSQL (`pg_dump` / `pg_restore`) · MySQL (`mysqldump`) |

## Features

- **Filter like Navicat.** The Filter panel above the grid holds one row per condition: tick it,
  pick a column, an operator and a value, and chain rows with AND or OR. A sister Sort panel holds
  `column / ASC|DESC` rows, and a plain click on a column header sorts by it.
- **The Data tab first.** Opening a table lands on its rows, not on Properties. The grid has no
  row striping and paints nothing below the last row.
- **DDL and Value beside the grid.** Two toggles on the status bar open side panels that can be
  open at the same time as tabs. DDL shows the table's definition with its column comments and
  `COMMENT ON` statements. Value shows the selected cell, and pretty-prints JSON.
- **A navigator that drills down for you.** Expanding a connection opens its databases, a database
  opens its schemas, a schema opens its tables. Views, functions and other folders stay closed.
- **Scheduled backups that keep running.** Right-click a connection, database or schema and choose
  **Scheduled Backup…**. Pick an interval or a fixed time and a folder. NaviEaver runs `pg_dump` or
  `mysqldump` on schedule, and closing the window sends it to the system tray instead of quitting.
  One screen lists every schedule and the dump files it produced, and restores a dump into any
  database you pick.
- **Connections that travel.** **Database → Export Connections…** writes the connections you
  select into one `.nvconn` file, together with their saved passwords, SSH keys, certificates,
  driver properties and network settings. The file is encrypted with your passphrase
  (PBKDF2-HMAC-SHA256, 600,000 iterations, then AES-256-GCM). Import asks what to do when a
  connection already exists.
- **AI chat with a local engine.** DBeaver's AI chat and its OpenAI and GitHub Copilot engines are
  kept as they are. A third engine, **AI Assist Adapter**, talks to any OpenAI-compatible server on
  `http://localhost:4924/v1` and needs no API key. **Describe with AI** in the navigator and
  **Fix with AI** on a failed statement send the object or the error to the chat.
- **Light by default, dark when you want it.** A teal-accented light theme out of the box, and a
  matching dark theme under **Window → Preferences → General → Appearance**. The filter and sort
  panels follow the theme.

The full list of changes, and the reasons behind them, is in [CLAUDE.md](CLAUDE.md#navieaver-customizations).

## Install

Builds are on the [Releases](https://github.com/ducdt1298/NaviEaver/releases/latest) page.

> [!NOTE]
> **The builds are not code-signed**, so Windows asks once before it runs an app from an unknown
> publisher. Each zip has a `.sha256` file next to it on the release page.

<details open>
<summary><b>Windows 10/11 (x64)</b></summary>

Download `navieaver-<version>-dbeaver-<dbeaver-version>-win-x86_64.zip`, unzip it anywhere and run
`navieaver.exe`. A Java 21 runtime is bundled in the `jre` folder, so there is nothing else to
install. When SmartScreen says *"Windows protected your PC"*, choose **More info → Run anyway**.

To check the download against its checksum:

```powershell
(Get-FileHash .\navieaver-<version>-dbeaver-<dbeaver-version>-win-x86_64.zip -Algorithm SHA256).Hash
```

Scheduled backups need the database's own client tools (`pg_dump`, `mysqldump`) installed, and a
saved password on the connection, because nobody is there to type it when a backup runs.

</details>

<details>
<summary><b>macOS and Linux</b></summary>

No builds are published. NaviEaver is developed and tested on Windows, and Scheduled Backup and
the system tray are Windows-only. Everything else is DBeaver's cross-platform code, so building from
source is the way to try it.

</details>

## Build from source

The build is Maven with Tycho, and it needs DBeaver's `dbeaver-common` repository checked out
**inside** this one, at a pinned commit. Use a JDK 21, not a JRE: Tycho runs `javac` itself.

```cmd
git clone https://github.com/ducdt1298/NaviEaver.git
cd NaviEaver
git clone https://github.com/dbeaver/dbeaver-common.git
git -C dbeaver-common checkout 4df72e1d617a2b40acb92a9e4f947c7c1bb9c172

set "JAVA_HOME=C:\path\to\jdk-21"
dbeaver-common\mvnw.cmd clean package -Pproduct-dbeaver-ce,product-dbeaver-eclipse-ce -T 1C -f product\aggregate
```

The first build downloads its dependencies and takes 15 to 30 minutes. The launcher lands in
`product\community\target\products\org.jkiss.dbeaver.core.product\win32\win32\x86_64\navieaver\`.
Before it runs, copy a Java 21 runtime into that folder as `jre`, and run
`tools\patch-exe-icon.ps1` to give `navieaver.exe` its icon, since Tycho ships the stock Eclipse one.
[.github/workflows/release.yml](.github/workflows/release.yml) is the exact build the release zip
comes from.

> [!IMPORTANT]
> `tools\build.cmd` clones `dbeaver-common` at its moving `devel` branch, which drifts away from
> what this fork builds against. Check out the pinned commit above instead. How to find the new pin
> after an upstream sync is in [CLAUDE.md](CLAUDE.md#dbeaver-common-must-be-pinned--toolsbuildcmd-clones-the-wrong-thing).

| Layer | Choice |
|---|---|
| Engine | DBeaver Community Edition 26.1.5 |
| Platform | Eclipse RCP on OSGi, about 150 plugins |
| UI | SWT and JFace, themed with Eclipse e4 CSS |
| Language | Java 21 |
| Build | Maven + Tycho, with `dbeaver-common` as the parent POM |
| Runtime | Temurin JDK 21, bundled in the Windows zip |

## Staying current with upstream

NaviEaver follows DBeaver CE by merging its release tags, and keeps its own changes small so each
merge stays cheap. Plugin IDs, licence headers and copyright lines are left as DBeaver wrote them.
Always merge with `-X no-renames`: git's rename detection otherwise files some of upstream's new
classes into the wrong bundle without reporting a conflict. The full playbook is in
[CLAUDE.md](CLAUDE.md).

## Documentation

| Document | Contents |
|---|---|
| [CLAUDE.md](CLAUDE.md) | Build notes, the `dbeaver-common` pin, every NaviEaver change and the traps around it, the upstream merge playbook |
| [.github/workflows/release.yml](.github/workflows/release.yml) | The CI build that produces the release zip |
| [tools/](tools/) | Brand icon rendering, the launcher icon patcher, build wrappers |
| [tools/checks/](tools/checks/) | Checks for the connection-file encryption, the theme palette and whitespace-only diffs |
| [docs/codestyle/](docs/codestyle/) | The Eclipse formatter profile |

## License

[Apache License 2.0](LICENSE.md), the same as DBeaver.

NaviEaver is built entirely on [DBeaver](https://github.com/dbeaver/dbeaver) by DBeaver Corp and its
contributors. It is a personal fork maintained by **ducdt1298**, and it is not affiliated with,
endorsed by or supported by DBeaver Corp. Please report NaviEaver issues here, not upstream.
