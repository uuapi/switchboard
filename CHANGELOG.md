# Changelog

本文件遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 格式。

## [v0.7.1] — 整合 Emoji 短码

### 新增
- **Emoji 短码**（移植自 [htryban/gboard-emoji-shortcodes](https://github.com/htryban/gboard-emoji-shortcodes)，MIT）：
  输入 `:sm` 在键盘上方弹出 emoji 候选条，回车取第一个；`:tada:` 这类闭合短码直接替换。
  - 只 hook Gboard 服务类 `com.android.inputmethod.latin.LatinIME` 的**公开**输入法回调
    （`onUpdateSelection` / `onComputeInsets` / `onStartInputView`）与本进程的
    `InputConnection`，**零 Gboard 混淆依赖**，升级不易失效
  - 自带 1980 条短码表（`assets/emoji.tsv`，38 KB）；排序：完全同名 → 前缀 → 词内前缀 →
    多词按序 → 多词乱序 → 子串，同分按使用频次
  - 密码框 / 数字框自动跳过；候选项带"emoji + 短码"标签，点击或回车插入并补空格

### 变更
- 设置项 38 → 39（新增「Emoji 短码」开关，默认关）
- 文案 5 语言各 118 → 120 条
- 单测 27 → 35（新增 `EmojiIndexTest`：排序与多词匹配规则）
- 版本号 0.7.0(16) → 0.7.1(17)，`module.prop` 与 `update.json` 同步

## [v0.7.0] — 移除九键标点链路、用户词表与写作后端选项

三项在"大多数 Gboard 版本 / 大多数用户"前提下收益不足的功能。

### 移除
- **九键半角标点整条链路**（`PunctuationHook` / `KeyboardStateTracker` / `ImeState` /
  `MathSymbols` / `KeyLabelHooks`，约 600 行）：依赖 `Keyboard#cF`、`#cz`、`#F` 与 `aekp.q`
  四个 18.5.4 专有混淆名，16.6.3 与 17.8.3-beta 实测全缺 → 对绝大多数用户是死代码
- **用户词表导入**（`user_glossary` 设置项 + 溢出菜单「导入用户词表」+ 文件选择器 +
  `Glossary.loadGlossary` 的 userTsv 通道）：手动导入 TSV 门槛高，内置 393 行领域词表仍保留
- **写作工具 V2**（11 条 flag 组 + 开关）与 **AI 推理后端三选**：后端固定为 Astrea（原默认），
  端侧证明 / 混合推理保持关闭
- `Item.Choice` 设置类型及其渲染/导入分支（已无使用方）

### 变更
- 设置项 42 → 38（开关 33 → 31）；Flag 预设 18 组 324 条 → **17 组 313 条**
- 文案 5 语言各 131 → 118 条
- `compat-test/scan.py` 锚点精简到 6 条（移除九键标点与 emoji 提亮相关），`compat-report.json` 同步
- 单测：`PunctuationAndSafetyTest` → `ClipboardSafetyTest`（只保留敏感信息规则）
- 版本号 0.6.2(15) → 0.7.0(16)，`module.prop` 与 `update.json` 同步

## [v0.6.2] — 精简：只留大多数场景真能用上的功能

按"大多数 Gboard 版本上都真能生效"的标准做减法。

### 移除
- **候选 emoji 提亮**（`EmojiAlphaHook`）：目标类 `AutoCenterScaleTextView` 在 16.6.3 /
  17.8.3-beta 两版扫描中都不存在，默认开启却全程空转
- **灵活 emoji 联想**（双拼附属功能）：62 条硬编码拼音→emoji 词库，只在「双拼 + 拼音激活」
  时弹出浮动条，与 Gboard 候选栏抢位，覆盖面极小（`ShuangpinHook` −99 行）
- **TFLite 引擎 / 行内联想** 两个实验 flag 组（各 2 条）及其开关

### 变更
- **九键半角标点改为默认关**：依赖 `Keyboard#cF` / `#cz` 两个 18.5.4 专有混淆名，
  实测两版均缺失；代码保留（18.5.x 用户可手动开），README 标注版本限制
- 设置项 46 → 42（开关 37 → 33）；Flag 预设 20 组 328 条 → **18 组 324 条**
- 文案 5 语言各 139 → 131 条
- 版本号 0.6.1(14) → 0.6.2(15)，`module.prop` 与 `update.json` 同步

## [v0.6.1] — 清理死代码与失效配置

### 移除
- **死代码**：`Config` 里 12 个无人调用的 flag 组 getter 与 `long()` 访问器；
  `Glossary` 的 `has` / `size` / `loadedVia` / `wasComposed` / `detectPrimary` /
  `clearTransCache` 及配套的 `PRONOUNS` / `WEAK_HEAD` / `composed` 私有成员（−43 行）；
  `GlossHook` 的 `isFirstCandidate` / `clearGloss`（−21 行）
- **死字符串**：`sec_diagnostics`、`act_copied`（5 语言同步）

### 修复
- **App 侧镜像回退从未接线**：`daemonHasData()` 定义了却没人调用，`remoteOrDefault()`
  只看 `prefs.contains()`——而 Vector 对未设置键也返回 true，设备重启后 UI 会显示默认值
  而不是上次配置。现在按 `pref_sync_time` 判断，真正回退到 App 侧镜像。
- **`inline` 预设组不可达**：JSON 组键 `inline` 拼出的是 `flag_inline`，设置页写的却是
  `flag_inline_suggestions`；组键改为 `inline_suggestions`，既有开关生效（+2 条 flag）。
- **`flag_writing_tools_v2` 默认值不一致**：设置页默认显示「开」，hook 侧默认却是关；
  统一为关（与「默认值保守」原则一致）。
- 去掉 `enable_writing_tools_cooperative_mode` 在 `grammar` / `writing_core` 两组的重复。
- `GlossHook` 的 `dispatchDraw` 里 `as Canvas` 强转改为安全转换。

### 整理
- 「其他」分区唯一项「用户词表」并入「译词」分区，设置分区 8 → 7

### 工程
- `isShrinkResources = true`（配合 R8 继续瘦身）
- `kotlinOptions.jvmTarget` 弃用 DSL → `kotlin.compilerOptions`，并显式声明
  `-Xannotation-default-target=param-property`，消除 7 条构建警告
- CI：push 不再触发全量构建——PR 只跑单测 + debug，打 `v*` tag 才 release 并发版，
  签名凭据也只在 tag 构建时拉取
- `update.json` 从 v0.4.0 更新到 v0.6.1；`compat-report.json` 清掉扫描器已不再定义的
  `latin_ime` / `latinime_startinput` 锚点
- 新增 `compat-test/check_settings.py`：不编译即可校验「预设组 ↔ 设置开关」映射、跨组重名、
  以及设置页与 hook 侧默认值是否一致（本轮修的三个失配都能被它拦住）

## [v0.6.0] — 整合：Flag 预设扩容 + 禁止自动大写

### 新增
- **Flag 预设扩容**：从 [Gboard Flag Atlas](https://github.com/stupidgiraffe/gboard-flag-atlas)
  （691 条标识符，注释 CC BY 4.0）筛出 142 条并入预设表，16 组 186 条 → **20 组 329 条**：
  - 新组：语音听写 23 · 编辑与工具栏 15 · Emoji 与表情 42 · 预测与纠错 32
  - 并入既有组：AI 与写作 +22、多语言 +8
  - 筛选规则（保守）：仅 `enable_/allow_/use_/show_/always_` 正向布尔项；排除
    数值/字符串参数（`_ms`/`_threshold`/`_mode`/`_languages` 等后缀）、
    `impact=Privacy / permissions` 条目、以及与 `FlagEngine` 剪贴板强制关闭项同名的 flag
- **禁止自动大写**（移植自 [lewisdoesstuff/gboard-nocaps](https://github.com/lewisdoesstuff/gboard-nocaps)，MIT）：
  hook 框架层 `InputConnection`（`commitText` / `replaceText` / `deleteSurroundingText` /
  `setComposingRegion` / `commitCorrection` / `sendKeyEvent`），回读原文后只降 Gboard
  自己添加的大写，用户按 Shift 输入的大写不受影响。需 Android 12+（`getSurroundingText`），
  低版本自动跳过安装。

### 变更
- 设置项 41 → 46（新增 4 个 flag 组开关 + 1 个「禁止自动大写」）
- 版本号 0.5.0(12) → 0.6.0(13)，`module.prop` 同步
- 文案 5 语言各 132 → 142 条，键集仍完全一致

## [v0.5.0] — 精简：移除工具栏 / 灯效 / 工具入口

### 移除
- **键盘工具栏**（`ToolbarHook` / `ToolbarView` / `VaultDb` / `UndoManager`）：
  剪贴板保险库（文本+图片）、粘贴/全选、选择模式、光标导航、撤销（含摇一摇）、
  文本快捷、截图自动入库、Auto Expand 接管，及对应 5 项设置、`FileProvider` 与 `file_paths.xml`。
- **RGB 灯效**（`RgbHook`）：9 种特效、键帽流光（含仅描边）、滑行轨迹、WPM 过热、底光，
  及对应 11 项设置。
- **工具入口**：请求 Gboard 作用域、强停 Gboard、恢复原厂主题（`ThemeInstaller`）、
  注入提示开关（`AppHooks` 的启动 Toast），以及溢出菜单里对应 4 个入口。

### 变更
- 设置项从 58 项减到 41 项（开关 42 → 32），分区从 9 个减到 8 个；
  「其他」分区仅保留用户词表导入。
- 作用域改由用户在 LSPosed 中勾选；改动生效方式改为「划掉 Gboard / 重启设备」。
- 文案 5 语言同步删减（181 → 132 条，键集仍完全一致），模块描述与致谢同步更新。
- 版本号 0.4.4(11) → 0.5.0(12)，`module.prop` 同步（此前停留在 0.4.0/7）。
- 旧配置里的 `toolbar_*` / `shot_*` / `rgb_*` / `startup_toast` 等键升级后被忽略，无需清理。

## [v0.4.4] — 首个真正稳定签名版本

- **更正**：v0.4.3 的 APK 实际仍为 debug 签名（签名凭据下发环节当时未生效），
  无法覆盖安装 v0.4.2 及更早版本。
- 从本版本起，Release APK 由专用发布密钥库（uuapi-signing-center，PKCS12）签名，
  发布页正文附带证书 DN 与指纹可自行核对；覆盖安装从此稳定。

## [v0.4.3] — 签名链路调试版本

⚠️ 本版本 APK 实为 debug 签名，请直接跳过，勿使用。

## [v0.4.2] — 稳定签名（实际未生效，见 v0.4.4 更正）

### 变更
- Release APK 改用专用发布密钥库签名（由 uuapi-signing-center 经 OIDC 下发），
  跨构建签名一致，可正常覆盖安装升级。
- ⚠️ 签名身份切换：从旧版本升级需要先卸载重装一次，之后恢复正常的覆盖安装。

### 修复
- 长语言环境下的文本溢出防护（随上一提交带入正式版）。

## [v0.4.1] — 长语言文本溢出修复

### 修复
- **分区标题**：标题允许折两行并保持字重，条目计数在俄语/德语等
  长分区名下仍然右对齐，不再被挤压换行。
- **分类 FilterChip**：标签单行截断，超长语言下不再把 chip 撑变形。
- **Hero 副标题**：允许折两行，长语言下「强停提示」不再被省略号吞掉。
- **状态徽章行**：极端语言下允许横向滚动，chip 标签单行截断。

已用 ru 语言环境（全套最长文案）在模拟器上验证。

## [v0.4.0] — 多语言 + UI 重设计

### 新增
- **多语言适配**：新增日语 / 俄语 / 西班牙语完整翻译（含全部 179 条文案），
  与既有简体中文 / 英文共 5 种语言；声明 `localeConfig`（Android 13+ 系统级
  per-app 语言设置可用）。
- **UI 重设计（Material 3 现代布局）**：
  - Hero 头部：应用图标 + 名称 + 版本副标题 + **Service/Scope 状态徽章**；
    Export / Import / 译词导入 / 作用域请求 / 强停 / 恢复主题 收进 ⋮ 溢出菜单
  - 设置列表重构为 LazyColumn：**分类 FilterChip 横向过滤**（全部 + 9 个分区，
    带图标）+ 分组圆角卡片（分区图标头 + 项目计数 + 行间细分隔线）+ 圆角胶囊搜索框
  - 各分区配独立图标（SettingsModel Section 增加 icon 字段）
  - 诊断页卡片加 leading 图标
- 依赖：`material-icons-extended`（R8 裁剪后体积影响有限）

### 修复
- 主界面 StatusHeader 被 TopAppBar 遮挡（Scaffold padding 未覆盖），
  状态文本与 Import 按钮文字不可见——重构后随 Hero 布局一并解决。

## [v0.3.3] — 移除 Termux 兼容

### 移除
- **Termux 中文兼容**（gboard-termux-ime 移植）：进出终端自动切换语言、
  终端内 EditorInfo 归一化。设置项 `termux_enabled` 一并移除，
  升级后旧配置中的该键自动忽略。
- compat-test 锚点 `latin_ime` 随之移除（仅服务于 Termux hook）。

### 文档
- README 功能表 / 架构图 / 参考文献同步更新（模块计数 12 → 11）；
  `xposed_desc` 修正为新项目口号。

## [v0.3.2] — 配置持久化兜底

### 修复
- **配置不跨设备重启持久（上游 Vector 2.2 缺陷）**：remote preferences 为内存态，
  daemon 重启（设备重启）丢失全部键，所有开关回默认。探针实验确认无落盘文件。

### 新增
- **本地配置镜像兜底**（App 与 Hook 两侧独立副本）：
  - App 每次 `write` 打 `pref_sync_time` 同步戳并镜像到 App 私有文件；
  - Hook 侧把最近读到的配置镜像到 Gboard 私有目录
    （`files/switchboard_config.cache`）；
  - 两侧均以 `pref_sync_time` 判定 daemon 是否持有数据——丢失时自动回退
    本地镜像，重启后开关/数值原样恢复，用户无感知；用户改任意开关即重新
    覆盖镜像。UI 显示与导出/导入同步使用镜像回退。

## [v0.3.1] — 真机测试修复轮

### 修复
- **剪贴板敏感判定误杀（严重）**：insert 扫描用 `getAsString` 遍历所有列，
  13 位毫秒时间戳列命中"12-19 位纯数字 = 卡号"规则，导致**所有**剪贴板记录
  （含正常文本）被拦截、历史永远为空。现在只检查 String 类型的值。
  （模拟器真机测试发现；已补回归测试）
- **`proceedWith` 单参误用（4 处）**：libxposed API 无 vararg 重载，
  原写法把整个参数数组当作单个参数传入，query 调用报
  `Expected receiver ... but got Object[]`。改为 `proceedWith(thisObject, args)`。
  涉及 ClipboardHook.query、PunctuationHook ×2、InputTypeHook。

## [v0.3.0] — 更名 Switchboard

### 变更
- 项目更名：**MGGA → Switchboard**（「把 Gboard 的每一个开关，都交到你手里」）
  - applicationId / namespace：`com.mgga.gboard` → `com.switchboard.gboard`
  - remote preferences group：`mgga` → `switchboard`（升级后开关需重新调整；
    可先在旧版导出配置 JSON，更新后粘贴导入）
  - 日志 TAG：`MGGA` → `Switchboard`（排查命令 `logcat -s Switchboard`）
  - 保险库数据库 / 覆盖层 tag / 文件路径等内部标识同步迁移

### 修复
- **工具栏注入必然失败**（模拟器真机测试发现）：`ToolbarHook.injectToolbar` 在
  `container.addView(inputView)` 之前未先执行 `frame.removeView(inputView)`，
  抛 `IllegalStateException: The specified child already has a parent`，
  任何 Gboard 版本上工具栏都无法出现（此前被 FeatureHub 的 try/catch 隔离掩盖）。
  修复后注入成功，工具栏 UI 正常可见。

## [v0.2.0] — 现代 UI 与工程化

### 新增
- 设置 App 全量重写为 **Jetpack Compose + Material 3**（动态取色、底部双 Tab：功能开关 / 诊断）
- **诊断页**：LSPosed 服务状态、Gboard 作用域、Gboard 版本、开关概览、logcat 排查指引
- **功能搜索**：70+ 开关实时过滤（标题/描述/键名）
- **配置导出/导入**：JSON 进剪贴板，粘贴即恢复
- **i18n**：全部界面文案资源化（简体中文默认 + English）
- **Flag 预设表外置** `assets/flag_presets.json`（16 组 190+ flag），社区可以数据 PR 更新

### 内部
- libxposed API 102 骨架不变；hook 侧零改动


## [v0.1.0] — 首个公开版本

### 功能（全部独立开关）

- **剪贴板增强**：历史条数 / 保存天数解除限制；敏感信息（OTP / 卡号 / 关键词 / 密码框）不入历史
- **Flag 覆写引擎**：DexKit 动态定位 Phenotype flag 读取器；17 组预设（AI 写作 / Rambler /
  多语言 / Emoji Kitchen / 禁遥测 / 圆角键帽 / 词学习…）+ 自定义 flag JSON
- **AMOLED 纯黑**：深色模式 surface 容器改纯黑
- **候选 emoji 提亮**：候选栏 emoji 100% 不透明
- **密码框完整键盘**：受限输入框显示全键盘（默认关）
- **九键半角标点**：数字页 `，。` → 半角、标点栏 → `+ − × ÷`（输出 + 键面同步）
- **键盘工具栏**：剪贴板保险库（文本+图片）/ 粘贴 / 全选 / 选择模式 / 光标 / 撤销（含摇一摇）/
  文本快捷 / 截图自动入库 / Auto Expand 接管
- **候选词译词**：12 组离线词典（zh↔en/ja/de/fr/es/ru）、构词回退、DP 分词组合、
  用户词表导入、注入横幅 —— 纯离线
- **双拼键帽提示**：6 方案、动态提示、主字母隐藏/字号、分号键、灵活 emoji 联想
- **Termux 兼容**：拼音正常输入 + 进出终端自动切换语言
- **RGB 灯效**：9 特效 / 键帽流光 / 滑行轨迹 / WPM 过热 / 底光 / root 恢复原厂主题

### 工程设施

- `compat-test/`：离线锚点扫描器（字符串池 + class_data 方法/字段级解析），
  已验证 Gboard 16.6.3 与 17.8.3-beta
- 兼容性哨兵 workflow：每周自动拉取新版 Gboard、刷新矩阵、锚点漂移自动开 issue
- JVM 单元测试：词典管线 / 语法修正 / 九键映射 / 敏感文本规则
- GitHub Actions 构建与 tag 自动发版；`update.json` 供 LSPosed 管理器更新检查

### 设计决策

- 100% 本地：不申请 INTERNET 权限，无任何云端引擎依赖；
  语音换源与在线翻译类功能刻意不整合
- libxposed 新 API 102（remote preferences 配置通道，`requestScope` 一键作用域）
