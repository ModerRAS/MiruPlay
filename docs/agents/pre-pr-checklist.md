# Pre-PR Checklist

This checklist exists to catch one specific class of bug: **the kind where every unit test passes but the feature is broken in real use** — like v2.10.727, where 194 tests were green and the app could not play a single video (`Unexpected runtime error` on every attempt). Unit tests are CI's job; this manual check is for the gap between "tests green" and "works for the user".

Run it before opening (or pushing a branch for) any PR to `master`. It grows over time: **every feature PR adds its own items** (see the end).

## 1. The principle: test what unit tests cannot see

Unit tests run components in isolation, with tidy inputs, in a JVM. The bugs that survive them share these shapes — check each shape your change could hit:

| Failure class (tests green, feature broken) | Historical incident in this repo | How to check |
|---|---|---|
| **Runtime composition** — components wired together at runtime, tested only apart | #77: `DspAudioProcessor` + `MusicSrcBypassProcessor` both correct alone; the chain crashed on the first empty-buffer drain | Compose the real chain/wiring in a test AND drive it the way production drives it |
| **Boundary inputs** — empty/zero-length, EOF, flush, reconfigure, rapid repeats | #77: crash was on an EMPTY buffer drain before any audio played | Exercise the composed system with empty, EOF, flush, format-change, repeated calls |
| **Real user operation order** — the exact sequence a user does, not the sequence a test does | #77: crash hit every time a user pressed play, never in a test | Walk the real flow on the device: launch → browse → play → seek → exit → resume |
| **Real environment** — real codecs, AudioTrack/HAL, sample rates, network paths | #77: only manifests on-device (device native rate, real MediaCodec) | Verify on real hardware (HK1), not emulator/JVM |
| **Real data shapes** — real files/feeds the tests don't model | Episode-count inflation regression; CUE/整轨 music files | Test with real library content on the device |
| **Real transport quirks** — URL encoding, redirects, timeouts | WebDAV URL encoding (`+`→`%20`, per-segment) | Play through the actual remote source, not a local fixture |
| **Runtime state transitions** — toggling settings mid-play, restart mid-flow | DSP enable/disable while playing; scheduler double-run after restart | Toggle the setting ON DEVICE while the feature is running |
| **Native runtime packaging** — two copies of a shared C++ runtime get merged and the wrong one wins | #71 added `audio-dsp-native` + `pickFirsts += "**/libc++_shared.so"`; the app then packaged the NDK `libc++_shared.so` instead of `player-mpv-android`'s prebuilt one. `libmpv.so` (the libass host) failed to dlopen and every embedded ASS sample fell back to Media3's `SsaParser`, which drops zlib-escaped dialogue → subtitles silently stopped rendering | Inspect the built APK: `lib/*/libc++_shared.so` must be the player-mpv prebuilt copy (it exports `__from_chars_floating_point`), and there must be exactly one. On device, play an embedded-ASS episode and confirm `MiruLibass: Resolved libass API from packaged libmpv.so` + a visible subtitle |
| **Native lifecycle races** — a native player aborts when its window is invalidated outside the lifecycle it expects; JVM tests cannot see it | Embedded mpv's `mediacodec_embed` VO asserts (`vo_mediacodec_embed.c: WinID != 0 && WinID != -1`) when the surface is detached/EOF tears down while the VO is still active → SIGABRT in the mpv `vo` thread, most easily after EOF or when the next source starts during teardown | On the device with the mpv backend: play a short file to EOF and press BACK mid-play; logcat must contain no `Fatal signal 6` / `vo_mediacodec_embed` assertion and the app process must survive |
| **Cross-surface state** — TV settings ↔ WebAPI ↔ WebUI drift | Settings parity incidents | Change from both surfaces and re-check the other |
| **Container sample mangling** — the extractor (or its version) silently alters sample bytes before the app sees them | Media3 truncates SSA blocks at the first NUL (HandBrake legacy); zlib-compressed ASS bodies legitimately contain NULs, so whole karaoke lines vanished while unit tests (synthetic plaintext) stayed green | Play a real zlib-compressed ASS file on device; `Skipped malformed ASS sample` must stay ~0 and every styled line must render |
| **Priority-list gaps** — a codec/backend priority table covers only the codecs it was written for; the rest fall through to a catch-all ordered by something meaningless | AVC decoders all scored 4 in the default branch, alphabetical tiebreak put software ahead of vendor hardware → all H.264 software-decoded | Play one H.264 + one HEVC file on device; HUD/`MiruHealth` must show vendor `[HW]` decoders with ~0 drops for both |

## 2. Real-device verification (mandatory)

A change that affects anything user-visible is **not done** until it has been operated on a real device and observed working. This is the part that catches "tests green but broken".

- [ ] Debug APK installed on the HK1 (`miruplay-adb-debug` skill: connect → install → restart)
- [ ] The feature **actually operated** to completion and the expected result **observed on screen** (ADB screenshot / UI dump for Compose UI; NanoKVM for video-surface evidence)
- [ ] No `Player error`, `AndroidRuntime:E`, or new OpenObserve error rows during the walk
- [ ] Web-facing changes verified from a real browser against the device (WebUI + WebAPI)
- [ ] Only CI/docs/pure-JVM changes are exempt — and the PR must say so explicitly

### Minimum device walk-through (act as the USER, not as the developer)

1. Cold launch → mode selection → navigate with the remote into the touched area
2. Library loads real content (WebDAV/115/local)
3. Play an episode: picture + sound; seek; resume position; back out cleanly
4. Settings round-trip for settings-related changes (toggle on device AND from WebUI; confirm both show it)
5. Restart the app and re-check anything with state (resume, scan results, settings)

### Change type → minimum device verification

| Change touches | Minimum device verification |
|---|---|
| `player-core` / audio / subtitles | Play an episode end-to-end along the affected path (DSP on/off, subtitle on/off); observe picture + sound + seek |
| `ui-tv` screens / navigation | Walk the screen flow with remote keys; screenshot evidence |
| `data` / repositories / Room | Open library + detail + play — data renders and persists after restart |
| `web-control` / WebUI | Drive the WebUI from a browser; hit the affected routes; parity toggle on TV side |
| `scanner` / `media-source` | Add/test/scan a real source on the device; content appears |
| DSP / measure / calibration | Run the flow from WebUI on-device; apply to live playback and observe the change |
| Topping DAC (USB HID) | Plug the DAC into the HK1, grant USB permission, set volume at a safe level and observe the FRONT PANEL move; push a preset and confirm the display shows the bands |
| CI / docs / JVM-desktop-only | Exempt — state explicitly |

## 3. Composition-level test (when the change wires things together)

If the change touches anything **composed at runtime** — audio processor chains (`DspRenderersFactory`), renderer factories, media source adapters, data source factories, DI graphs, repository pipelines — add a test that:

