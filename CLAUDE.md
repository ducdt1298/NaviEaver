# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

DBeaver Community Edition — a multi-platform database tool built as an Eclipse RCP / OSGi application. Java 21 source/target. Apache 2.0.

### NaviEaver fork

This workspace is a personal fork branded as **NaviEaver — Powered by DBeaver** (customized by ducdt1298). Development happens on `main`; feature work branches off it (the 26.1.5 upgrade was done on `feat/upstream-26.1.5-ai`). Key facts:

- **No user-facing "DBeaver" branding.** Icons and text the end user sees must say **NaviEaver**, not DBeaver — the **only** kept "Powered by DBeaver" exceptions are: the window title, the About dialog, and the Welcome-panel brand text (`product-branding.properties productBrandText`). The system-tray icon and notification-popup icon use `UIIcon.NAVIEAVER_LOGO(_SMALL)` (assets `plugins/org.jkiss.dbeaver.ui/icons/navieaver_logo*.png`, rendered by `tools/render-brand-icons.ps1`). The "Try DBeaver PRO" promo/menu is removed; the not-available-driver panels and PRO/Community project-open dialogs were reworded to neutral text; user-facing message strings ("It is DBeaver settings", "Export DBeaver preferences", sample-DB name, workspace-lock title, plan-file filter, etc.) were rebranded. When adding new UI, never surface "DBeaver" to the user. **Non-user-facing** identifiers stay DBeaver for upstream credit/compat: plugin IDs (`org.jkiss.dbeaver.*`), `Bundle-SymbolicName`/`Bundle-Vendor`, license headers, copyright lines (`© DBeaver Corp`), web/email URLs in manifests, thread names, JDBC app-name. Localized `*_<locale>.properties` were swept for the enumerated offenders (EN is authoritative; localized PRO-panel keys were deleted so they fall back to the neutral EN); a stray DBeaver string in a rarely-used locale may still exist — sweep by key if found.
- **Versioning.** Window title and About blurb show `NaviEaver 0.1.1 (Powered by DBeaver 26.1.5)`. The version string is hard-coded in **four** places — [ApplicationWorkbenchWindowAdvisor.computeProductTitle()](plugins/org.jkiss.dbeaver.ui.app.standalone/src/org/jkiss/dbeaver/ui/app/standalone/ApplicationWorkbenchWindowAdvisor.java), [about.properties](plugins/org.jkiss.dbeaver.ui.app.standalone/about.properties), [DBeaverSplashHandler.java](plugins/org.jkiss.dbeaver.ui.app.standalone/src/org/jkiss/dbeaver/ui/app/standalone/DBeaverSplashHandler.java), and [AboutBoxDialog.java](plugins/org.jkiss.dbeaver.ui.app.standalone/src/org/jkiss/dbeaver/ui/app/standalone/about/AboutBoxDialog.java) (the last one is easy to forget and drifted to a stale 0.0.2 once) — the DBeaver engine version still flows from the bundle version. To bump NaviEaver alone, change those four places.
- **Launcher / archive name.** [product/community/pom.xml](product/community/pom.xml) sets `<rootFolders>` to `navieaver` on all platforms and `archiveFileName=navieaver-ce-${dbeaver-version}`. [product/community/DBeaver.product](product/community/DBeaver.product) has `<launcher name="navieaver">` and references `navieaver.ico/.icns/.xpm`. `appName=navieaver` in [plugins/org.jkiss.dbeaver.ui.app.standalone/plugin.xml](plugins/org.jkiss.dbeaver.ui.app.standalone/plugin.xml).
- **Brand assets** live in [product/community/icons/navieaver.*](product/community/icons/) and [plugins/org.jkiss.dbeaver.ui.app.standalone/icons/navieaver*.png](plugins/org.jkiss.dbeaver.ui.app.standalone/icons/). All rendered from [product/community/icons/navieaver-master.svg](product/community/icons/navieaver-master.svg) via `tools/render-brand-icons.ps1` — edit the SVG, re-run the script, never hand-edit the rasters.

## Build

The build is **Maven (Tycho)**, not plain `mvn`. It requires the `dbeaver-common` repository. **NaviEaver fork:** unlike upstream (which keeps it as a sibling on the Desktop), this fork keeps it **inside the repo root** (`dbeaver-common/`) so the Desktop stays uncluttered. It is its own git repo and is `.gitignore`d here. The helper scripts handle cloning.

**`dbeaver-jdbc-libsql` is no longer needed.** Upstream extracted the LibSQL driver from the build in `9b5f105ba2` (2026-05-21), so it is gone from the root pom, from `product/aggregate/pom.xml` and from both build scripts. A leftover `dbeaver-jdbc-libsql/` checkout is harmless but unused.

- `tools/build.sh` (Linux/macOS) and `tools/build.cmd` (Windows) — the canonical build entry points.
  - They clone `dbeaver-common` into the repo root if missing, then run `mvnw clean package` against `product/aggregate` with profiles `-Pproduct-dbeaver-ce,product-dbeaver-eclipse-ce,appstore -T 1C`.
  - The `mvnw` wrapper lives in `dbeaver-common/`.
- Required layout: `NaviEaver/` (this repo) and `NaviEaver/dbeaver-common/`. The root `pom.xml` references `dbeaver-common` as the Maven parent with an in-repo relative path; `product/aggregate/pom.xml` references `../../dbeaver-common`. (Upstream uses `../dbeaver-common` — if you ever merge upstream pom changes, re-apply the in-repo relative paths. The 26.1.5 merge conflicted on exactly these two lines.)
- CI is the source of truth for the supported build command — see `.github/workflows/push-pr-devel.yml`, which delegates to `dbeaver/dbeaver-common/.github/workflows/mvn-package.yml`.

To build a subset, invoke the wrapper directly against a specific module pom (e.g. `dbeaver-common/mvnw -pl :org.jkiss.dbeaver.model -am`). Do not run `mvn` from this repo's root — Tycho needs the aggregate.

### Local Windows build (this workspace)

Tycho needs a JDK (not just a JRE) — it invokes `javac` directly. The bundled DBeaver JRE under `C:\Users\duc01\AppData\Local\DBeaver\jre` is JRE-only and fails the build with `No compiler is provided in this environment`.

