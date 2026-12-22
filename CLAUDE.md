# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build & Development Commands

```bash
./gradlew assembleDebug       # Build debug APK
./gradlew installDebug        # Install debug APK to connected device
./gradlew build               # Full build + lint
./gradlew lint                # Run lint only
./gradlew :app:dependencies   # Inspect dependency tree
```

Gradle wrapper is `8.6`. JVM unit tests cover pure functions in `core/` (`./gradlew testDebugUnitTest`); there are no instrumented/UI tests.

**JDK**: `assembleDebug` needs JDK 17. The machine's default `JAVA_HOME` is Oracle GraalVM 21, which makes `:app:compileDebugJavaWithJavac` fail in `JdkImageTransform` (`jlink` on `core-for-system-modules.jar`), so prefix builds with `JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home`.

**Release signing is optional and conditional** (see `app/build.gradle.kts`): a `release` signing config is only created when complete signing info is available, from `keystore.properties` at the project root (local, git-ignored) or env vars `KEYSTORE_BASE64` / `KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD`. Without it, `assembleRelease` produces an **unsigned** APK.

**GitHub Actions** (`.github/workflows/release.yml`): a release build triggers only on `v*` tag pushes and uploads the APK to the GitHub Release. If the `KEYSTORE_BASE64` secrets are configured it uploads a signed release APK, otherwise it falls back to a debug APK (unsigned release APKs cannot be installed).

## Debugging

```bash
adb shell logcat -s ProxyServer:BaiduYunClient:YunIndex:MediaLocator:HlsM3u8Handler:HlsChunkHandler:HlsProxyHandler:PlaybackService
```

All `Log` tags are class names (e.g., `"BaiduYunClient"`, `"ProxyServer"`).

## Architecture

This is a **single-module Android app** (no library modules) that runs a local Ktor HTTP proxy server and plays HLS video through Media3 ExoPlayer. It is a Kotlin-native port of a Python "Baidu Pan HLS proxy service."

**Data flow for playback:**
1. User enters a directory name in the Compose UI → `PlaybackService` constructs a playlist URI: `http://127.0.0.1:<port>/hls/<dir>/playlist.m3u8`
2. ExoPlayer requests the `.m3u8` → local `ProxyServer` (Ktor CIO, binds 127.0.0.1, auto-assigned port) → `HlsProxyHandler`
3. `HlsProxyHandler` fetches the file list from `BaiduYunClient`, rewrites chunk URLs via `M3u8Rewriter`, and streams `.ts` segments from Baidu Pan through the proxy
4. Both handlers resolve the target file through `YunIndex.fsid(yunPath)` (path mapping + directory listing + in-memory TTL cache); segment content is never cached

**Key layers:**