- [ ] Instantiates the **real composition** (e.g. real `AudioProcessingPipeline` + `DefaultAudioSink.DefaultAudioProcessorChain`), driven like production (`DefaultAudioSink.processBuffers` semantics)
- [ ] Includes the boundary inputs from section 1: empty, EOF, flush/reconfigure, format change, rapid repeats
- [ ] Reference: `player-core/src/test/kotlin/com/miruplay/tv/player/MusicSrcBypassPipelineTest.kt`

## 4. Hard gates (CI already runs these — know their limits)

- [ ] `./gradlew assembleDebug`, `./gradlew test` (all modules), `./gradlew lint`
- [ ] `git status` clean of unrelated files; no line-ending flips (whole-file diff in `--stat` = endings rewritten, normalize before committing)
- These green only means the code compiles and behaves in isolation — they do **not** clear a user-facing PR. Sections 1–2 do.

## 5. Cross-check: existing features still work

Any module you touch, re-verify on the device every feature that consumes it. Items marked ✦ are regression items that must be extended when related features change.

### 5.1 Playback pipeline (`player-core`, `player-mpv-android`, `player-mpv`, `player-ijkplayer-android`)
Re-verify when: player-core change, new AudioProcessor/renderer, `DspRenderersFactory`, subtitle renderer, `MiruPlayMediaService`.

- ✦ **Video playback on all 3 backends** (Exo / IJK / mpv): picture + sound, seek, pause/resume, stop — source types still route to the right backend
- ✦ **Audio DSP chain**: enabled / disabled / toggled at runtime; PEQ presets incl. surround downmix + limiter; format change mid-play (48k ↔ 44.1k, gapless next episode)
- ✦ **Music SRC bypass**: SYSTEM / SOFTWARE modes with 48kHz and 44.1kHz sources
- ✦ **Subtitles**: libass render (embedded + external .ass/.srt); an episode WITHOUT subtitle tracks still plays
- ✦ **libass native host**: the APK ships exactly one `libc++_shared.so` (the `player-mpv-android` prebuilt one) and `libmpv.so` dlopens — `MiruLibass: Resolved libass API from packaged libmpv.so` in logcat; if it is missing, ASS subtitles render as nothing (SsaParser drops every line)
- ✦ **Embedded mpv backend** (`EXPERIMENTAL_MPV_EMBEDDED`): fresh play renders picture; playing a short file to EOF AND pressing BACK mid-play both leave the app alive (no `Fatal signal 6` / `vo_mediacodec_embed.c` assertion); the picture must still render after re-entering playback
- ✦ **Playback progress**: resume position, save on stop, shown in library UI
- ✦ **MediaSession**: background playback, `/api/playback/command`, status reporting

### 5.2 Audio DSP & measurement (`audio-dsp-core`, `audio-dsp-native`, `audio-measure-core`, `audio-measure-android`)
Re-verify when: DSP plan compiler, FIR/biquad designers, native bridge, measure pipeline, calibration, or their routes change.

- ✦ **PEQ presets** apply to live playback and persist
- ✦ **Sweep measurement**: generate → capture → analyze → measured preset apply
- ✦ **Mic calibration** (.cal import/activate/list/download) doesn't disturb existing presets
- ✦ **REW EQ import** (`RewEqParser`)
- ✦ DSP off ⇒ bit-transparent passthrough (hear no difference, no resample)
- ✦ **Native DSP ABI**: `audio-dsp-native` links libc++ statically on purpose, so it must never contribute a second `libc++_shared.so` to the app merge; after touching its CMake/STL args or the app `packaging.jniLibs` block, rebuild the APK and run `:audio-dsp-native:connectedDebugAndroidTest` (`NativeDspBridge.isAvailable()=true`)
- ✦ **DSP section relocation**: TV 设置「音频 DSP」分区与 WebUI「音频 DSP」视图独立于播放设置；两侧入口都能打开 DSP 开关/预设/测量/校准，播放设置不再包含 DSP
- ✦ **RECORD_AUDIO runtime permission**: 首次扫频测量触发系统权限弹窗；授权后自动开始测量；拒绝后显示引导文案且不崩溃
- ✦ **扫频测量预检**（WebUI）：进入「音频 DSP」后显示麦克风检测结果（检测到/不可用 + 原因）与 4 步操作清单；不可用时「在设备上测量」按钮置灰
- ✦ **扫频全流程**：开始 → 播放双扫频（~10 s，无起播/结尾爆音）→ 分阶段进度文案 → 分析阶段提示 → 结果滚动可见；有效结果提示「应用为预设」，无效显示人话原因（时钟漂移边界/不一致/输入过载/IR 不锐利）
- ✦ **漂移边界 fail-closed**：估计到达 ±15 ppm 搜索边界时测量无效（不再产出 0 滤波器的"有效"退化结果）
- ✦ 交叉检查：测量用的 AudioTrack 独立于播放器 DSP 链；扫频前后正常播放、PEQ 预设应用不受影响
- ✦ **TV 房间校准向导**（音频 DSP →「房间校准向导」）：全屏向导 ① 检查设备页显示输出设备/麦克风/校准状态 + 粉红噪音开/停（停止后无残留音）→ ② 开始扫频（含 RECORD_AUDIO 权限门）→ 分段进度（无逐帧动画，主线程不占满）→ ③ 结果页显示人话原因（漂移边界/不一致等）或频响曲线 + 滤波器列表 + 「一键校准（全部声道）」→ 完成页显示自动命名的校准预设（房间校准 MM-dd HH:mm）
- ✦ 向导重开时若有上次测量结果直接落在结果页；Back 键关向导且噪音自动停止
- ✦ 交叉检查：向导用的测量流与旧「播放扫频并测量」chip、WebAPI measure/run 同源（AudioMeasureController）；改动后两条路径都仍能跑完并正确报告无效原因

### 5.3 Music mode (`ui-tv` music screens, `data`, player-core)
Re-verify when: music screens, music metadata, DSP chain, audio source handling.

- ✦ **Music library/album/player**: album list → detail → play (CUE / 整轨 / single tracks)
- ✦ Music DSP/SRC settings affect music playback without touching anime playback, and vice versa

### 5.4 Drama / anime modes (`ui-tv` mode, detail, library screens)
Re-verify when: navigation, mode selection, detail/library screens, metadata join logic.

- ✦ **Mode switching** anime ↔ drama ↔ music keeps state, doesn't leak sources
- ✦ **Library**: grid loads, refresh, scan doesn't duplicate entries
- ✦ **Episode dedup** by (season, episode) — file-count inflation stays fixed
- ✦ **Detail screen**: metadata join, episode list, comments via `bangumiEpisodeId` end-to-end
- ✦ **TV library resume**: the home screen has only one series-grouped 「继续追番」 row, one card per series; a latest unfinished episode resumes itself, a finished latest episode advances to the first later unfinished logical episode in order, and a completed series without a next episode is hidden. The old per-episode resume row is gone while WebControl `continueWatching` remains per-episode.
- ✦ **Resume target version**: tapping a multi-version target opens `EpisodeVersionDialog` for a manual choice; a single-version target plays directly. Normal playback auto-next still uses `NextPlaybackSourceResolver` and its existing version policy, without the series-card selection rule.