A portable Temurin JDK 21 is set up under `C:\Users\duc01\.jdk-build-temp\` (download zip from `https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jdk/hotspot/normal/eclipse`, extract there). The exact folder is whatever that URL currently resolves to — **glob it, don't hard-code it** (`jdk-21.0.11+10` originally, `jdk-21.0.12+8` after a later re-download). Build from a normal cmd shell:

```cmd
set "JAVA_HOME=C:\Users\duc01\.jdk-build-temp\jdk-21.0.12+8"
set "PATH=%JAVA_HOME%\bin;%PATH%"
tools\build.cmd
```

The shell script invokes `dbeaver-common\mvnw.cmd clean package -Pproduct-dbeaver-ce,product-dbeaver-eclipse-ce -T 1C -f product\aggregate`. The `appstore` profile that the upstream `tools/build.cmd` enables doesn't exist in this branch — running the wrapper directly with only the two `product-*` profiles is what actually works locally and is what subsequent builds in this repo have used.

Tycho is incremental for unchanged bundles only across module-level cache; `clean package` from a cold state takes ~15–30 min on first run (P2 + Maven dependency downloads), and ~2 min for warm rebuilds of a single bundle group.

#### `dbeaver-common` must be pinned — `tools/build.cmd` clones the wrong thing

`tools/build.cmd` does a plain `git clone`, which lands on **`devel` HEAD**. `devel` keeps
moving after each release, so a fresh clone can fail the build in two ways:

1. **Parent POM version.** The root [pom.xml](pom.xml) names an exact
   `com.dbeaver.common:com.dbeaver.common.main` version; a mismatch gives
   *"Non-resolvable parent POM … 'parent.relativePath' points at wrong local POM"*.
2. **API drift within the same version.** Matching the version is not enough — `devel`
   changes APIs mid-version. The classic case: `org.jkiss.utils.rest.RestServer` lost its
   type parameter on 2026-05-27, which broke
   [ApplicationInstanceServer.java](plugins/org.jkiss.dbeaver.model.cli/src/org/jkiss/dbeaver/model/cli/ApplicationInstanceServer.java)
   until 26.1.5 caught up with it.

Current pin (verified building 26.1.5 / NaviEaver 0.0.5):

| Repo | Commit | Date | Why |
|---|---|---|---|
| `dbeaver-common` | `4df72e1` | 2026-08-15 | `2.8.0-SNAPSHOT`, same day as the 26.1.5 tag commit (`4cd7a4a1e6`) |

`dbeaver-common` has **no `26.x` tags** — its tags stop at 25.x — so the pin has to be a
`devel` commit chosen by date. Pick the last one on or before the DBeaver tag's own commit
date. Clones are `--depth 1` by default, so `git fetch --unshallow` first, then
`git checkout <sha>`.

To re-derive the pin after an upstream sync: read the parent version from the new tag's root
pom, then find a `dbeaver-common` commit that carries that version and still matches the API
(`git log -S'class RestServer<' -- '*rest/RestServer.java'` remains the quickest canary).

Build logs land in `C:\Users\duc01\Desktop\NaviEaver\dbeaver-build-logs\` (created by the helper scripts the assistant runs); search for `BUILD SUCCESS` / `BUILD FAILURE` near the bottom.

### Running the build so the user can watch it live

The user wants a **visible PowerShell window** streaming the build (Tycho cold builds are long), not a silent background task. Pattern that works reliably:

1. Write a small runner `.ps1` to `dbeaver-build-logs\run-build-<ts>.ps1` that sets `JAVA_HOME`, `cd`s into the repo, then runs `cmd /c 'tools\build.cmd 2>&1' | Tee-Object -FilePath '<log>'`. Tee gives both the live console output **and** a log file you can grep.
2. Spawn the window with `Start-Process powershell -ArgumentList '-NoExit', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $ps1`. `-NoExit` keeps the window open after the build so the user can read the final state.
3. In parallel, launch a `run_in_background` PowerShell poller that does `Get-Content $log -Tail 5` every 5 s, breaks on `BUILD SUCCESS` / `BUILD FAILURE`, and on success runs the three post-build steps (patch icon → copy JRE → kill old navieaver → launch new exe).

Inline heredoc + `Start-Process powershell -Command "$here-string"` is fragile — quoting eats variables and the spawned window can silently no-op. Always write the script to a file first and use `-File`. If the log file never appears within ~10 s of spawning, the spawn failed; re-run with the file-based approach rather than retrying inline.

### Built artefact + post-build steps

The launcher artefact lands at:

```
product\community\target\products\org.jkiss.dbeaver.core.product\win32\win32\x86_64\navieaver\navieaver.exe
```

The folder name is forced by `<rootFolders>` in [product/community/pom.xml](product/community/pom.xml); the .exe name comes from `<launcher name="navieaver">` in [product/community/DBeaver.product](product/community/DBeaver.product).

Three post-build steps are needed before the launcher is usable:

**1. Patch the .exe icon.** Tycho's launcher branding does **not** reliably embed `navieaver.ico` into the Equinox launcher binary — without the patch Explorer/taskbar show the stock Eclipse leaf icon. Run:

```powershell
& 'C:\Users\duc01\Desktop\dbeaver\tools\patch-exe-icon.ps1' `
    -ExePath '...\navieaver\navieaver.exe' `
    -IcoPath 'C:\Users\duc01\Desktop\dbeaver\product\community\icons\navieaver.ico'
