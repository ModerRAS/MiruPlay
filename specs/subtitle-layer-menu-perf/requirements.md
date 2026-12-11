# 需求文档

## 介绍

Exo 和 IJK 的播放不能为了把字幕抬到视频平面之上而离开硬件视频平面。全屏 on-top 字幕层会把这两个引擎的帧率打到个位数。

## 需求

### 需求 1 - 字幕压过视频

**用户故事：** 作为看电视的人，我希望外挂或内嵌 ASS 字幕出现在画面上，而不是被视频平面盖住。

#### 验收标准

1. When Exo 或 IJK 创建字幕 Surface，the MiruPlay shall 把这块 Surface 留在 media overlay，不用 `setZOrderOnTop`，以免视频离开硬件平面。
2. While 这块 Surface 的缓冲是不透明格式，when 清屏发现无法得到透明缓冲，the MiruPlay shall 不改 z-order。
3. When 字幕 Surface 的宽高没有变化，the MiruPlay shall 不清整块缓冲。
4. When 窗口缓冲是 RGBA 或 BGRA，the MiruPlay shall 按对应通道混合字幕；连续三次格式不可用后停止再锁这块 Surface。
5. When 使用 Exo 或 IJK 播放，the MiruPlay shall 不因为字幕层离开硬件视频平面。内嵌 mpv 不在这次改动里。

### 需求 2 - 播放菜单不跟进度一起重绘

**用户故事：** 作为用遥控器操作播放菜单的人，我希望画面、速度、字幕和音轨菜单在移动焦点时保持顺畅。

#### 验收标准

1. While 播放控制条可见，when 播放进度每 500 毫秒更新，the MiruPlay shall 只重绘时间轴，不重绘画面、速度、字幕和音轨菜单。
2. When 焦点在播放按钮上变化，the MiruPlay shall 用绘制缩放，不因此重新布局。
3. While 控制条已经可见，when 用户再次按键只是重置自动隐藏，the MiruPlay shall 不因此重绘整个播放页。
4. While 控制条可见，when 轨道列表没有变化，the MiruPlay shall 至少间隔 2 秒才重新读取轨道。

### 需求 3 - 主界面海报墙和剧集列表

**用户故事：** 作为在主界面选番的人，我希望番剧列表和每部作品的剧集列表移动焦点时保持顺畅。

#### 验收标准

1. When 资料库里的番剧数量超过一屏，the MiruPlay shall 只组合当前视口附近的海报，而不是一次排完所有海报。
2. When 焦点在海报或剧集行上移动，the MiruPlay shall 不因此重新测量整页。
3. While 资料库正在扫描，when 扫描进度更新，the MiruPlay shall 只刷新进度条，不重组已经显示的海报墙。
4. When 打开一部作品，the MiruPlay shall 只组合视口内的剧集行。