### 5.5 Media sources (`media-source`, `scanner`, MainActivity)
Re-verify when: source adapters, scanner, source config.

- ✦ **Local / WebDAV / SMB**: add, test (`/api/sources/test`), scan; WebDAV URL encoding in `resolvePlayableUri()` unchanged
- ✦ Scanner skips system dirs (`/proc`, `/sys` …)
- ✦ `test_local_path` intent hook still works

### 5.6 Metadata & data layer (`data`, `metadata`, `scraper`, `metadata-core`)
Re-verify when: Room schema, DAOs, repositories, Bangumi/TMDB clients, NFO.

- ✦ **Room migrations**: schema change ⇒ new migration + test; never bump version without one
- ✦ **Repository contracts**: interface + `*Impl` pairs in sync; no DB access outside `data`
- ✦ **Bangumi**: metadata fetch, episode comments, bangumi-archive sync routes
- ✦ **Bangumi OAuth 登录页代理**（TV 设置 → 元数据 → Bangumi 登录）：配置「出站代理」后对话框显示「授权页通过代理 … 加载」且授权页能打开（真机 / System WebView 109 实测：配置可达的 HTTP 代理后完整加载 Bangumi 登录页；应用代理关且系统代理为空时为 `net::ERR_CONNECTION_CLOSED`、代理侧零流量）；未配置时直连、无代理提示条；回环回调 `127.0.0.1`/`localhost` 不被代理；关闭对话框后进程内 WebView 代理已还原（再开别的 WebView 页面不受影响）。**A/B 前必须先清空系统全局代理并重启设备**，否则系统代理会掩盖应用代理缺失（见 §8 同题 failure class）
- ✦ NFO read/write round-trip

### 5.7 Cloud sync & RSS (`sync-engine`, `cloud-drive*`)
Re-verify when: RSS scheduler, cloud-drive adapters, token handling.

- ✦ **CloudDrive login/token/config/directories**; RSS subscription add/delete/list + run
- ✦ Scheduler starts once per launch, no double-run after restart

### 5.8 Web control (`web-control-core`, `web-control`, frontend)
Re-verify when: any route, DTO, server, or WebUI change. **Follow `docs/agents/settings-web-control-parity-checklist.md` for settings surfaces.**

- ✦ **Server boots** on 9978, `/api/info` responds; no route silently renamed/removed
- ✦ **WebUI (Vue)**: forms, playback control, library work against the real device
- ✦ **Settings parity** TV ↔ WebAPI ↔ WebUI, both directions
- ✦ `/api/proxy` 出站代理配置面不变（`GET/PUT` + `NetworkProxyDto` ↔ `rssProxy*`，TV/WebUI 共用）；它是配置端点，不是媒体中继

### 5.9 App maintenance (`app`, CI)
Re-verify when: app-update flow, logging, CI workflows.

- ✦ **App self-update**: check / download / install-permission; versionName logic
- ✦ **App update channel**: switch alpha/beta/stable in TV settings, WebAPI and WebUI; switching re-checks with the selected channel; channel persists across restart
- ✦ **Log upload** to OpenObserve; `/api/logs`, startup diagnostics
- ✦ CI green: `ci.yml` build + test + lint; release versioning unaffected (nightly retired)
- ✦ **Release channel flow**: after an alpha publish, latest.json contains `channels` with all published channels; promote via workflow_dispatch only edits the manifest and does not create a new release

### 5.10 Shared/JVM modules (`*-desktop`, `*-core` twins)
Re-verify when: shared core modules change.

- ✦ Twin modules compile and test on both targets

## 6. PR description requirements

- [ ] State what changed and **what was observed on the device** (flows walked, screenshots, logcat clean) — "tests passed" alone is not verification
- [ ] State which cross-check items from section 5 were exercised on device
- [ ] List any check you could NOT device-verify, with the reason

## 7. How to extend this checklist

Every feature PR appends to this file, in the same PR:

1. **Own check items** — how to operate the new feature on the device and what result to observe
2. **Cross-check items** — which existing feature shares state/chain/config with it, and how to prove that feature still works on the device
3. **New failure classes** — if you hit (or can imagine) a new "tests green but broken" mode, add a row to the table in section 1

The bar: every PR arrives with the feature operated and observed on real hardware, and the checklist keeps collecting every way "tests green" has lied to us.

## 8. Feature log (appended per PR)

### ASS NUL-truncation fix + playback health monitoring + AVC hardware decode (v2.15)

Own checks (all observed on HK1):

- Play an MKV with zlib-compressed embedded ASS (e.g. LV999 S01E02 ASSx2) OP: karaoke wipe + static lines render complete (L0+L1 layers); `Skipped malformed ASS sample` in logcat stays ~0 (one documented all-sentinel residual at most)
- TV settings → 播放 → 播放性能监测 → on: HUD appears top-left during playback; `MiruHealth`/`PlaybackHealth` lines flow in logcat AND persist to files/logs (run-as readable); toggle survives force-stop/restart/reinstall
- Play one H.264 file: HUD must show the vendor decoder `[HW]` (e.g. `c2.rk.avc.decoder`) with ~0 drops (was: `c2.android.avc.decoder` software with majority drops)
- Play one HEVC file: still vendor `[HW]` (e.g. `c2.rk.hevc.decoder`)

Cross-checks:

- Normal dialogue + no-subtitle episodes play unchanged; HDR software-decode preferences still honored (selector unit tests + default HEVC order untouched)
- libass native host: single `libc++_shared.so` per ABI in APK, `MiruLibass: Resolved libass API from packaged libmpv.so` on device
- Settings parity TV ↔ WebAPI ↔ WebUI for the new toggle (WebUI playback form switch; browser interaction not device-verified — no browser in test env)

### App i18n zh-CN/en-US/zh-TW/zh-HK/en-GB + in-app language switch (v2.16)

Own checks (all observed on HK1):

- Settings → Scan → Language: 6 chips render (Follow system/简体中文/繁體中文（台灣）/繁體中文（香港）/English (US)/English (UK)); currently selected chip highlighted
- Manual switch via prefs/WebAPI to en-US + force-stop/restart: home shows Discover/Search/Scan/Settings; settings menu/summaries render English with correct spacing ("Chinese Subtitles", not "ChineseSubtitles")
- Nested UiText resolution verified on device: source rows show "Local · Reachable" (was: "本地 · 可连接" — composable-path nested args fell back to Chinese while unit tests stayed green, see failure class below)
- Manual switch to zh-TW + restart: home shows 探索/搜尋/掃描/設定 (Traditional + TW wording, proves values-zh-rTW region matching)
- Reset to follow-system (delete app_language pref) + restart: back to Simplified on this zh-CN device, no crash (attachBaseContext reads prefs before applicationContext exists — this crashed on first device run: NPE on getSharedPreferences in attachBaseContext)
- Music mode chip in Scan panel: third chip reads Music (was: Anime twice — pre-existing copy bug fixed in passing)
- No AndroidRuntime:E on cold start, settings walk, or locale restart