| Layer | Package | Role |
|---|---|---|
| UI | `ui/` | Jetpack Compose (Material 3), hand-rolled `NavState` stack, `MediaController` connection to playback service wrapped in `PlaybackController` (UI reads state, never scripts the raw Player) |
| Playback | `service/` | `PlaybackService` (MediaSessionService) that owns ExoPlayer, MediaSession, and the proxy lifecycle |
| Proxy | `proxy/` | Embedded Ktor CIO server (`ProxyServer`), request routing + credential parsing (`HlsProxyHandler`), playlist URL rewriting + token injection (`M3u8Rewriter`), account-pool deep module (`MediaLocator`: ordered probing, cooldowns, per-account `BaiduYunClient` + `YunIndex`), and `YunIndex` (path → fsid resolution scoped **per account**: directory listing, TTL cache, "directory tried" negative marker). fsid indexes and dlink caches are per-account by construction — never share them across tokens. The credential for a playlist/segment request comes from the URL (`?access_token=`, injected by the proxy; the preferred account's response is left un-injected) |
| API client | `baidu/` | `BaiduYunClient` (Ktor OkHttp engine) calling Baidu Pan REST API — uses browser UA for listing, `pan.baidu.com` UA + access_token for downloads |
| Config | `config/` | `AppSettings` wrapping DataStore Preferences (access_token, fsid cache TTL, port, movie_api base URL) |

## Important Conventions & Gotchas

- **Log tags** use the class name as a string literal.
- **Network security**: cleartext HTTP is only permitted to localhost (`res/xml/network_security_config.xml`). Do not add cleartext for remote hosts.
- **HLS directory convention**: the app expects playlists at `/apps/{app_name}/movies/<user-input>/playlist.m3u8` on Baidu Pan. The media root is `HlsPaths.BAIDU_MEDIA_ROOT`, built from `BuildConfig.BAIDU_APP_NAME` (set in `app/build.gradle.kts`; must equal the Baidu Pan open-platform registered app name). Changing it requires a rebuild.
- **BLAST BufferQueue deadlock**: when destroying a `PlayerView`, first pause the player, then detach the surface, then destroy. Do not bind the player before the view is attached to a window. See `GesturePlayerView.kt` for inline notes.
- **Fullscreen orientation**: handled via `configChanges` in the manifest (orientation changes do not recreate the activity).
- **Account pool is dynamic**: `access_tokens` (one per line, first line = preferred) is read on every proxy request, so edits take effect without restarting the playback service; the playback URL itself never carries a token (probing happens in the proxy). Removing a token closes its `BaiduYunClient` on the next locate — no dangling OkHttp pools. When a movie exists on several accounts, **list order decides which account's copy plays**.
- **Library list and downloads use the preferred account only** (`AppContainer.preferredClient`). Multi-account library merge and per-task account binding are separate open decisions — do not extend playback's probing into them.
- **Delete fans out across every account** (`MovieRepository.deleteEverywhere` over `AccountClients`), unlike playback's first-match-wins probing: a movie that exists on several accounts must not leave orphan copies behind. Each account's outcome is reported (`Deleted` / `Absent` / `Failed`); the item leaves the list only when the **preferred** account's copy is gone, since the library list is that account's view. `AccountClients` owns non-preferred clients for process lifetime (separate from `MediaLocator`, which lives per playback session).
- **Cache settings** are snapshotted at service start time; changes require a process restart.
- **Baidu throttles objects ≥ 2MiB** (measured 2026-11): objects below 2MiB serve at ~1.1–1.4 MB/s per connection and scale with concurrency (4 lanes ≈ 3.6–5.8 MB/s aggregate); objects ≥ 2MiB are capped per account at ~20–100 KB/s and get *slower per connection* as concurrency rises. The cliff sits exactly at 2 MiB (2096952 B fast vs 2098268 B slow), holds across CDN nodes, IPv4/IPv6, Range requests and the PCS `/pcs/file` endpoint. This is why `SegmentFetcher` runs two lanes with different concurrency, and why segment size in the transcoding pipeline matters more than any client tuning. Full measurements and how to read the download logs: `docs/download/throughput.md`.
- **Download segments are written in index order** even though they are fetched in parallel: `.part` is appended only for the contiguous prefix, and `completedSegments` is persisted per segment. Verify a task with `media.ts.part` size == sum of the sizes of the segments in `completedSegments` (byte-exact, no gaps).
- **The CDN drops connections** (`java.net.ProtocolException: unexpected end of stream`) and OkHttp deliberately refuses to retry `ProtocolException`, so segment fetches must retry themselves. Those failures are connection-level, not dlink-level: retry immediately on a fresh connection without invalidating the cached dlink (invalidating costs a `filemetas` RTT for a link that was fine). A body shorter than `Content-Length` must be raised and retried, never appended to `.part`.
- **access_token** is stored in DataStore; refresh is manual (re-enter in Settings UI). The app only detects expiry when Baidu rejects a request.
- **JVM unit tests only** — `app/src/test` holds pure-function tests (e.g. `core/FanCodeTest.kt`) with JUnit 4; there are no instrumented/UI tests and no testOptions configured. Run them with `JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home ./gradlew testDebugUnitTest`.

## Agent skills

### Issue tracker

Issues and specs live as markdown files under `.scratch/` in this repo. See `docs/agents/issue-tracker.md`.

### Triage labels

Default five-role vocabulary (`needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`). See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: `GLOSSARY.md` + `docs/adr/` at the repo root (neither exists yet; created lazily). See `docs/agents/domain.md`.
