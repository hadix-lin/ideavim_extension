# AGENTS.md

## Project

IntelliJ IDEA plugin (Kotlin) extending IdeaVim: switches the OS input method to English in normal mode and optionally restores the previous one in insert mode. Supports macOS, Windows, and Linux (fcitx/fcitx5, fcitx5-rime ASCII mode, ibus). No server or CLI; behavior is exercised through the IDE.

## Build

- Use the system `gradle` (9.9.2 here). There is no wrapper: `gradle/` is empty and `gradlew*` is gitignored.
- `gradle buildPlugin` → `build/distributions/ideavim_extension-<version>.zip` (the 2.x plugin names it after the project directory; install with "Install Plugin from Disk").
- `gradle runIde` starts a sandbox IDE with the plugin; this is the main verification loop.
- `gradle compileKotlin` for a fast compile check; `gradle verifyPluginProjectConfiguration` for structure/config verification; `gradle verifyPlugin` runs the Plugin Verifier.
- `jvmToolchain(25)` is configured without a toolchain resolver, so a local JDK 25 must be installed (project SDK is `liberica-25`).
- No CI workflows; packaging/release is manual.

## Build config gotchas

- The source imports IdeaVim internals (`com.maddyhome.idea.vim.*`), and IdeaVim is **not bundled** with IntelliJ IDEA. The build pins it with `intellijPlatform { plugin("IdeaVim:2.49.1") }`. The code now uses the 2.49.1 APIs (`injector.vimState`, `ModeChangeListener`, `injector.listenersNotifier`, `toVimNumber()`/`toVimString()`); re-check API compatibility before bumping.
- The Gradle 2.x migration is complete: `org.jetbrains.intellij.platform` 2.20.1, target IntelliJ IDEA 2026.3, JDK 25 toolchain.
- IntelliJ IDEA Community (`IC`) is no longer published after 2025.3. For 2025.3+ use `intellijIdea("<version>")`; `create("IC", ...)` resolves to a missing artifact.
- `intellijIdea("<version>")` resolves through the installer coordinates (`idea:idea`), so `repositories { intellijPlatform { defaultRepositories() } }` is required. `releases()`/`marketplace()` alone fail with `Could not find idea:idea:<version>`.
- `sinceBuild = 263` matches the 2026.3 target (build 263) and the JDK 25 toolchain. Gradle patches `<idea-version since-build>` from `pluginConfiguration.ideaVersion`; `src/main/resources/META-INF/plugin.xml` is synced to 263, so keep both aligned when changing compatibility.
- The 2026.3 platform bundles commons-lang3 but **not** commons-lang 2. Import `org.apache.commons.lang3.*`; `org.apache.commons.lang.*` will not compile.
- `settings.gradle.kts` applies `org.jetbrains.intellij.platform.settings` (2.20.1), which sets `kotlin.stdlib.default.dependency=false`. Because that puts the platform plugin on the build classpath, `build.gradle.kts` applies `id("org.jetbrains.intellij.platform")` **without** a version. The project keeps `compileOnly(kotlin("stdlib"))` because the platform dependency does not expose the stdlib jar; do not change it to `implementation`, or the stdlib may be bundled and conflict with the platform's copy.
- Version is in `build.gradle.kts` (`version = "1.10.0"`). User docs and changelog are duplicated in `README.md` and `plugin.xml` (`<description>`, `<change-notes>`), in both English and Chinese; update all when releasing.
- `build/` holds stale artifacts from the old 2023.1 / IdeaVim 2.7.0 build (e.g. 1.8.x zips). Do not use them to infer current behavior.
- `buildPlugin` emits a Gradle 10 deprecation for `Task.getAnt()` from the `:instrumentCode` task. It is upstream in IntelliJ Platform Gradle Plugin 2.20.1 (the latest release) and has no project-side fix.

## Architecture

- Entry points are two `<vimExtension>` registrations in `src/main/resources/META-INF/plugin.xml`: `:set keep-english-in-normal` (`KeepEnglishInNormalExtension`) and `:set keep-english-in-normal-and-restore-in-insert` (`KeepEnglishInNormalAndRestoreInInsertExtension`). There is no startup activity; IdeaVim drives these extensions through the `:set` options, with `init()` enabling the switcher and `dispose()` disabling it.
- `InputMethodAutoSwitcher` is the core singleton. It listens for Escape commands and tracks `injector.vimState.mode` transitions in the platform `CommandListener` to detect insert-mode entry (not IdeaVim's internal `listenersNotifier`), plus editor focus gain and application deactivation (opt-in `restore_input_source_on_deactivate`), then dispatches switching to a single daemon `ThreadPoolExecutor` with `DiscardPolicy`. Keep blocking/process work on that executor, not the EDT.
- `SystemInputMethodSwitcher` lazily picks the OS delegate on first use: `mac/`, `win/`, or `lin/`. On Linux it checks `QT_IM_MODULE`/`GTK_IM_MODULE` for fcitx vs ibus and `rime_ascii` for the fcitx5-rime path.
- User settings come from IdeaVim global variables, not IDE settings: `keep_input_source_in_normal`, `keep_input_source_in_insert`, `context_aware`, `rime_ascii`.
- macOS uses a prebuilt JNA library loaded from `src/main/resources/darwin*/libinput-source-switcher.dylib`; its native source is not in this repo. Windows uses JNA `user32`; Linux shells out to `fcitx-remote`/`fcitx5-remote`, `busctl`, or `ibus`. JNA comes from the bundled `com.intellij.modules.jna` plugin, declared with `bundledPlugin(...)`; it is no longer an implicit compile dependency.
- `context_aware` logic lives in `InputMethodAutoSwitcher.insertListener` (inspects ASCII/non-ASCII letters around the caret); it only applies when restore-in-insert is enabled.

## Testing

- There is no `src/test` and no tests; `testImplementation(kotlin("test"))` is declared but unused.
- Real verification is manual and OS-dependent: `gradle runIde` (IdeaVim comes from the declared plugin dependency), set `:set keep-english-in-normal[-and-restore-in-insert]` in normal mode, then exercise insert/escape/refocus and platform input switching. Required system input sources/engines are listed in `README.md`.