Cross-checks:

- Existing media sources/scanning/playback untouched (no behavior change, pure copy move); full `./gradlew test` + `lint` green including MissingTranslation
- WebAPI/WebUI parity for the new setting: GET/PUT /api/settings/locale round-trip covered by WebControlSettingsRouteTest; WebUI scan card shows the language selector bound to the same store
- Robolectric UI tests assert via resolve(appContext), never hardcoded copy — locale-independent under any JVM default locale

New failure class (section 1 candidate):

- **Composed-path divergence** — the JVM-tested path and the device-rendered path resolve shared data through different code: UiText.resolve(context) (tested, correct) vs UiText.resolve() composable (untested, silently fell back to Chinese for nested args). Tests green, device half-Chinese. Check: every resolution entry point used in production must be exercised by at least one test with nested args, or all entries must funnel through a single tested implementation (as now: composable delegates to the context overload).

### Generic RSS online source (verified with ANi feed) + proxied playback

Own checks (all observed on HK1, proxy 192.168.63.94:7890):

- Direct HTTPS without proxy: `SocketTimeoutException` on feed fetch (443 filtered); with proxy in source connectionInfo: full scan completes (53 series dirs / 106 entries / 54 videos in ~105s), episode S/E parsed correctly on device (e.g. 黑色五葉草 S02E173)
- Direct playback of an ANi URL through proxy: first frame ~4.5s, `c2.rk.avc.decoder[HW]` 1080p, drop≈0; embedded CHT subs render
- Seek works over proxy (Range supported by origin): jumped 00:0x → 01:15, duration 23:45 known
- Transient proxy throughput dip stalls playback without error; seek-back recovers instantly (Exo buffers, no crash) — environmental, not an app bug
- No AndroidRuntime:E during scan/playback/seek

Cross-checks:

- Existing LOCAL/WEBDAV/SMB sources, scanner, WebDAV warmup, and longest-root matching untouched (id-lookup change scoped to ANI only — a broader change broke `configFor falls back to uri matching...` and was reverted to the scoped version)
- Full `./gradlew test` + `lint` green; new unit tests: ANi RSS/title/season parsing, DashEpisodePattern, AniMediaSource (MockWebServer incl. 206 probe), resolver ANI-proxy test
- Platform `MediaExtractor`/raw `HttpURLConnection` probes must never touch proxied URLs unauthenticated: container probe now opens connections through the configured proxy + UA; runtime extractor probe skips proxied sources (it would otherwise hang for minutes gating Exo start — this exact hang was observed on device before the fix)

New failure class (section 1 candidate):

- **Probe-gates-playback on unreachable networks** — a pre-playback metadata probe using a non-proxy transport (platform MediaExtractor, raw HttpURLConnection) hangs instead of failing fast, blocking the player start behind it with zero log signal. Check: every pre-playback network access must either share the playback transport/proxy config or have a hard timeout + skip path; verify on device with the origin blocked (direct connection must fail fast, proxy path must play).

### Bangumi OAuth 直连登录（回环回调 + 7 天轮换）(v2.18)

Own checks (unit-tested + 真机闭环已验证，HK1 @ 2026-10-20)：

- 未配置 client id/secret 时构建照常通过，设置页显示"未配置"状态而非崩溃（BuildConfig 空字符串兜底；CI 同仓库 PR 带 secret，fork PR 为空）
- 回调 `state` 对不上直接拒绝，不触发换 token；换 token 失败停留在 Failed 状态，可重试/取消
- 刷新逻辑：有效期内直接返回现有 token；临期（24h）自动 refresh 并持久化新 pair；refresh 失败但旧 token 未过期则继续用旧 token，不把用户踢下线
- `submitCallbackUrl` 的换 token 跑在新协程里，不占回环监听线程（izuko 踩过的坑：监听线程自取消会导致换 token 请求夭折）
- full `./gradlew assembleDebug test lint` green；新单测：OAuthClient 授权 URL/换 token/刷新/错误映射/MockWebServer、coordinator 状态机/去重/刷新边际/登出、SettingsViewModel 接线
- [真机] WebView 授权页加载 → 账号登录并授权 → 自动跳回：显示"Token 已保存在加密存储中。"+"有效期至 2026-10-27 20:57"（7 天 TTL 与 bgm access_token 一致，证明换 token 解析与落库正确）+ 退出登录按钮 + 左侧"元数据 已设置 1 项"
- [真机] 到达成功态本身即证明全链：授权 URL 三件正确 → 回环接住 code → token 端点 200 → 加密持久化 → UI 状态刷新
- [真机] force-stop 冷启动后登录态仍在，无崩溃；操作全程 logcat 无 AndroidRuntime:E

Cross-checks：

- 手动贴 Token 链路原样保留（coordinator 只读写同一套 SecurePreferences 键，互不覆盖语义外行为）；现有 Bangumi 搜索/收藏/同步走 `tokenProvider` 读到的仍是同一份 access token
- WebAPI/WebUI 刻意不同步 OAuth 流程：回环回调 + WebView + 外部浏览器都是设备本地能力，Web 端已有手动 token 读写端点覆盖管理面；TV 设置页为唯一入口（surface-specific，见 parity 表）
- 新增 i18n key 四地对齐 + UiTextResolver 映射（lint MissingTranslation 通过）
- [真机] 同步全部 Bangumi 进度在空媒体库下点按无可见变化——符合设计（`animeCount > 0` 才显示结果行，`syncAllBangumi()` 空库直接返回零统计且不联网），不是 bug

Not device-verified (to be covered by follow-ups, reason recorded)：

- 外部浏览器路径（回环监听在外部浏览器回调下的存活）——当时设备无可用系统浏览器做对照，且 WebView 路径已证明回环有效
- 退出登录清理 —— 会登出用户刚登录的真实账号，需用户授权后再测
- 临期自动刷新 —— 需改系统时间或等 6 天窗口，单测已覆盖分支
- 无网络/代理未配失败态 —— 墙内直连 bgm.tv 本就超时，失败重试分支走单测

New findings (section 1 candidates / product constraints)：

