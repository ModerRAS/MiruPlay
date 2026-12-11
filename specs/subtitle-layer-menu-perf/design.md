# 技术方案

## 架构

Exo 与 IJK 共用 `LibassSubtitleSurfaceView`。libass 把字形画进这块 Surface，不经过 Media3 `SubtitleView`。内嵌 mpv 自己合成字幕，不走这块 Surface。

Android TV 的硬件视频平面在应用窗口之上。`setZOrderMediaOverlay` 仍在窗口下面，所以三种引擎里只要字幕画在窗口或 media overlay 上，就会被视频盖住。

## 字幕层

- libass 可用时，字幕 Surface 在创建前调用 `setZOrderOnTop(true)`。像素 alpha 为 0 的地方仍能看到控制条。
- 清屏只在尺寸变化时做一次。清屏返回不透明时，只降层一次，避免 z-order 重建 Surface 形成循环。
- 合成器接受 `WINDOW_FORMAT_RGBA_8888` 和 AHARDWAREBUFFER BGRA（格式 5）。alpha 仍是直通，不改预乘。
- 同一块 Surface 连续三次格式失败后，会话停止再排队渲染，直到绑定了不同的 surface 或尺寸，或开始下一段媒体。
- 内嵌 mpv 增加 `sub-visibility=yes` 与 `blend-subtitles=yes`。不改 `vo=gpu-next`，也不把 `mediacodec-copy` 放到硬解列表前面。

## 播放菜单

- `currentPosition` / `duration` 只在时间轴、信息面板和调试抓帧这三个子组合里 collect。
- 自动隐藏计时器单独 collect `controlsInteractionToken`，父组合不再读取它。
- 焦点缩放用 `graphicsLayer`。
- 控制条从隐藏变为可见时立刻刷新轨道；可见期间每 4 个进度周期（2 秒）刷新一次。

## 主界面列表

资料库和电视剧库原来用 `verticalScroll` 包住全部海报行，每一张海报还用布局 `scale`。焦点动画会重测整页，扫描进度也会让整页重组。

- 海报墙、搜索结果和剧集列表改为 `LazyColumn`，一行 6 张，只保留视口附近的行。
- 精选、继续观看、最近添加仍是横向 `LazyRow`，作为懒列表里的一行。
- 海报和剧集焦点缩放改为 `graphicsLayer`。
- 海报解码长边限制为 640，并按这个尺寸分开缓存。
- 扫描进度只在顶栏组合里 collect。

## 明确不做

- 不把 Exo 的 SRT/VTT/PGS 改道进 libass，Media3 `SubtitleView` 保留。在硬件视频平面压过窗口的盒子上，这类字幕仍可能看不见。
- IJK 内嵌文本轨本来就不解码，这次不补。
- 不把视频改成 TextureView。

## 测试

- 宿主 `g++` 跑合成器测试，覆盖 BGRA 红色通道。
- `SubtitleSurfaceLayerTest`、`EmbeddedMpvSessionOptionsTest`、既有 libass session / overlay / 播放菜单焦点测试。
- NDK 编译 `libmiruplay_libass.so`（arm64）。
- 本环境没有 HK1，不能做 HDMI 真机确认。
