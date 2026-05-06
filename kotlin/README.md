# gitemail (Kotlin / Compose Desktop)

Native desktop GUI for the gitemail harvester. Built with **Compose Desktop** — same harvester logic as `gitemail.py`, but the UI is a real native window with a force-directed graph (no browser involved).

## Layout

```
kotlin/
├── build.gradle.kts        Gradle config (Kotlin DSL, Compose plugin)
├── settings.gradle.kts
├── gradle.properties
└── src/main/kotlin/com/gitemail/
    ├── Main.kt             Compose Window + App shell
    ├── Settings.kt         Left pane: navbar + sliders + checkboxes + Scan button
    ├── Graph.kt            Center pane: force-directed Canvas + physics (ForceLayout)
    ├── Details.kt          Right pane: selected-node info + legend
    ├── Github.kt           GitHub API wrapper (java.net.http.HttpClient)
    └── Scan.kt             Graph builder + harvest functions + BFS + backfill
```

## Prereqs

- JDK to run Gradle: **17 or 21 (LTS)** is safest. Compose Desktop targets JDK 17+.
- Gradle 8.10+

```bash
mise use -g java@temurin-21 gradle@8.10   # or SDKMAN, pacman, brew, etc.
```

## Run in development

```bash
cd kotlin
gradle run            # downloads Compose deps, compiles, opens the window
```

## Build a distributable

Compose Desktop wraps `jpackage`. The output is platform-specific (run on each target OS, or in CI with the right runner).

### App image — folder with launcher binary, no JRE needed

```bash
gradle createDistributable
# launcher: build/compose/binaries/main/app/gitemail/bin/gitemail   (Linux)
#           build/compose/binaries/main/app/gitemail.app            (macOS)
#           build/compose/binaries/main/app/gitemail/gitemail.exe   (Windows)
```

Output is ~80 MB total (most is the bundled JRE). Zip it and ship.

### Native installer

```bash
gradle packageDistributionForCurrentOs
# Linux:   build/compose/binaries/main/deb/gitemail_*.deb
# macOS:   build/compose/binaries/main/dmg/gitemail-*.dmg
# Windows: build/compose/binaries/main/msi/gitemail-*.msi
```

End users double-click the installer; nothing else to install on their side.

### Smaller binary (optional)

To shave size, set up Compose's R8 minification or skip the bundled JRE modules you don't need. Rough sizes after minification: ~40-50 MB. The README skips this for simplicity.

## What it does

- BFS from a seed username, harvest emails on every user reached.
- Discovery sources: commit author/committer, co-author trailers, contributors, collaborators, PR authors/reviewers, followers/following.
- After BFS, runs a depth-0 email backfill on any node the BFS didn't traverse.
- All settings are exposed as sliders/checkboxes in the left pane.
- Click a node in the graph to see its emails, names, sources, and edges. Drag a node to pin/move it.

`GITHUB_TOKEN=ghp_...` in the environment lifts the API rate limit from 60 to 5,000 req/hr — or paste the token into the GUI's token field at runtime (memory only).