- **【v2.18 当时结论 · 2026-11 已修】WebView 不走应用代理，只认系统全局代理**：墙内网络下没有系统代理的盒子连授权页都打不开（ERR_CONNECTION_TIMED_OUT），OAuth 登录页加载完全不受 App 代理配置保护；当时只有 token 交换（OkHttp）走应用代理。当时的结论是「面向墙内用户的登录方案必须把系统代理写进前置条件，或做二维码等不依赖 TV 出站的替代路径」。**2026-11 已修**：登录对话框改用 androidx.webkit `ProxyController.setProxyOverride` 给进程内 WebView 装上同一份「出站代理」（回环回调 bypass 直连），见下文「Bangumi OAuth WebView 走应用出站代理（patch）」小节；原文保留，用于追溯当时为何不敢在 WebView 内登录
- **bgm 验证码是自动化天敌**：可疑 IP（代理出口）下几乎必弹验证码，自动化连错 4 次后停手（锁号风险）；TV 端遥控器输验证码同样痛苦。验证码环节建议只做人走查，不进自动化
- **Composed-path divergence（沿用 v2.16 条目）**：本次同样先 unit-test 后真机，设备行为与单测一致，未复现发散

### Bangumi OAuth WebView 走应用出站代理（patch）

背景：v2.18 的 New findings 记过「WebView 不走应用代理，只认系统全局代理」——墙内盒子没有系统代理时连授权页都打不开。本次让 OAuth 登录对话框的内置 WebView 复用 App 自己的「出站代理」，登录页与 token 交换现在走同一条代理链路。

实现要点（`ui-tv/.../settings/BangumiOAuthWebViewProxy.kt`、`AddSourceScreen.kt` 的 `BangumiOAuthDialog`）：

- `androidx.webkit` 的 `ProxyController.setProxyOverride` 做进程级 WebView 代理 override；只有当 `WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)` 为 true 才安装，否则直连 + 对话框黄色提示（建议改用外部浏览器或升级 Android System WebView）
- 代理规则由 `BangumiHttpProxyConfig.toBangumiOAuthWebViewProxyRule()` 映射成 `http://host:port`，并 bypass `localhost` / `127.0.0.1`，保证回环回调 `http://127.0.0.1:13712/callback` 不被代理；代理关闭、host 空白、端口越界（1..65535 之外）→ 不产生规则 = 走直连（与旧版行为一致）
- 配置来源与 token 交换 / Bangumi 抓取 / Archive 下载 / RSS 完全同源：`CloudDriveAutomationConfig.toBangumiHttpProxyConfig()`（即设置里的 `rssProxy*` 字段）；OAuth coordinator 在 `exchangeCode`/`refresh` 前也会 `oauthClient.configureProxy(proxyConfig())`
- 对话框销毁时 `clearProxyOverride` 还原直连；`apply` 生效回调里若对话框已释放（`released` 已置位）则执行 `clear` 而不是 `loadUrl`，覆盖「override 异步生效前对话框已关闭」的竞态（否则进程级 override 会残留到后续 WebView）
- 新增依赖 `androidx.webkit:webkit:1.14.0`（`gradle/libs.versions.toml` 的 `webkit` + `androidx-webkit` alias，`ui-tv` 实现依赖）：该 AAR 元数据要求 `minCompileSdk=34`、`minAndroidGradlePluginVersion=8.1.1`；本仓库 `ui-tv` 是 compileSdk 35 / AGP 8.6.0，满足要求，不需要动 SDK 或插件版本（compileSdk 低于 34 或 AGP 低于 8.1.1 的模块会在依赖解析阶段直接失败）
- 新增 i18n：`settings_metadata_bangumi_oauth_proxy_active`（`%1$s` = `host:port`）/ `settings_metadata_bangumi_oauth_proxy_unsupported`，values / values-en / values-zh-rTW / values-zh-rHK 四地对齐

Own checks：

- 单测 `BangumiOAuthWebViewProxyTest` 代理 rule 映射 7 例：代理关闭 → 无规则；host 空白（空串 / 纯空格）→ 无规则；端口 0 / 65536 → 无规则；启用 → `http://host:port` + `displayAddress` + bypass = `localhost`,`127.0.0.1`；host 首尾空白被 trim；边界端口 1 / 65535 接受
- 代理关闭/未配置时零行为变化：`proxyRule == null` 时对话框直接 `loadUrl(authorizeUrl)`，不调 `setProxyOverride` / `clearProxyOverride`，也不显示代理提示条（推荐的对照基线：先关代理走一遍登录，再开代理走一遍；前提是系统全局代理已清空并重启设备，否则系统代理会掩盖应用代理缺失——见 New failure class）
- 不支持分支：`PROXY_OVERRIDE` 不支持的设备直连加载 + 黄色「当前系统 WebView 不支持应用内代理…」提示；`setProxyOverride` 抛 `UnsupportedOperationException` / `IllegalStateException` 时 `apply` 返回 false 但回调仍被调用一次（同步），不卡住页面加载
- 销毁竞态：代理 override 生效回调晚于对话框销毁时，回调执行 `clear(mainExecutor)` 而不是 `loadUrl`；重开对话框应重新安装代理、关闭后进程内不残留（真机侧按「开代理登录 → 取消 → 再打开任意 WebView 页面」观察）
- [真机] Android 13 / SDK 33，System WebView 109.0.5414.123（被测 APK = 本次改动的本地 debug 构建，versionName 2.18.0 / versionCode 1，OAuth client id/secret 为本地占位值、真值只在 CI）——已验证：
  - 干净基线（应用代理关）：先 `settings delete global global_http_proxy_host global_http_proxy_port` 清掉系统代理并**重启设备**，再清空 WebView 数据 → 打开 Bangumi 登录对话框，WebView 显示「网页无法打开 / net::ERR_CONNECTION_CLOSED」，本地自建日志代理（18899）**零设备 CONNECT 记录** → 确为直连
  - 开应用代理（实验组）：系统代理仍为空，应用出站代理设为一个局域网内可达的 HTTP 代理（`192.168.x.x:7890`）→ 对话框顶部出现绿色状态行「授权页通过代理 192.168.x.x:7890 加载。」，WebView 完整加载 Bangumi 登录页（「登录至 Bangumi / Email / 密码 / 立即注册」），截图存证；状态行出现即证明走的是 `apply` 分支（`PROXY_OVERRIDE` 受支持），而不是不支持分支
  - 路由证据：应用出站代理改设本地自建日志代理（`192.168.x.x:18899`），其日志记录到设备 IP 发起的 `CONNECT bgm.tv:443 HTTP/1.1` → override 确实作用于 WebView 进程流量，而不是系统代理的副作用
  - 验证入口：设置 → 元数据 → 使用 Bangumi 登录；验证脚本与截图仅本地留存（不入库）
- [真机] 未验证（不要当成已验证）：真实 client id/secret 的完整 OAuth 授权回调（回环 `http://127.0.0.1:13712/callback`）+ code 换 token 闭环 —— 本地 debug 构建是占位 client id/secret，换 token 必然失败；该链路 v2.18 真机已验证且本次未改动，建议用 CI / 发版构建（真值）再走查一次
- full `./gradlew assembleDebug test lint`（构建与测试全绿）

Cross-checks（同一配置源被多处消费，改代理语义时都要过一遍）：

