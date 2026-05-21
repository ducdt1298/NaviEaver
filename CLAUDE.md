# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

DBeaver Community Edition — a multi-platform database tool built as an Eclipse RCP / OSGi application. Java 21 source/target. Apache 2.0.

## Build

The build is **Maven (Tycho)**, not plain `mvn`. It requires sibling repositories cloned next to this one in the same workspace dir. The helper scripts handle this:

- `tools/build.sh` (Linux/macOS) and `tools/build.cmd` (Windows) — the canonical build entry points.
  - They clone `dbeaver-common` and `dbeaver-jdbc-libsql` as siblings of this repo if missing, then run `mvnw clean install` against `product/aggregate` with profiles `-Pproduct-dbeaver-ce,product-dbeaver-eclipse-ce,appstore -T 1C`.
  - The `mvnw` wrapper lives in `dbeaver-common`, not in this repo.
- Required workspace layout: `<workspace>/dbeaver` (this repo), `<workspace>/dbeaver-common`, `<workspace>/dbeaver-jdbc-libsql`. The root `pom.xml` includes `../dbeaver-common` and `../dbeaver-jdbc-libsql` as modules.
- CI is the source of truth for the supported build command — see `.github/workflows/push-pr-devel.yml`, which delegates to `dbeaver/dbeaver-common/.github/workflows/mvn-package.yml`.

To build a subset, invoke the wrapper directly against a specific module pom (e.g. `dbeaver-common/mvnw -pl :org.jkiss.dbeaver.model -am`). Do not run `mvn` from this repo's root — Tycho needs the aggregate.

### Local Windows build (this workspace)

Tycho needs a JDK (not just a JRE) — it invokes `javac` directly. The bundled DBeaver JRE under `C:\Users\duc01\AppData\Local\DBeaver\jre` is JRE-only and fails the build with `No compiler is provided in this environment`.

A portable Temurin JDK 21 is set up at `C:\Users\duc01\.jdk-build-temp\jdk-21.0.11+10` (download zip from `https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jdk/hotspot/normal/eclipse`, extract there). Build from a normal cmd shell:

```cmd
set "JAVA_HOME=C:\Users\duc01\.jdk-build-temp\jdk-21.0.11+10"
set "PATH=%JAVA_HOME%\bin;%PATH%"
tools\build.cmd
```

The shell script invokes `dbeaver-common\mvnw.cmd clean package -Pproduct-dbeaver-ce,product-dbeaver-eclipse-ce -T 1C -f product\aggregate`. The `appstore` profile that the upstream `tools/build.cmd` enables doesn't exist in this branch — running the wrapper directly with only the two `product-*` profiles is what actually works locally and is what subsequent builds in this repo have used.

Tycho is incremental for unchanged bundles only across module-level cache; `clean package` from a cold state takes ~15–30 min on first run (P2 + Maven dependency downloads), and ~2 min for warm rebuilds of a single bundle group.

Build logs land in `C:\Users\duc01\Desktop\dbeaver-build-logs\` (created by the helper scripts the assistant runs); search for `BUILD SUCCESS` / `BUILD FAILURE` near the bottom.

### Built artefact + JRE copy

The launcher artefact lands at:

```
product\community\target\products\org.jkiss.dbeaver.core.product\win32\win32\x86_64\<launcherFolder>\<launcherFolder>.exe
```

`<launcherFolder>` matches the `appName` property in [plugins/org.jkiss.dbeaver.ui.app.standalone/plugin.xml](plugins/org.jkiss.dbeaver.ui.app.standalone/plugin.xml) — on this branch it is `navieaver` (the NaviEaver rebrand).

The launcher needs a JRE next to itself. Tycho doesn't bundle one — the assistant copies it from the installed DBeaver:

```powershell
$src = 'C:\Users\duc01\AppData\Local\DBeaver\jre'
$dst = 'C:\Users\duc01\Desktop\dbeaver\product\community\target\products\org.jkiss.dbeaver.core.product\win32\win32\x86_64\navieaver\jre'
if (Test-Path $dst) { Remove-Item -Recurse -Force $dst }
Copy-Item -Path $src -Destination $dst -Recurse
```

The launcher executable is `navieaver\navieaver.exe`. Running it without `navieaver\jre\bin\javaw.exe` present gives the dialog *"A Java Runtime Environment (JRE) or Java Development Kit (JDK) must be available in order to run DBeaver."* and exits. Re-copy the JRE after every `clean package` since `product/community/target` is wiped each build.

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

## Workflow conventions

- All development happens on `devel`. `master` tracks recent stable releases. PRs target `devel` (see [docs/devel.txt](docs/devel.txt)).
- Pure cosmetic PRs (typo/formatting) are explicitly **not** accepted per [.github/CONTRIBUTING.md](.github/CONTRIBUTING.md) — substantive change only.
- Commit message convention seen in `git log`: prefix with the issue id, e.g. `#40711 Fix result set metadata advanced copy (#41105)` or `dbeaver/pro#9113 ...`.
- The PR check workflow (`build-java` + `lint-java`) must pass; both are inherited from `dbeaver-common`, so a failure there often means a `dbeaver-common` update is needed in the sibling repo.

## Things that will trip you up

- Running `mvn` from this repo without the sibling `dbeaver-common`/`dbeaver-jdbc-libsql` checkouts fails immediately — the root pom references them as modules. Always go through `tools/build.{sh,cmd}` on first build.
- Adding a new package to a bundle without exporting it in `MANIFEST.MF` compiles in the IDE (split packages, friend access) but fails the Tycho build, which honors OSGi visibility.
- Tests are `eclipse-test-plugin`, not standard surefire — they run inside an OSGi runtime via the headless product. Plain JUnit-from-IDE works only if you launch with the right PDE test configuration; `mvnw` is the reliable path.
- The IDE workspace is generated by `generate_workspace.{sh,cmd}` which calls `../idea-rcp-launch-config-generator` — that's a separate non-public repo. Without it, set up the workspace manually in Eclipse PDE by importing `plugins/`, `features/`, `product/`, and `test/` as existing projects, plus the sibling `dbeaver-common` plugins.