```

The script uses Win32 `BeginUpdateResource` / `UpdateResource` / `EndUpdateResource` to replace the RT_ICON and RT_GROUP_ICON entries in the PE file, then broadcasts `SHChangeNotify(SHCNE_UPDATEITEM)` so Explorer drops its cached old icon.

**2. Copy the JRE.** Tycho doesn't bundle one — copy from the installed DBeaver:

```powershell
$src = 'C:\Users\duc01\AppData\Local\DBeaver\jre'
$dst = 'C:\Users\duc01\Desktop\dbeaver\product\community\target\products\org.jkiss.dbeaver.core.product\win32\win32\x86_64\navieaver\jre'
if (Test-Path $dst) { Remove-Item -Recurse -Force $dst }
Copy-Item -Path $src -Destination $dst -Recurse
```

Running the launcher without `navieaver\jre\bin\javaw.exe` present gives the dialog *"A Java Runtime Environment (JRE) or Java Development Kit (JDK) must be available in order to run DBeaver."* and exits. Re-copy after every `clean package` since `product/community/target` is wiped each build.

If DBeaver is **not** installed on the machine, copy the portable build JDK from `C:\Users\duc01\.jdk-build-temp\jdk-21*` as `navieaver\jre` instead — a JDK contains `bin\javaw.exe` and works fine as the bundled runtime (it just makes the distribution larger: the 0.0.5 zip came out at ~279 MB).

**3. Verify (optional).** `tools/capture-window.ps1` screenshots the currently focused NaviEaver window to `C:\Users\duc01\Desktop\NaviEaver\dbeaver-build-logs\navieaver-window.png` — useful for visually confirming UI changes after a build.

## Tests

Tests live in the top-level [test/](test/) directory as Tycho `eclipse-test-plugin` modules (one per database extension or core area) and are wired into the `desktop` profile of the root pom. They run via `tycho-surefire-plugin` in headless mode using the `org.jkiss.dbeaver.headless.application` / `org.jkiss.dbeaver.headless.product` (see [test/pom.xml](test/pom.xml)). Surefire picks up `**/*Test.java`.

Run all tests via the standard build (the `desktop` profile is active by default). To run a single test plugin: `mvnw -pl :org.jkiss.dbeaver.model.sql.test -am test` from the aggregate. To run a single test class, add `-Dtest=ClassName` (Tycho honors the surefire filter when the include pattern is matched).

## Code style

- Eclipse formatter profile: [docs/codestyle/eclipse-formatter-profile.xml](docs/codestyle/eclipse-formatter-profile.xml). Checkstyle runs in CI via the shared `java-checkstyle.yml` workflow from `dbeaver-common`.
- License header: every Java file starts with the Apache 2.0 banner from [docs/license_header.txt](docs/license_header.txt).
- Target/source: JavaSE-21 (set in plugin MANIFESTs as `Bundle-RequiredExecutionEnvironment: JavaSE-21`).

## Architecture

### OSGi plugins, not a flat src tree

Code is organized as ~140 OSGi bundles under [plugins/](plugins/). Each bundle has its own `META-INF/MANIFEST.MF`, `plugin.xml`, `pom.xml`, and `src/` — there is no monolithic source root. When adding or moving classes, update the bundle's `MANIFEST.MF` `Export-Package` (and the dependent bundle's `Require-Bundle` / `Import-Package`) — Java visibility alone is not enough.

### Model vs. UI split

The codebase deliberately separates "model" (headless, reusable in CloudBeaver) from "UI" (Eclipse RCP, SWT/JFace). The pattern is `org.jkiss.dbeaver.<area>` (model) and `org.jkiss.dbeaver.<area>.ui` (UI), and likewise for database extensions: `org.jkiss.dbeaver.ext.<db>` and `org.jkiss.dbeaver.ext.<db>.ui`. Do not pull SWT, JFace, or Eclipse workbench types into a non-`.ui` bundle — it will break CloudBeaver reuse.

Core foundation bundles:
- `org.jkiss.dbeaver.model` — DB metadata API, exec API, data model, connection model. Activator: `ModelActivator`.
- `org.jkiss.dbeaver.model.sql` — SQL parser, formatter, completion, semantic analyzer.
- `org.jkiss.dbeaver.model.jdbc` / `model.sql.jdbc` — JDBC-specific implementations of the model APIs.
- `org.jkiss.dbeaver.model.ai`, `model.lsm`, `model.lsp`, `model.dashboard`, `model.erd`, `model.nio`, `model.sm`, `model.event` — feature-specific headless APIs.
- `org.jkiss.dbeaver.registry` — runtime registry for datasources, drivers, project metadata.
- `org.jkiss.dbeaver.core` — the central UI plugin (workbench wiring, datasource UI actions, project resources, perspectives).
- `org.jkiss.dbeaver.ui.app.standalone` — the RCP product application entry point (the `application=` referenced by `product/community/DBeaver.product`).

### Database extensions

Each supported DB is a pair of plugins under `plugins/org.jkiss.dbeaver.ext.<db>[.ui]` (e.g. `ext.postgresql`, `ext.mysql`, `ext.oracle`). Most extend `org.jkiss.dbeaver.ext.generic` (which provides a JDBC-driven default implementation). Tests for a given extension live under `test/org.jkiss.dbeaver.ext.<db>.test`. When adding DB-specific behavior, prefer overriding the generic implementation rather than adding `if (db == X)` branches in shared code.

### Features and product

- [features/](features/) — Eclipse "feature" descriptors that bundle plugins for distribution.
- [product/community/DBeaver.product](product/community/DBeaver.product) — the Eclipse `.product` file that defines the standalone app (launcher args, JVM args, splash, included features). VM args include extensive `--add-opens` for Java 21 module access.
- [product/aggregate/pom.xml](product/aggregate/pom.xml) — the Tycho aggregator the build runs against; includes both `dbeaver-common` and this repo.

### SQL parsing

Two parsers coexist: JSQLParser (legacy/utility) and ANTLR4-based grammars under `org.jkiss.dbeaver.model.lsm` (Language Server Model — the newer semantic parser used for completion, refactoring, hints). When working on completion/semantic features prefer the LSM path; when working on syntax-only transforms, JSQLParser may already cover it.

## NaviEaver customizations

What this fork has changed vs. stock DBeaver — keep these in mind so a future edit doesn't accidentally regress them. All in addition to the brand-string changes above.

### Result set / data editor

- **Navicat-style Filter panel** ([ResultSetFilterPanel.java](plugins/org.jkiss.dbeaver.ui.editors.data/src/org/jkiss/dbeaver/ui/controls/resultset/ResultSetFilterPanel.java)) — replaced the upstream WHERE-text + history popup. Inline per-condition editor (checkbox | column | op | value | connector | + | ✕). Header has a `Filter` toggle (icon + text) plus a sister `Sort` toggle.
- **The filter/sort panel palette is theme-driven, not literal.** It used to allocate 8 `new Color(...)` RGBs and paint every widget `SWT.COLOR_WHITE`, which made it a white island under a dark theme. The 11 colours are now `<colorDefinition>`s in [editors.data/plugin.xml](plugins/org.jkiss.dbeaver.ui.editors.data/plugin.xml) (ids `org.jkiss.dbeaver.sql.resultset.filter.*`, constants in [ThemeConstants.java](plugins/org.jkiss.dbeaver.ui.editors.data/src/org/jkiss/dbeaver/ui/controls/resultset/ThemeConstants.java)), bound through `@ThemeColor` fields on the existing [ResultSetThemeSettings](plugins/org.jkiss.dbeaver.ui.editors.data/src/org/jkiss/dbeaver/ui/controls/resultset/ResultSetThemeSettings.java) singleton, with dark values in [e4-dark-data-editor.css](plugins/org.jkiss.dbeaver.ui.editors.data/css/e4-dark-data-editor.css). Light defaults equal the old literals exactly, so light is unchanged. Three rules: **(1)** registry colours belong to JFace — the panel's dispose listener must never dispose them (it only disposes the two glyph images); **(2)** `panelBackground()` is the single source for the surface colour — `ConditionRow`/`SortRow` call it instead of a white literal, including the `applyBackground(null)` fallback; **(3)** the CSS hexes `#3a4043` / `#55606a` in the core dark stylesheet must stay in sync with `filter.panel.background` / `filter.drag.handle.background` — CSS paints the composites, the registry paints what Java draws. `refreshThemeColors()` (wired via `ThemeListener.addPropertyListener`) re-applies everything on a live theme switch, reusing each row's own `applyBackground` / `applyEnabledStyle`.
- **Sort panel** (same file, after the `// Sort panel` divider) — inline editor with rows of `column / ASC|DESC / + / ✕`. Reads/writes `DBDAttributeConstraint.orderPosition` + `orderDescending`. Apply triggers `viewer.setDataFilter(..., true)` so data reloads in the new order.
- **DDL preview panel** ([DDLPreviewPanel.java](plugins/org.jkiss.dbeaver.ui.editors.data/src/org/jkiss/dbeaver/ui/controls/resultset/panel/ddl/DDLPreviewPanel.java)) — bottom panel toggle `DDL` on the status bar. Passes `OPTION_INCLUDE_COMMENTS=true` **and** `OPTION_DDL_SOURCE=true` to `DBStructUtils.getTableDDL` so the output includes both inline `-- column comment` *and* the trailing block of `COMMENT ON TABLE` / `COMMENT ON COLUMN` statements.
- **Bottom toolbar** ([ResultSetViewer.java](plugins/org.jkiss.dbeaver.ui.editors.data/src/org/jkiss/dbeaver/ui/controls/resultset/ResultSetViewer.java) — consolidated into a single icon-only status-bar toolbar (refresh + nav + edit + export, then DDL toggle pinned to the right edge via a 3-cell GridLayout with a stretching spacer).
- **The Value and DDL toggles are built in code, not contributed** ([ResultSetViewer.addPanelToggle / PanelToggleAction](plugins/org.jkiss.dbeaver.ui.editors.data/src/org/jkiss/dbeaver/ui/controls/resultset/ResultSetViewer.java)) — two `Action`s with `AS_CHECK_BOX`, wrapped in an `ActionContributionItem` set to `MODE_FORCE_TEXT` (icon + text), appended to the right-edge `status.ddl` toolbar after `menuService.populateContributionManager`. Label, icon and tooltip are read from the `ResultSetPanelDescriptor`, so they always match the panel. They were `<command style="toggle">` entries in plugin.xml until the checked state proved impossible to keep in sync: a contributed toggle can only be refreshed through `ICommandService.refreshElements` → `IElementUpdater`, which never reached `ResultSetHandlerTogglePanel`, so the buttons just flipped themselves on click. Owning the actions lets `updatePanelsButtons()` call `setChecked()` directly. Both entry points share `ResultSetHandlerTogglePanel.togglePanel(rsv, panelId)`. **Don't move these back into plugin.xml.**
- **Value panel toggle (JSON/XML viewer)** — the sister toggle labelled **Value** on the same right-edge `status.ddl` toolbar, for panel id `value-view`. It opens the stock `ValueViewerPanel` to the right of the grid, which is what renders a JSON cell with syntax highlighting via `org.jkiss.dbeaver.ui.editors.json` (`JSONStreamValueManager` → `JSONPanelEditor`, matched on content type `text/json`, e.g. `PostgreContentJSON`). The button exists **because** this fork hides the vertical panel-switch column (`resultset.show.panelSwitch=false`) and sets the value panel `default="false"` — without a toolbar entry the panel is unreachable.
- **JSON pretty-print on by default** ([AbstractTextPanelEditor.getPanelSettings](plugins/org.jkiss.dbeaver.ui.editors.data/src/org/jkiss/dbeaver/ui/data/managers/AbstractTextPanelEditor.java)) — the `content.text.editor.auto-format` dialog setting is **seeded to `true` on first use** (only when the key was never written, so an explicit un-check from the panel menu sticks). Auto-format runs `ISourceViewer.FORMAT`, which for JSON is `JSONFormattingStrategy` (Gson pretty-printing). Without the seed, the panel shows the raw single-line JSON exactly as stored.
- **Panel toggle state sync** ([ResultSetViewer.updatePanelsButtons](plugins/org.jkiss.dbeaver.ui.editors.data/src/org/jkiss/dbeaver/ui/controls/resultset/ResultSetViewer.java)) — calls `ICommandService.refreshElements(CMD_TOGGLE_PANEL, null)` so the contributed toolbar toggles (DDL / Value) stay in sync when a panel is closed via its tab X, brought to the front, or switched to by clicking its tab.
- **Panels are additive tabs** ([ResultSetViewer.java](plugins/org.jkiss.dbeaver.ui.editors.data/src/org/jkiss/dbeaver/ui/controls/resultset/ResultSetViewer.java)) — Value and DDL can be open **at the same time** and are switched by clicking their tab. Four pieces make this work, and all four are needed:
  - Neither `DDLPreviewPanel.activatePanel()` nor `ValueViewerPanel.activatePanel()` may close a sibling panel. They used to; because `setActivePanel()` invokes `activatePanel()` on every tab **selection** (not just creation), that made the tab strip self-destroying — clicking a tab killed the one you left. Don't reintroduce it.
  - `activatePanel()`'s early-return branch (tab already exists) calls `setActivePanel(id)` + `updatePanelsButtons()` instead of assigning `activePanelId` directly. `CTabFolder.setSelection()` fires no `SWT.Selection`, so without this the fronted panel keeps stale content, the choice isn't persisted, and the toolbar toggle renders the wrong check state.
  - `removePanel()` calls `savePresentationSettings()`. With one panel the close was persisted only as a side effect of the folder going empty; with two it wasn't persisted at all.
  - `ResultSetHandlerTogglePanel.toggleResultsPanel` is **three-state**: closed → open; open but behind → bring to front; open and on top → close.
- **No auto-opened Calc panel** — `activateDefaultPanels(settings, openFallbackPanel)` applies the "just open the first available panel" fallback **only** when the user explicitly reveals the panel container, and `getFallbackPanelId()` prefers `value-view` over the alphabetically first entry. Upstream applied it unconditionally, and since `getSupportedPanels()` sorts by label (`Calc < DDL < … < Value`) while this fork sets every panel `default="false"`, every editor silently pre-created a hidden **Calc** tab that surfaced the moment any other panel opened. `migrateAutoOpenedCalcPanel()` strips the already-persisted `column-aggregate` id from existing workspaces once, guarded by the scalar key `navieaver.calcPanelAutoOpenMigrated` on the `presentations` dialog-settings section — it edits the `IDialogSettings` tree directly, because after the purge nothing else in the session would call `savePresentationSettings()`. Calc stays manually openable from the panel context menu, and a deliberate re-open is never undone.
- **No row striping by default** ([DataEditorsPreferencesInitializer.java](plugins/org.jkiss.dbeaver.ui.editors.data/src/org/jkiss/dbeaver/ui/editors/data/internal/DataEditorsPreferencesInitializer.java)) — `RESULT_SET_SHOW_ODD_ROWS` default is `false`.

### Workbench layout / chrome

- **Light theme by default, dark supported.** The default is Eclipse `e4_default` (Light), pinned in four *default-scope* places — [plugin_customization.ini](plugins/org.jkiss.dbeaver.ui.app.standalone/plugin_customization.ini) (`themeid`), two `<property name="cssTheme">` entries in [standalone/plugin.xml](plugins/org.jkiss.dbeaver.ui.app.standalone/plugin.xml), and a first-launch seed in [DBeaverApplication.getDisplay()](plugins/org.jkiss.dbeaver.ui.app.standalone/src/org/jkiss/dbeaver/ui/app/standalone/DBeaverApplication.java). The seed writes `themeid` **only when unset** (plus a one-time `e4_classic → e4_default` migration guarded by `navieaver.lightThemeSeeded`), so a user who picks Dark keeps it; its purpose is stopping Eclipse auto-selecting `e4_dark` on a Windows-dark-mode + empty workspace. `resolveSwtApplicationTheme()` in the same file then puts the **native Win32 chrome** (titlebar / dropdowns / scrollbars) on the same side as the e4 theme — it used to be hard-pinned to `"light"`, which framed a dark workbench in light chrome. It returns `null` for `e4_system` on purpose, so SWT keeps following the OS itself.
- **NaviEaver light palette** ([e4-dbeaver_prefstyle.css](plugins/org.jkiss.dbeaver.core/css/e4-dbeaver_prefstyle.css), block titled "NaviEaver light palette", lines 73-146) — light surfaces (`#f5f7f8` workspace, `#ffffff` views), teal accent `#0f9d8f`, near-black text `#1f2529`.
- **NaviEaver dark palette** ([e4-dark_dbeaver_prefstyle.css](plugins/org.jkiss.dbeaver.core/css/e4-dark_dbeaver_prefstyle.css), block at the end) — a **selective** mirror, not a copy of the 74 light lines. It overrides only the brand accent (`#20b2a4`, one shade brighter than light so it reads on graphite), the `.MPartStack` selected-tab highlight, the `Tree/Table` hover tint, and the fork-owned `#navieaver-filter-panel` (+ drag handle). Eclipse's own `e4_dark` already paints trim bar, status line, `Tree`/`Table`/`Text`/`Combo`/`Button`. **Do not add `.MTrimBar` or `#org-eclipse-ui-StatusLine` rules there** — the comment at `e4-dbeaver_prefstyle.css:76-80` records that those selectors did not match in Eclipse 2026-06, and half-applied dark chrome is what produced an unreadable band last time. Every theme is selectable in the first-run wizard again ([ProductConfigAppearancePage](plugins/org.jkiss.dbeaver.ui.app.config/src/org/jkiss/dbeaver/ui/app/config/pages/ProductConfigAppearancePage.java) — the `UNSUPPORTED_THEME_IDS` gate is gone) as well as in *Window ▸ Preferences ▸ General ▸ Appearance*.
- **Files (Project Explorer) hidden** — initial perspective uses a placeholder folder ([DBeaverPerspective.java](plugins/org.jkiss.dbeaver.core/src/org/jkiss/dbeaver/ui/perspective/DBeaverPerspective.java)); for workspaces with cached state, [ApplicationWorkbenchWindowAdvisor.hideFilesPanelOnce](plugins/org.jkiss.dbeaver.ui.app.standalone/src/org/jkiss/dbeaver/ui/app/standalone/ApplicationWorkbenchWindowAdvisor.java) hides it once and stores the preference `navieaver.filesPanel.autoHidden=true` to never undo a user's later re-open.
- **Navigator size column hidden** ([UINavigatorPreferencesInitializer.java](plugins/org.jkiss.dbeaver.ui.navigator/src/org/jkiss/dbeaver/ui/internal/UINavigatorPreferencesInitializer.java)) — `NAVIGATOR_SHOW_STATISTICS_INFO` default `false`, so the `16K / 32K` size annotation next to each table is hidden.
- **Cascade auto-expand navigator** ([NavigatorViewBase.autoExpandToNextLevel](plugins/org.jkiss.dbeaver.ui.navigator/src/org/jkiss/dbeaver/ui/navigator/database/NavigatorViewBase.java)) — an `ITreeViewerListener.treeExpanded` on the **main navigator view only** (not the reusable `DatabaseNavigatorTree`, so object-picker dialogs are unaffected). When a container node is expanded it auto-expands the one child `DBNDatabaseFolder` whose `getChildrenClass()` is a **catalog / schema / table** type — so connection→databases, database→schemas, schema→tables cascade one meaningful level at a time. Driver-agnostic (keys off `DBNDatabaseFolder.getChildrenClass()`), excludes Views (`DBSView` is a separate branch from `DBSTable`), and self-terminates because table items and Columns/Views/Functions folders never match. Children are force-loaded via the `RuntimeUtils.runTask(...)` + `DBRRunnableWithResult` pattern copied from `DatabaseNavigatorTree.expandNodeOnLoad`. Gated by pref `NAVIGATOR_AUTO_EXPAND_CHILDREN` (default **true** for NaviEaver, in [UINavigatorPreferencesInitializer.java](plugins/org.jkiss.dbeaver.ui.navigator/src/org/jkiss/dbeaver/ui/internal/UINavigatorPreferencesInitializer.java)). Independent of the stock `NAVIGATOR_EXPAND_ON_CONNECT` (left `false`) which drills to the active schema on connect and would fight the cascade.
- **Window foreground color** ([plugin.xml](plugins/org.jkiss.dbeaver.ui.app.standalone/plugin.xml)) — `startupForegroundColor=31,51,71` (dark) instead of stock `231,231,231` (light) so splash overlay text is legible on the white NaviEaver splash.

### Entity editor tabs

- **Data tab first.** [EntityEditor.addPages()](plugins/org.jkiss.dbeaver.ui.navigator/src/org/jkiss/dbeaver/ui/editors/entity/EntityEditor.java) was rewired to call `addContributions(POSITION_START)` *before* `addEditorTab(defaultEditor)`. The cached per-class `editorDefaults.pageId` lookup is also bypassed so every opened table lands on Data, not Properties (Properties was historically the default just because it was leftmost).

### Automatic backup (background, tray-based)

Right-click **Scheduled Backup...** on a navigator connection / database / schema node (Postgres, MySQL) → pick an interval (every N minutes) or a fixed time (hourly / daily HH:MM / weekly) + output folder. NaviEaver runs the backup on a schedule while the app is open, and — when the window is closed — **minimizes to the Windows system tray and keeps running** so backups continue. **Windows-only for now.** (The user-facing name is **"Scheduled Backup"** everywhere; command/class ids keep the internal `autoBackup`/`AutoBackup*` names.)

- **In-app scheduler** — [NaviEaverInAppScheduler](plugins/org.jkiss.dbeaver.registry/src/org/jkiss/dbeaver/registry/task/NaviEaverInAppScheduler.java) `implements DBTScheduler`, registered in [registry/plugin.xml](plugins/org.jkiss.dbeaver.registry/plugin.xml) as `<scheduler>` under `org.jkiss.dbeaver.task`, gated `win32` via `<enabledWhen><systemTest property="osgi.os" value="win32"/>`. This lights up the pre-existing (CE-unimplemented) `DBTScheduler` seam — `TaskRegistry.getActiveSchedulerInstance()` and the Tasks-view "Next Run" column now work. **No OS scheduler / no CLI** — an inner [PeriodicJob](plugins/org.jkiss.dbeaver.model/src/org/jkiss/dbeaver/model/runtime/PeriodicJob.java) ticks every minute and runs due tasks via `DBTTaskManager.runTask(...)`. Schedules are persisted **inside each task's own properties** (key `navieaver.schedule`), so they survive restarts and travel with the task; nothing extra in tasks.json format. The scheduler auto-starts its dispatcher in its constructor; the workbench forces instantiation once at [ApplicationWorkbenchAdvisor.postStartup()](plugins/org.jkiss.dbeaver.ui.app.standalone/src/org/jkiss/dbeaver/ui/app/standalone/ApplicationWorkbenchAdvisor.java) via `taskManager.getRegistry().getActiveScheduler().getInstance()` (model-interface path, so standalone needs no registry dep).
- **One unified "Scheduled Backups" screen (tabbed)** — [ScheduledBackupsDialog](plugins/org.jkiss.dbeaver.core/src/org/jkiss/dbeaver/ui/actions/backup/ScheduledBackupsDialog.java) (`extends BaseTitleDialog`, `implements BackupConfigPanel.Host`) hosts a `CTabFolder` with two tabs:
  - **Backups** — a horizontal `SashForm`: left = schedules `TableViewer` (Target / Frequency / Next run / Last run) with New… / Edit… / Delete / Run now / Enable-Disable / Open folder; right = the dump **files** found in the selected schedule's `export.outputFolder` (Name / Size / Created, scanned via `Files.list`, filtered by extension `.sql/.dump/.backup/.tar/.gz/.zip`, newest first) with **Restore… / Open / Reveal in folder / Delete file**.
  - **Configure** — the create/edit **form** = [BackupConfigPanel](plugins/org.jkiss.dbeaver.core/src/org/jkiss/dbeaver/ui/actions/backup/BackupConfigPanel.java) (the old AutoBackupDialog body extracted into a reusable composite: Target + Change…, Schedule, Destination, Options, Save/Reset). New/Edit switch to this tab; the dialog's own button-bar is just **Close** (form has its own Save; schedule/file actions apply immediately). Validation surfaces on the dialog's title header-band via the `Host.setError` callback.
  Opened from the main **Database** menu + **Database Navigator toolbar** (→ Backups tab), or from the navigator right-click **Scheduled Backup…** (`org.jkiss.dbeaver.core.autoBackup` + [AutoBackupHandler](plugins/org.jkiss.dbeaver.core/src/org/jkiss/dbeaver/ui/actions/backup/AutoBackupHandler.java), gated by `AutoBackupPropertyTester`) → opens straight on the **Configure** tab pre-scoped via `new ScheduledBackupsDialog(shell, scope)`.
- **Generic backup props (no ext dep)** — `BackupConfigPanel.buildTaskProperties` builds the task state map as **generic JSON** (`exportObjects=[{database:<fullId>, schemas:[name]}]` for pg / `{catalog:<fullId>}` for mysql, plus `project` / `dataSource` / `export.outputFolder` / `export.outputFilePattern` / `pg.format`), using only model API. Provider→task map: `postgresql`→`pgDatabaseBackup`, `mysql`→`mysqlDatabaseBackup`. `AutoBackupHandler.resolveScope(node)` / `scopeFromTask(task)` / `pickTargetNode(shell)` are reusable statics. Store the output folder with **backslashes** (`C:\…`) — the native-tool path resolver `DBFFileSystemManager.getPathFromString` treats a `C:/…` value as a URI (scheme `C`) and fails validation with *"File system schema 'C' not recognized"*.
- **Quick restore (pick target DB)** — the Backups tab's **Restore…** builds a generic restore task via `AutoBackupHandler.buildRestoreProperties(target, restoreType, file)`: provider→restore map `postgresql`→`pgDatabaseRestore` / `mysql`→`mysqlDatabaseRestore`; keys `project` / `dataSource` / `databaseObjects=[<targetFullId>]`, pg adds `pg.restore.inputFile` + `pg.restore.database` + `pg.format` (`.sql`→PLAIN else CUSTOM), mysql adds `inputFile`. User picks the **target DB** via `ObjectBrowserDialog` (may differ from the dump's source), confirms an overwrite warning, then the task is **created → run → deleted** (transient, carries the marker so it never shows in Database Tasks; the manager also filters task types containing `restore` out of the schedules list).
- **Separate from Database Tasks** — every backup task carries marker `navieaver.autoBackup=true`. [DatabaseTasksTree.refreshTasks()](plugins/org.jkiss.dbeaver.tasks.ui.view/src/org/jkiss/dbeaver/tasks/ui/view/DatabaseTasksTree.java) **filters these out** so they never appear in DBeaver's generic Database Tasks view. Enable/Disable = `scheduler.removeTaskSchedule` (task+marker kept so it stays hidden). Icon: functional glyph [scheduled_backup.svg](plugins/org.jkiss.dbeaver.ui/icons/misc/scheduled_backup.svg) (hand-authored SVG, teal `#0c8478` — **not** via `render-brand-icons.ps1`, which only draws the brand mark) used for both commands' menu/toolbar entries.
- **Minimize-to-tray** — [BackgroundTrayManager](plugins/org.jkiss.dbeaver.ui.app.standalone/src/org/jkiss/dbeaver/ui/app/standalone/BackgroundTrayManager.java) + [ApplicationWorkbenchWindowAdvisor.preWindowShellClose()](plugins/org.jkiss.dbeaver.ui.app.standalone/src/org/jkiss/dbeaver/ui/app/standalone/ApplicationWorkbenchWindowAdvisor.java) (was `return true`; now vetoes the close and hides the shell when a schedule exists + tray pref on). Reuses the AWT-based [TrayIconHandler](plugins/org.jkiss.dbeaver.ui/src/org/jkiss/dbeaver/ui/TrayIconHandler.java) (extended with a "Show NaviEaver" / "Exit NaviEaver" menu + restore-from-hidden). Pref `navieaver.autobackup.minimizeToTray` lives in the `InstanceScope` node `org.jkiss.dbeaver.ui.app.standalone` (same node as `navieaver.filesPanel.autoHidden`); the dialog and the manager share the node/key string literally.
- **Requirements for unattended runs:** connection must have a saved password (CE has no master password — static key in `BaseProjectImpl`, so decryption is prompt-free); native client (pg_dump/mysqldump) installed. A failed run raises a `showNotification` balloon and is logged; it never blocks.
- **TODO (macOS/Linux):** the scheduler tick itself is cross-platform, but the feature is enabled only on `win32` (the `<scheduler>` enablement + close-to-tray). To support other OSes: relax the enablement gate, verify AWT `SystemTray`/`TrayIcon` + shell `setVisible(false)` behavior per platform, and confirm the native-client path resolution. On non-win32 today `getActiveSchedulerInstance()` returns null → the "Next Run" column is hidden and closing the window exits normally.

### Portable connection export/import (`*.nvconn`)

Move one or more connections — **with** their saved DB/SSH passwords, driver properties, network handlers and referenced key/cert files — to another machine as a single passphrase-encrypted file. Entry points: **Database ▸ Export/Import Connections…**, navigator right-click on selected connection(s) (**Export Connections…**, multi-select supported), and **File ▸ Export/Import ▸ Connections**. All code in [plugins/org.jkiss.dbeaver.core/src/org/jkiss/dbeaver/ui/actions/conntransfer/](plugins/org.jkiss.dbeaver.core/src/org/jkiss/dbeaver/ui/actions/conntransfer/); registered in [core plugin.xml](plugins/org.jkiss.dbeaver.core/plugin.xml) as commands `org.jkiss.dbeaver.core.exportConnections` / `.importConnections` (mirroring the Scheduled Backup wiring).

- **No hand-rolled format.** Serialization reuses the stock registry seam: `DataSourcePersistentRegistry.saveConfigurationToManager(monitor, buffer, Predicate<DBPDataSourceContainer>)` to write a subset, and `loadDataSources(List.of(new DataSourceMemoryStorage(bytes)), buffer, null, refresh=true, purgeUntouched=false)` to read it back. The payload *is* `data-sources.json`. Precedent: [DataSourceRegistryRM](plugins/org.jkiss.dbeaver.registry/src/org/jkiss/dbeaver/registry/rm/DataSourceRegistryRM.java).
- **Credentials land inline** because [DataSourceConfigurationManagerBuffer](plugins/org.jkiss.dbeaver.registry/src/org/jkiss/dbeaver/registry/DataSourceConfigurationManagerBuffer.java) reports `isSecure() == true`, which sends `DataSourceSerializerModern` down the `savePlainCredentials()` branch instead of the separate `credentials-config.json`. That is the whole reason a single portable file works — don't swap in a different configuration manager.
- **`purgeUntouched` MUST stay `false`** on import. `true` deletes every connection *not* present in the archive.
- **`loadDataSources()` clears registry saved filters** before parsing, and the archive carries none. `ConnectionImportProcessor.preserveSavedFilters()` snapshots the target project's `saved-filters` (via `saveConfigurationToManager` with a reject-all filter) and re-injects them, so they survive. Remove that and importing silently wipes saved filters.
- **Key/cert files are inlined, not zipped.** `keyPath` (SSH) and `ssl.ca.cert` / `ssl.client.cert` / `ssl.client.key` **take precedence over** their content counterparts and are validated to exist ([SSHUtils.loadHostConfiguration](plugins/org.jkiss.dbeaver.net.ssh/src/org/jkiss/dbeaver/model/net/ssh/SSHUtils.java), [SSLHandlerTrustStoreImpl.readCertificate](plugins/org.jkiss.dbeaver.model/src/org/jkiss/dbeaver/model/impl/net/SSLHandlerTrustStoreImpl.java)) — so export reads the file, writes the text into the secure `keyValue` / `<prop>.value` property (which lives in the handler's `credentials` object) and **deletes the path property**. Property names and jump-server prefixes are listed once in `ConnectionArchiveFileProps` (hard-coded so core needs no dependency on the SSH bundle). Binary `ssl.keystore` (.p12/.jks) is **not** embedded — it is reported to the user instead.
- **Pruning.** `saveDataSources` writes `folders` / `network-profiles` / `auth-profiles` / `saved-filters` for the *whole registry* regardless of the datasource filter, so `ConnectionExportProcessor.pruneUnrelatedSections()` cuts them down to what the exported connections reference. Skip it and the archive leaks the rest of the workspace's folder tree.
- **Crypto** (`ConnectionArchiveCrypto`): PBKDF2-HMAC-SHA256, 600k iterations → AES-256-GCM; random salt/IV per export; the compact JSON of the envelope header is the GCM AAD, so tampering with the KDF parameters fails decryption. Passphrase is mandatory (min 8 chars) and held as `char[]`, zero-filled after use. Deliberately **not** `DefaultValueEncryptor` (AES/CBC, and its `makeSecretKeyFromPassword` just truncates the password to 16 bytes) and **not** `SecuredPasswordEncrypter` (DES, hard-coded key, deprecated).
- **Import conflicts** (id or name already present): `Create a copy` (default, new id + unique name) / `Overwrite existing` (reuses the existing id so the parser updates in place) / `Skip`. Missing drivers do **not** fail — `parseOrCreateDriver` silently creates a placeholder — so the import page has a Status column and the summary lists them explicitly.
- **The wizard UI was overhauled** in `006d7ef0da`: the select page has a search filter,
  Select all / Deselect all and double-click-to-tick (check state lives in an `Entry` record,
  not on the `TableItem`, because the table is rebuilt on every filter keystroke); the output
  page has a passphrase strength meter, show/hide, a match indicator, the default file name
  `navieaver-connections` and an overwrite warning. The same commit added an **Import
  Connections…** button to the connection wizard's toolbar
  ([ConnectionPageSettings](plugins/org.jkiss.dbeaver.core/src/org/jkiss/dbeaver/ui/dialogs/connection/ConnectionPageSettings.java)),
  shown only while a connection is being created and separated by a `SWT.SEPARATOR` because it
  abandons the connection being made rather than configuring it.
- Known limits: one project per export; driver JARs are not packaged; binary keystores not embedded.

### AI Assistant — local adapter only

Restored in the 26.1.5 merge after commit `50111e9bd6` had deleted it (227 files). The
upstream bundles came back as-is; the fork's changes on top are deliberately tiny so future
merges stay cheap.

- **What came back:** `org.jkiss.dbeaver.model.ai` (engines, tool-calling, registries),
  `org.jkiss.dbeaver.ui.ai` (AI Chat view `com.dbeaver.ai.chat`, 5 preference pages, engine
  configurators) and the test fragment `org.jkiss.dbeaver.model.ai.test`. No PRO dependency;
  no new target-platform dependency either — the engine is hand-rolled on JDK
  `java.net.http.HttpClient` plus the Gson already in the model bundle.
- **Five wiring points** were cut by the deletion and had to be re-added by hand: two module
  entries in [plugins/pom.xml](plugins/pom.xml) (the second lives inside the **profile-guarded**
  `<modules>` block — easy to miss), one in [test/pom.xml](test/pom.xml), and plugin entries in
  the runtime, ui and test features. The `<colorDefinition>` pair for `aiSuggestion` came back
  with upstream's `ui.editors.sql/plugin.xml`.
- **Three engines are registered.** Upstream's `openai` and `copilot` are left exactly as they
  come - the OpenAI engine files are byte-identical to the 26.1.5 tag, so they never conflict.
  The fork adds a third, `ai-assist-adapter`, in the new fork-owned package
  `model.ai/.../engine/adapter/`: `AIAssistAdapterEngine extends OpenAIEngine<AIAssistAdapterProperties>`
  (empty apart from the constructor - it is wire-compatible) and `AIAssistAdapterProperties extends
  OpenAIProperties`, overriding only `getBaseUrl()`, `getToken()` and `getContextWindowSize()`.
  The UI reuses `OpenAiConfigurator`, which is generic over `PROPERTIES extends OpenAIProperties`.
  Because the package is new, `Export-Package` in the model.ai MANIFEST carries one fork line.
- **The AI schema tools are scope-gated - binding the connection is not enough.** `listSchemaNames`
  and `listTableNames` call `AIUtils.isObjectInScope` and refuse anything outside the scope with
  *"Container 'x' is not in scope. Access restricted."* The scope defaults to `CURRENT_DATABASE`
  (`AIUtils.updateScopeSettingsIfNeeded`), which means the connection's **currently active** database -
  so an action that asks about an object in a *different* database gets every tool call denied, and no
  amount of prompt wording fixes it. That is why `AIActionUtils.askInChat` has a `DBSObject scopeObject`
  overload: it sets scope `CUSTOM` + `DBUtils.getObjectFullId(object)` (the same id contract as the
  manual scope picker - `getObjectFullId` <-> `findObjectById`) between `setDataSource` and
  `submitPrompt`, since `setDataSource` replaces the settings wholesale and `submitPrompt` reads them.
  One object covers its whole subtree: `AIDatabaseContext` derives the custom catalog/schema sets via
  `DBStructUtils.getObjectCatalog`/`getObjectSchema`, which return the object itself when it already is
  one, and `isObjectInScope` accepts a child whose parent is in the custom list. **Describe with AI**
  passes the object; **Fix with AI** and **Explain Plan** deliberately do not, because the statement
  they are about ran against the active database already. Side effect to keep in mind: the scope is
  persisted through `AIChatUtils.saveContextSettings`, so the chat's scope selector flips to Custom.
- **AI icon tone.** The AI icons were DBeaver blue (`#3387C5` / `#338ECC`) and stood out against the
  fork's teal set, so they were recoloured to `#0c8478` — `model.ai/icons/ai.svg` (which is the AI Chat
  view icon, the `chat.toggle` toolbar item **and** the icon on all three fork AI actions, so one edit
  covers them all) plus `ui.ai/icons/{ai-chat-send,attach,mic_off,robot,rocket,user}.svg`. Three are
  deliberately **left alone**: `mic_on.svg` stays red (`rgb(211,55,55)` = recording, pairing with a teal
  `mic_off`), and `engine_openai.svg` / `engine_copilot.svg` stay blue because they are the **vendors' own
  brand marks** and their job is to identify the provider — do not retint those. The adapter engine has
  its own hand-authored `icons/engine_adapter.svg` (a plug, Lucide/teal like `scheduled_backup.svg`); it
  used to borrow `engine_openai.svg`, which labelled a multi-provider local adapter as OpenAI.
  **`default="true"` in plugin.xml is inert** - `AIEngineDescriptor.isDefault()` is read nowhere.
  The active engine actually comes from two hard-coded fallbacks in `AISettings`
  (`setDefaultConfiguration` and `finishSettingsLoading`), both pointed at
  `AIAssistAdapterEngine.ENGINE_ID`. The XML attribute was moved onto the adapter anyway so the
  file does not contradict the behaviour.
  An earlier version instead repointed `OPENAI_ENDPOINT` at localhost and had `getToken()` hand
  out a placeholder - **do not go back to that**: it made "OpenAI" silently mean something else,
  and put fork edits in three upstream files that churn every release.
- **The adapter engine talks to [ai-assist-adapter](../ai-assist-adapter)**, a separate Electron
  app exposing several AI providers as an OpenAI-compatible server on
  `http://localhost:4924/v1`. The three overrides in `AIAssistAdapterProperties` are each there
  because the inherited behaviour would otherwise break the engine:
  - `getBaseUrl()` — the parent falls back to OpenAI's own endpoint when nothing is set.
  - `getToken()` — `OpenAIEngine.createClient()` throws on an empty token and
    `isValidConfiguration()` reports the engine as unconfigured, but the adapter does not
    authenticate, so a placeholder is handed out.
  - `getContextWindowSize()` — adapter model names are never in `KNOWN_MODELS`, and
    `OpenAIEngine.getContextWindowSize()` throws outright on null.
- **The adapter side matters too.** DBeaver drives `POST {base}/responses`, not
  `/v1/chat/completions`, and its SSE reader only understands Responses events — so the adapter
  grew a `/v1/responses` endpoint (its 1.9.0). It also has to advertise `gpt-`-prefixed model
  ids, because `OpenAIModels.isChatModel()` keeps only names starting with lower-case `gpt-`
  or `o` and otherwise the dropdown is empty. Both are documented in the adapter's own README.
- **Tool calling is not optional.** AI Chat sees database metadata only through the three CE
  functions `listSchemaNames` / `listTableNames` / `getTableDetails`. The adapter simulates
  function calling over the prompt, since no upstream provider supports it natively — so "chat
  answers" and "chat can see the database" are two separate things to test.

### Splash + brand

- Splash PNG is rendered by `tools/render-brand-icons.ps1` with the NaviEaver mark + "Powered by DBeaver" + "Customized by ducdt1298" baked in. `DBeaverSplashHandler` paints two lines on top at runtime: `Version 0.1.1` (bold) and `DBeaver <plain version> — Customized by ducdt1298` (normal).
- About-dialog hero image is `navieaver_about.png`; About blurb is in [about.properties](plugins/org.jkiss.dbeaver.ui.app.standalone/about.properties).

### Helper scripts ([tools/](tools/))

| Script | Purpose |
|---|---|
| `render-brand-icons.ps1` | Re-rasterise all NaviEaver icons (.ico/.icns/.xpm/.png/splash.png) from `navieaver-master.svg` using GDI+. Run after editing the SVG. |
| `patch-exe-icon.ps1` | Post-build: inject `navieaver.ico` into the launcher PE file's resource table and notify the Shell. **Must run after every clean build.** |
| `capture-window.ps1` | Screenshot the focused `NaviEaver*` window for visual diffing. |
| `build.cmd` / `build.sh` | Tycho wrapper. Patched for the in-repo `dbeaver-common` layout; no longer clones `dbeaver-jdbc-libsql`. |
| `checks/ConnectionArchiveCryptoCheck.java` | Round-trips a `*.nvconn` archive against a **built product** to prove the crypto still works — payload integrity, no plaintext leak, wrong-passphrase rejection, fresh salt/IV, GCM tamper detection. Java 21 single-file mode, no compile step; the header carries the exact command. Not a Tycho test because `ConnectionArchiveCrypto` lives in `org.jkiss.dbeaver.core`, which the headless test product does not include. |
| `checks/check-filter-panel-palette.sh` | Verifies the 11 filter/sort-panel theme colours still agree across all six files that mention them (ThemeConstants, `editors.data/plugin.xml` light defaults, `ResultSetThemeSettings` `@ThemeColor` fields, `e4-dark-data-editor.css` dark values, `bundle.properties` labels, and the two hexes in the core dark stylesheet). A typo in any one of them is silent at build time — the registry lookup just returns null and the panel falls back to a system colour. |
| `checks/check-whitespace-only-diffs.sh` | Flags files whose diff is only whitespace or line endings — the exact accident in `006d7ef0da`, which cost a 424-line conflict for no change. Run before committing, or against any range. |

## Workflow conventions

- **This fork:** work happens on `main`, with feature branches off it (the 26.1.5 upgrade was `feat/upstream-26.1.5-ai`). There is no PR flow and no `devel` branch here — [docs/devel.txt](docs/devel.txt) and the upstream conventions below describe DBeaver's process, not this repo's.
- Before committing, run `tools/checks/check-whitespace-only-diffs.sh`. A whitespace-only change to an upstream-shared file is invisible in `git log --stat` and guarantees a conflict on the next merge.
- Pure cosmetic PRs (typo/formatting) are explicitly **not** accepted per [.github/CONTRIBUTING.md](.github/CONTRIBUTING.md) — substantive change only.
- Commit message convention seen in `git log`: prefix with the issue id, e.g. `#40711 Fix result set metadata advanced copy (#41105)` or `dbeaver/pro#9113 ...`.
- The PR check workflow (`build-java` + `lint-java`) must pass; both are inherited from `dbeaver-common`, so a failure there often means a `dbeaver-common` update is needed in the sibling repo.

## Things that will trip you up

- Running `mvn` from this repo without the in-repo `dbeaver-common/` checkout fails immediately — the root pom references it as the Maven parent. Always go through `tools/build.{sh,cmd}` on first build; they clone it into the repo root. It is `.gitignore`d, so a fresh clone of NaviEaver won't have it until the build script fetches it.
- **Merging upstream: always pass `-X no-renames`.** The fork once renamed a few AI files into `ui/actions/backup/` and `ui/actions/conntransfer/`. Git's rename detection reads that as "the AI package moved there" and writes upstream's *new* AI classes into the backup package — 38 files in the wrong bundle, with no conflict to warn you. `-X no-renames` turns those into plain modify/delete conflicts you can see and resolve.
- **A non-`clean` build keeps deleted classes.** `mvnw package` without `clean` reuses each bundle's
  `target/classes`, so source files you *removed* stay compiled and get packaged into the jar - the
  removal looks done in git and in the UI while the dead classes still ship. Deleting the tipoftheday
  package left 12 stale entries in `org.jkiss.dbeaver.ui.app.standalone_*.jar` this way. After deleting
  sources, `rm -rf plugins/<bundle>/target` before rebuilding, or do a full `clean package`.
- **`-rf :<module>` does not work with Tycho.** Resuming a failed build skips the earlier modules, but the P2 target-platform resolution needs the whole reactor, so every skipped bundle turns into *"Missing requirement … could not be found"*. Re-run the full build instead; a warm `package` (no `clean`) is fast enough.
- **Tee-Object writes UTF-16.** Build logs captured by the runner scripts are UTF-16LE, so `grep` sees `B U I L D   S U C C E S S`. Pipe through `tr -d '\0'` first.
- Adding a new package to a bundle without exporting it in `MANIFEST.MF` compiles in the IDE (split packages, friend access) but fails the Tycho build, which honors OSGi visibility.
- Tests are `eclipse-test-plugin`, not standard surefire — they run inside an OSGi runtime via the headless product. Plain JUnit-from-IDE works only if you launch with the right PDE test configuration; `mvnw` is the reliable path.
- The IDE workspace is generated by `generate_workspace.{sh,cmd}` which calls `../idea-rcp-launch-config-generator` — that's a separate non-public repo. Without it, set up the workspace manually in Eclipse PDE by importing `plugins/`, `features/`, `product/`, and `test/` as existing projects, plus the sibling `dbeaver-common` plugins.
- **Tycho ignores the `<launcher><win><ico>` element.** The build copies the stock Equinox launcher executable verbatim, so `navieaver.exe` ships with the Eclipse leaf icon unless you run `tools/patch-exe-icon.ps1` afterwards. Don't skip this step — the on-disk icon is correct after patching even though Windows Explorer may still show the old one until its cache evicts.
- **Windows Explorer icon cache** keeps showing the previous icon even after the .exe resource is overwritten. The patcher script already calls `SHChangeNotify(SHCNE_UPDATEITEM + SHCNE_ASSOCCHANGED)` — usually a folder refresh (F5) is enough; if not, run `ie4uinit.exe -show` or `Stop-Process explorer -Force` (Explorer auto-restarts).
- **Renaming the launcher.** Three places must stay in sync: `<launcher name=...>` in [DBeaver.product](product/community/DBeaver.product), `<rootFolders>` in [product/community/pom.xml](product/community/pom.xml), and `appName` in [plugins/org.jkiss.dbeaver.ui.app.standalone/plugin.xml](plugins/org.jkiss.dbeaver.ui.app.standalone/plugin.xml). The pom.xml is the one most people forget — without updating it the output folder stays as the old name even though the .exe inside is renamed.
- **Per-class "last used tab" memory was disabled** ([EntityEditor.addPages](plugins/org.jkiss.dbeaver.ui.navigator/src/org/jkiss/dbeaver/ui/editors/entity/EntityEditor.java)) — if you re-enable `editorDefaults.pageId` lookup, existing workspaces will jump back to Properties on every open, defeating the "Data tab first" behavior.
- **`swt-selected-tab-highlight` on `.MPartStack` does not reach the tab strip — in either theme.** Measured on a built product (2026-06 platform): the selected-tab highlight renders `#2160bb` in light and `#2b79d7` in dark, for both view stacks and editor stacks. Light's teal `#0f9d8f` (`e4-dbeaver_prefstyle.css:92`) and dark's `#20b2a4` both lose — light to Eclipse's own `e4_default` stylesheet, dark to the upstream `CTabFolder { swt-selected-tab-highlight: #2b79d7 }` rule in `e4-dark_dbeaver_prefstyle.css:89`. The rest of the `.MPartStack` block *does* apply (tab fill, unselected gradient, outlines), so the block is not dead — only that one property. Don't "fix" it by adding a `CTabFolder` override to just one theme: that makes dark diverge from light rather than matching it. If the teal strip is ever actually wanted, change it for **both** themes in the same commit and re-measure.
- **The grid's empty area is the widget background, and two things set it.** This fork defaults `RESULT_SET_DRAW_EMPTY_CELLS_AREA` to `false` ([DataEditorsPreferencesInitializer.java](plugins/org.jkiss.dbeaver.ui.editors.data/src/org/jkiss/dbeaver/ui/editors/data/internal/DataEditorsPreferencesInitializer.java)) so nothing is painted below the last row or right of the last column — Navicat style. That makes the `Spreadsheet` Canvas background the only thing visible there, and **two** sources write it: `SpreadsheetPresentation.applyEmptyAreaBackground()` (from `controller.getDefaultBackground()`) and the editor-wide CSS rule `#org-eclipse-e4-ui-compatibility-editor Canvas { background-color }`, which the e4 engine applies to *every* Canvas in the editor (`#ffffff` light / `#2F2F2F` dark). Whichever runs last wins, and CSS re-runs on its own schedule. `LightGrid.setDrawEmptyArea()` used to force `SWT.COLOR_WHITE` here, which agreed with the light CSS by luck and produced a white slab under the data in dark; worse, the race made it *intermittent*, so a forced repaint (e.g. `PrintWindow`) showed the correct dark colour while the screen showed white. Keep the Java side reading the theme, never a literal — then both sources agree in both themes.
- **Comments in the DDL panel** require **both** `OPTION_INCLUDE_COMMENTS` and `OPTION_DDL_SOURCE` set to true. `OPTION_INCLUDE_COMMENTS` alone only emits inline `-- comment`; the standalone `COMMENT ON COLUMN` block is gated by `OPTION_DDL_SOURCE` inside [PostgreTableManagerBase.addObjectExtraActions](plugins/org.jkiss.dbeaver.ext.postgresql/src/org/jkiss/dbeaver/ext/postgresql/edit/PostgreTableManagerBase.java) (`if (isDDL || !table.isPersisted())`).