- 代理配置同源：TV「出站代理」保存（`SettingsViewModel.saveProxyConfig` → `CloudDriveAutomationConfig.rssProxy*`）后，WebView（本次）、token 交换（`BangumiOAuthCoordinator` → `oauthClient.configureProxy`）、Bangumi 抓取（`BangumiScraper.configureProxy`）、Archive 下载/调度（`bangumiArchiveStore.configureProxy`）、RSS 都读同一份配置——不同端不应出现两套代理状态
- 手动贴 Token 链路原样保留：不经过 WebView / proxy override，coordinator 只读写同一套 SecurePreferences 键，语义不变
- 既有 OAuth / 设置单测仍需绿：`BangumiOAuthClientTest`、`BangumiOAuthCoordinatorTest`、`SettingsViewModelTokenTest`（若构造器新增依赖需补 mock stub）
- WebAPI / WebUI 配置面不变：`GET/PUT /api/proxy`（`NetworkProxyDto` ↔ `rssProxy*`，WebUI 出站代理卡片）仍读写同一配置；OAuth 流程本身仍是 TV-only（surface-specific，见 parity 表），本次只同步「代理说明里包含 Bangumi 登录页」这层文案
- 新增两个 string key 的 lint `MissingTranslation` 通过（四地 values 对齐）；WebUI 说明文案改动只影响 WebUI

New failure class (section 1 candidate)：

- **进程级全局副作用** —— `ProxyController.setProxyOverride` 影响整个进程的 WebView，而不是某个实例：忘记 clear、或 clear 与异步 apply 的先后顺序错了，会让之后所有 WebView 静默走代理（页面能打开但行为与用户预期不符，且没有日志）。检查：任何安装进程级设置的代码必须有唯一还原路径 + 「异步生效晚于释放」的竞态守卫；验证按「开 → 关 → 再开别的 WebView 页面」的顺序走，不能只看一次成功加载

- **系统全局代理掩盖应用代理缺失** —— 设备上只要有 `global_http_proxy_host/port`（真机实测原本配置了指向局域网内的 HTTP 代理），WebView 即使没装应用代理也能经系统代理加载授权页，「应用代理关闭」的对照组因此被误判成「直连可用 / 功能没坏」；更坑的是删掉 settings 后**已启动的应用进程可能仍沿用旧代理**，必须重启设备才拿到干净基线。检查：真机 A/B 前先 `settings get global global_http_proxy_host` / `global_http_proxy_port` 确认为 `null`（非空则 `settings delete global` 后重启），并在「系统代理为空 + 应用代理关」下同时确认对照组失败现象（如 `net::ERR_CONNECTION_CLOSED`）**与代理侧零流量**，基线才算成立

### RSS 扫描卡死修复：离线 archive 按查询全量解析 + URL 噪音系列名（patch）

Own checks（HK1 真机证据 + 单测）：

- [真机] ANi RSS 全量扫描冻在 55 文件/黑色五葉草约 15 分钟，取消近 10 分钟才生效；线程 CPU 时间静止（IO 阻塞非死循环）；结束后 anime/episode/index_entry 全 0 行
- [真机] 设备 `MiruLog` 埋点钉死：`bangumi.archive.search` 单次耗时 **704993ms**（11.7 分钟），query 仅 6 字符（`A1%80%`）；986MB `subject.jsonlines` 存在（当日 13:47 下载），前一日无 archive 时同款扫描 105 秒跑完
- 根因一定位就改小：自动扫描 enrichment 传 `includeArchive = false`（扫描恒有网，archive 只留给手动搜索）；archive 本体改为流式单遍 + 有界 top-k + 每 4096 行 `ensureActive`（取消立刻生效）；分类器对 URL 路径只用文件名做 PATH 证据、跳过 host/date/百分号段
- 单测：`searchAnime skips archive when includeArchive is false`（archive 有完美命中也被跳过，只走在线）；`search honours coroutine cancellation`（100 万行文件 200ms 取消必抛）；分类器 `remote URL path does not outvote filename title` + `encoded path segment is not treated as show context`；扫描单测断言 enrichment 全传 `false`
- 现有 archive 排序/匹配单测全过（流式 top-k 与全排序语义一致；季节降权只降不升，top-k 内重排等价）

Cross-checks：

- 手动搜索（`searchManualAnime`/`searchPreferredWith` 聚合）仍走 archive + 在线双路，行为不变；手动搜索 ViewModel 自带 35s/90s `withTimeout`，现在因 archive 循环可协作取消而真正有效
- `AniListScraper` 等其他 `MetadataScraper` 实现同步加参（忽略该标志，无行为变化）；单测 fake 全量更新
- WebDAV/SMB 本地语义路径不受分类器改动影响（machinery 过滤只认 scheme/host/日期/百分号段；`Season N`/第 x 季等季节模式原样保留）
- full `./gradlew assembleDebug test lint` green

New failure class (section 1 candidate)：

- **Offline-index-at-query-time** —— 离线 archive/索引文件在每次查询时全量解析 + 全排序，单测里几行 fixture 毫秒级全过，真机上 1GB 文件把 50MB 堆的 TV 盒子拖进 10 分钟 GC 泥潭。检查：任何“加载本地大文件再查询”的路径，必须验证真实量级文件在目标设备上的单次耗时；查询必须是流式 + 有界内存 + 可取消；耗时型预处理只做一次（构建期/下载期），绝不在查询热路径上

### Exo 音频平衡（响度 AGC）

Own checks（HK1 真机证据 + 单测）：

- [真机] 冷启动无崩溃；test_local_path + test_scan_after_add 建库（AudioTest 1 文件）；详情页播完回详情且标“已看”（进度记录正常）
- [真机] 设置 → 播放 → 音频平衡四档（关/低/中/高）渲染正常，默认关；切中/高档即时落盘 `player_audio_balance_level`，分档文案正确
- [真机] TV→WebAPI：`GET /api/settings/playback` 返回 `audioBalanceLevel=medium`；WebAPI→TV：`PUT` 高/低档后 prefs 与 TV 面板一致
- [真机] Exo 播放 AudioTest（balance=高/中/低）：position 正常推进，无 error；播放中 `PUT low` 热更新后继续播到 EOF，无 error；全程 logcat 无 `AndroidRuntime:E` / `Player error` / `Fatal signal`
- [真机] IJK 后端播同片无崩溃（功能按设计不生效）；MPV 内嵌在该盒子因 OpenGL 版本过旧起不来 VO（pre-existing 环境问题，与本 PR 无关），进程存活无崩溃
- [真机] 外挂 ASS 字幕渲染正常（`EXTERNAL ASS TRACK 1` 可见），`MiruLibass: Resolved libass API from packaged libmpv.so`，`Skipped malformed ASS` = 0
- 单测：`LoudnessBalanceProcessorTest`（静音/quiet boost/峰值限制/档位切换）、`PlaybackPreferencesManagerTest`、`MusicSrcBypassPipelineTest`（新处理器链路组合回归）、`WebControlSettingsRouteTest` 全过
- CI 修灯：补 `values-zh-rTW` / `values-zh-rHK` 10 条翻译（lint MissingTranslation），`SettingsViewModelTokenTest` 补 `audioBalanceLevel` mock stub（构造器新增读取导致严格 mock 抛 MockKException）

