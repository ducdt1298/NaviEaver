# NaviEaver – AI Agent Instructions

**Read [CLAUDE.md](CLAUDE.md) instead.** It is the single source of truth for this repository.

This file used to carry upstream DBeaver's agent instructions. They were kept out because they
contradict this fork on the things an agent gets wrong first:

- **Build layout.** Upstream expects `dbeaver-common` as a *sibling* directory (`../dbeaver-common`).
  This fork keeps it *inside* the repo root, and the poms are patched accordingly.
- **Helper repos.** Upstream still lists `dbeaver-jdbc-libsql`; it was extracted from the build
  upstream in `9b5f105ba2` and is no longer used here.
- **Branch and PR conventions.** Upstream develops on `devel` and takes pull requests. This is a
  personal fork: work happens on `main` and feature branches off it, and there is no PR flow.
- **Branding.** Nothing user-facing may say "DBeaver" except the window title, the About dialog
  and the Welcome-panel brand text. Upstream's instructions have no such rule.

CLAUDE.md covers all of the above plus the fork's customizations, the post-build steps the
launcher needs, and the playbook for merging a new upstream release.