Cross-checks：

- 字幕/libass 单 `libc++_shared.so` 路径未动（`MiruLibass` 日志确认）；DSP/音乐 SRC/进度/媒体会话等既有行为无改动（本 PR 只在 `DspRenderersFactory` 追加一个 Exo PCM 处理器 + 设置面字段）
- IJK/MPV 不接入平衡（设置文案已说明）；WebUI 播放表单新增档位选择，浏览器侧未实测（本机无浏览器环境），TV 与 WebAPI 双向已验证

Not device-verified：

- 长片（>10 分钟）连续播放下的响度曲线主观听感 —— 手头 fixture 最长 2 分钟；算法分支由单测覆盖，真机只验证链路不断、无崩溃、无可闻爆音
- WebUI 浏览器端点选（无浏览器环境；TV/WebAPI 双向 parity 已覆盖同一 DTO）

### Bangumi 网页控制台账号登录

网页控制台「元数据」可以直接填 Bangumi 邮箱、密码和验证码。电视端 WebView 登录仍保留。密码只出现在发往 Bangumi 的那一次表单里，不写入凭据、不放进接口响应。

Own checks：

- 单测 `BangumiPasswordLoginClientTest`：登录页 formhash、验证码图、验证码错误重试、锁号文案、已授权应用直接 302 回环、连不上 Bangumi 的固定文案。失败文案不包含密码
- 单测 `BangumiWebConsoleLoginTest`：验证码 challenge、提交后走现有 coordinator 换 token、验证码错误可重试、空字段在出网前拒绝、未配置 client、取消/超过 10 分钟要重新取验证码、退出清 token
- 路由单测：`POST /api/metadata/bangumi-login` 响应体不包含密码
- 浏览器：元数据页能打开账号表单、验证码图可点刷新、错误验证码留在表单里、成功后收起表单并显示有效期；手动粘贴 token 仍在同一张卡片

Cross-checks：

- 手动粘贴 / 清除 Bangumi token、TMDB token、同步全部进度的接口不变
- TV 设置里的 WebView 登录仍调用同一个 `BangumiOAuthCoordinator`；网页 `start` 会替换尚未完成的那一次授权
- 出站代理仍是 `rssProxy*`，网页登录的 OkHttp 在取验证码和提交前套用同一份配置

Not device-verified：

- HK1 上用真实 Bangumi 账号走完验证码并看到收藏同步。本环境没有盒子，也没有发版用的 client id/secret。单测用 MockWebServer 固定了 Bangumi 登录页和授权页的 HTML 结构；线上页面改版后要再对一次真实验证码

### 新番时间表（时间表服务接入 + 设置数据源）(2026-11-20)

Own checks（HK1 真机，debug APK，2026-11-20）：

- [真机] 媒体库顶栏「时间表」→ 新番时间表页：loading → 内容（2026-fall · 2026-10-01 至 2026-12-31；更新于 11-20 01:23；设备时区 Asia/Shanghai；媒体库匹配 0/10）
- [真机] 周一 … 周日分组、组内按本地时间升序；JST→本地换算正确（日本时间 周一 19:00 → 周一 18:00；日本时间 周六 00:30 → 周五 23:30 且带「前日」标记）；周五分组显示「今天」chip，空分组显示「本日无新番」
- [真机] 刷新重拉网络（清缓存后首次进入无「缓存」角标；再次进入显示「缓存」角标，证明磁盘缓存 TTL 内直接复用）
- [真机] 设置 →「新番时间表」：菜单摘要「已配置」；面板显示服务地址、保存地址/打开时间表/清除地址；按保存显示「时间表地址已保存。」
- [真机] 未配置态清空设置后显示「尚未配置时间表服务 / 去设置」；配置不可达地址且无缓存时显示「时间表获取失败 / 网络不可用，请检查网络后重试。/ 重试」
- [真机] 设置页打开无崩溃（曾因 VerifyError 崩溃，修复后复测）；全流程 logcat 无 AndroidRuntime:E / FATAL
- 单测：JSON fixture 解析 + 未知字段兼容、JST→本地（跨日前后、DST、weekday+time 优先于不可信 airDate）、7 天分组与本地时间排序、URL 校验/归一化/非法 scheme、内存+磁盘缓存 TTL/强制刷新/失败回退 stale/404 清缓存、设置保存校验、Bangumi subject id 匹配、Settings section 文案、WebAPI 路由 GET/PUT 正常/非法/清除

Cross-checks：

- 设置三端一致：TV 设置「新番时间表」、WebAPI `GET/PUT /api/settings/schedule`、WebUI「新番时间表」视图读写同一个 SharedPreferences 键；API/WebUI 单测只使用 `https://example.com`，真实服务地址不入库
- 既有设置面板（媒体源/播放/元数据/代理等）与设置页返回/焦点导航不受新增 section 影响
- 媒体库顶栏既有搜索/扫描/设置按钮焦点顺序保持（时间表按钮在扫描左侧，UP→搜索→RIGHT 逐项可达）
- `./gradlew assembleDebug`、相关模块单测、`./gradlew lint` 全绿

Not device-verified：

- 匹配本地媒体库 → 进详情：HK1 现有媒体库只有 AudioTest（无 Bangumi ID），时间表 10 条全部「未在媒体库」；匹配逻辑与 fixture 由单测覆盖，详情路由复用既有 ANIME_DETAIL 路径
- 404「暂无播出数据」空态：线上服务当前有数据，真机无法复现；由 `ScheduleRepositoryTest` 的 404 用例覆盖
- 跨日「次日」标记：设备时区 Asia/Shanghai 只会出现「前日」；「次日」由 UTC+12 单测覆盖

New findings（section 1 候选 failure class）：

- **超大 Composable 追加捕获值 → D8 VerifyError（构建/单测全绿，真机进页面即崩）**：往 5.6k 行的 `AddSourceScreen` 主组合 lambda 里再加几个 `collectAsStateWithLifecycle` State/草稿后，debug（debuggable + R8 不优化）DEX 校验在进入设置页时报 `java.lang.VerifyError: Verifier rejected class ...AddSourceScreenKt$AddSourceScreen$12$1`；把新状态收进独立子组合（`ScheduleSourcePanel` 自行 collect/持有草稿）后恢复。检查：改超大型 Compose 函数时数一下主 lambda 新增捕获值，状态与 UI 尽量下沉到子 composable，并真机实际打开该页面。
- **上游 airDate 与 weekday 自相矛盾**：时间表服务实测返回的 `airDate` 与 `weekday` 不一致（如 airDate 是周一而 weekday=周五），按 airDate 做时区锚定会把周五的番显示成周一；契约以 weekday+time 为权威，客户端换算只信这两个字段，单测 `inconsistent airDate does not override the weekday` 固化。

### 字幕图层与播放菜单重绘

Own checks：

- 单测 `SubtitleSurfaceLayerTest`：有 libass 时字幕 Surface 在窗口之上；清屏发现不透明缓冲时降回 media overlay；同一尺寸只清一次
- 单测 `EmbeddedMpvSessionOptionsTest`：内嵌 mpv 打开 `sub-visibility=yes` 与 `blend-subtitles=yes`，字幕画进送显帧而不是单独 OSD 层
- 宿主测试 `miruplay_ass_compositor_test`：BGRA 窗把红色写在红色通道，既有透明清除 / 脏矩形用例仍过
- 播放菜单：进度只在时间轴子组合里 collect，画面/速度/字幕/音轨菜单不跟着 500ms 进度重绘；焦点缩放走 graphicsLayer，不触发布局
- 主界面海报墙和每部作品的剧集列表只组合视口内的行；海报解码边长不超过 640；扫描进度不再带动整份海报墙重组

Cross-checks：

- Exo / IJK 仍共用 `LibassSubtitleSurfaceView`；没有 libass 时不把空 Surface 抬到窗口上
- 进度轮询仍更新时间轴；轨道列表在控制条出现时立即刷新，之后每 2 秒一次
- Media3 `SubtitleView` 仍保留，给不走 libass 的文本/位图字幕

Not device-verified：

- HK1 上三种引擎的字幕是否真正压过视频平面，以及菜单焦点是否不再卡顿。本环境没有盒子，也没有可播放的片源。

#### 2026-11-22 补丁：时间表新 API 的 nullable time / timeKnown / disputed（修复误报「网络不可用」）

- 现象：线上 2.19.0 打开时间表，OkHttp 实际收到 HTTP 200（69645-byte body），UI 却显示「网络不可用，正在显示上次缓存的数据」，数据停留在上次缓存。
- 根因：新 API 对「无具体时间」的行返回 `time: null` + `timeKnown: false`（并新增 `disputed`）；旧模型 `time: String` 非空 → kotlinx.serialization 整包解析失败 → 归类 `InvalidData`；repository 回退 stale 缓存时文案固定写「网络不可用」，把 API 兼容性问题误导成网络问题。
- 修复：`time: String?` / `timeKnown: Boolean = true` / `disputed: Boolean = false`，Json 加 `coerceInputValues=true`；time 为空或 timeKnown=false 的行按周几分组并显示「时间未知」（已知时间在前、未知在后），disputed 显示「时间有争议」；stale banner 按真实失败原因出文案（网络/超时/数据格式/HTTP），解析失败不再声称网络不可用；粘贴完整 `/api/schedule/latest` 自动去后缀（与 Windows 对齐）。
- [真机] HK1 2.19.0：清缓存后打开时间表，logcat `GET .../api/schedule/latest` → `200 (1293ms, 69645-byte body)`；UI 显示 `2026-fall · 2026-09-21 至 2026-12-31`、周一 11 条、`媒体库匹配 0/83`、「时间未知」行与「时间有争议」标记均可见；无「网络不可用」/「数据格式无法识别」文案，无 AndroidRuntime:E。证据：`artifacts/miruplay-airradar/androidtv-08-time-unknown-fix.png`、`androidtv-09-time-unknown-row.png`、`androidtv-08-logcat-redacted.txt`。
- [真机] 设置地址改写为完整 `.../api/schedule/latest` 后仍只请求一次正确路径并 200（自动去后缀）；恢复 base 地址后再次 200，两次均正常解析。
- 单测：null time/timeKnown/disputed 解析、默认值字段显式 null 的 coerce、时间未知分组与排序、stale banner 文案区分（解析失败不得含「网络」）、完整接口地址去后缀、client nullable payload 解析、repository 解析失败回退 stale 且 `error=InvalidData`。

### TV 首页番剧级「继续追番」（v2.20）

Own checks：

- `LibraryEpisodeResolverTest`（19 个通过，其中 7 个新增/更新）：最近在追未完成 → 续本集；最近已完成 → 下一个逻辑未完成集；后面都已完成 → 隐藏；每番一张卡、排序与 limit；多版本目标保留完整版本列表；进度读取错误传播。
- `LibraryUiConventionsTest`（4 个通过）及 `:ui-tv:testDebugUnitTest`（37 suites / 134 tests，0 failures/errors）：新文案、续播行和版本选择路径。
- `:app:assembleDebug --offline` 通过；版本按线上最新稳定版 `v2.19.822` 升到 `2.20.0`（新增用户可见工作流，minor 级）。
- 全量门禁 `./gradlew test lint --console=plain`：`BUILD SUCCESSFUL`，退出码 0；全模块单测结果 0 failures / 0 errors（3 skipped）。Lint 仍有既有 warning（Compose 自定义 lint 注册表 API 版本等），无 error；首次离线 lint 因未缓存的 androidTest 依赖失败，联网补齐依赖后通过。
- [真机] HK1 RBOX K8（Android 13）安装 2.20.0 debug：用临时演示数据库仅保留「第 5 集已看完」一条进度，冷启动首页只出现一张「继续追番」卡，副标题为第 6 集，没有旧按单集续播行。
- [真机] 点击该卡弹出「第 6 集 · 选择播放版本」，有两个版本；手动选第二版本后进入 Exo 真实 WebDAV 播放，logcat 见 `Video first frame rendered`，播放器标题显示第 6 集并渲染画面与内嵌字幕。
- 录制后已还原设备原始数据库，设备 DB sha256 与录制前备份一致；演示库/截图/视频均未提交。

Cross-checks：

- WebControl 的 `continueWatching` 仍由 `loadContinueWatchingEpisodes…` 按单集返回，不经过新番剧投影。
- 正常播放器自动下一集未改：仍走 `NextPlaybackSourceResolver`，自动版本策略仍由 `PlayerViewModel.shouldChooseEpisodeVersion` 决定；没有把续播卡的「手选版本」逻辑带过去。
- 无数据库 schema 或持久化格式改动；旧进度仍用原 `ProgressRepository` 读取。

Not device-verified / known limitations：

- 本次真机只走多版本目标的手选分支；单版本直接播走代码分支与单测，未单独在 HK1 点击验证。
- 正常播放器自动下一集与 WebControl 按单集续播只做了代码交叉检查，本轮没有在设备上触发；录屏无音轨，未核验声音；未逐条断言所有 logcat 均无既有警告。
- 原 HK1 数据库含多条孤儿/测试进度时首次投影约 75 秒（`getAllProgress` 后逐条解析）；仅保留一条有效进度的演示库加载正常。该历史数据放大问题本 PR 未修复，后续可先按番聚合或过滤孤儿记录再解析。
