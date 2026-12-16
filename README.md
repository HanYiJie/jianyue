# 键月（JianYue）

九键输入法：仓·九宫格为主，全离线。

## 安装

1. 安装两个 APK（**都要装**，缺插件打不出仓·九宫格）：
   - [`release/jianyue-app-arm64-debug.apk`](release/jianyue-app-arm64-debug.apk) — 主程序
   - [`release/jianyue-rime-plugin-arm64-debug.apk`](release/jianyue-rime-plugin-arm64-debug.apk) — **中州韵（RIME）插件**
2. 若已安装商店版小企鹅或旧包，先卸载（签名/包名不同，无法覆盖）。
3. 系统设置 → 语言与输入法 → 启用「键月」，并设为当前输入法。

## 中州韵（RIME）插件怎么弄

主程序本身不含完整中州韵引擎，必须另装插件包，再部署本仓库的 `rime/` 配置。

| 包 | Debug 包名 | APK |
|----|------------|-----|
| 主程序 | `com.jianyue.ime.debug` | `release/jianyue-app-arm64-debug.apk` |
| RIME 插件 | `org.fcitx.fcitx5.android.plugin.rime.debug` | `release/jianyue-rime-plugin-arm64-debug.apk` |

### 1. 手动安装插件（手机操作）

适合没有电脑 / 不用 adb 的情况：

1. 把下面两个文件拷到手机（微信/网盘/数据线均可）：
   - `jianyue-app-arm64-debug.apk`
   - `jianyue-rime-plugin-arm64-debug.apk`
2. 手机打开「文件管理」→ 点开 APK。
3. 若提示「禁止未知来源」：按系统指引允许该文件管理器或浏览器安装应用，再重试。
4. **先装插件** `jianyue-rime-plugin-arm64-debug.apk` → 再装主程序 `jianyue-app-arm64-debug.apk`（顺序反了一般也能用，但建议插件优先）。
5. 系统设置 → 应用 → 确认能看到插件应用（名称多为「中州韵」/ Rime 相关）与「键月」。
6. 系统设置 → 语言与输入法 → 启用「键月」并设为当前输入法。
7. 打开「键月」应用主页 → 进入插件相关入口，确认中州韵显示为**已加载**；若提示有变更，点 **重新加载插件**。

只装主程序、不装插件时：键盘可能只显示 `t` / 无候选，或选不中「中州韵」。

### 2. 用电脑 adb 安装（可选）

```bash
adb install -r release/jianyue-rime-plugin-arm64-debug.apk
adb install -r release/jianyue-app-arm64-debug.apk
```

### 3. 部署雾凇九宫格配置（`rime/`）

装好插件后，还要把本仓库的 `rime/` 配置放到键月数据目录。

**方式 A — 电脑 adb（推荐）**

```bash
adb push rime/. /sdcard/Android/data/com.jianyue.ime.debug/files/data/rime/
```

**方式 B — 手机手动拷贝**

1. 用电脑或文件管理器打开本仓库的 `rime/` 文件夹（含 `default.yaml`、`t9.schema.yaml`、词库等）。
2. 拷贝到手机路径（需能访问应用数据目录，部分系统要用「电脑连接 / MTP」或有权限的文件管理）：
   - `Android/data/com.jianyue.ime.debug/files/data/rime/`
3. 覆盖同名文件；`rime_ice` 相关词库文件请保留，不要只拷一个 yaml。

部署后：

1. 强制停止键月（或开关一次输入法）。
2. 打开任意输入框 → 调出键盘。
3. 确认引擎为 **中州韵**，方案为 **仓·九宫格**。
4. 若仍无词库：在输入法设置里对中州韵执行一次 **重新部署**（Deploy）。

当前 `rime/default.yaml` 方案列表只保留 `t9`（仓·九宫格）；英文走应用内 26 键，不占 RIME 方案位。

### 4. 自检

| 现象 | 常见原因 |
|------|----------|
| 无候选 / 只出字母 `t` | 未装 RIME 插件，或插件未加载 |
| 有键盘但无拼音词 | `rime/` 未 push，或未 Deploy |
| 方案不是仓·九宫格 | `default.yaml` 未更新，或仍是旧用户配置 |
| 装完仍旧引擎 | 卸载旧版小企鹅后重装两个 APK，再 push |

## 首次配置（摘要）

1. 打开任意输入框，调出键盘。
2. 输入法设置里引擎选 **中州韵**。
3. 方案默认 **仓·九宫格**（九键唯一中文方案）。
4. 按上一节 push 一次 `rime/` 并视情况 Deploy。

## 怎么用

- **九键**：按 `2–9` 打拼音数字码；左侧栏点选音节或标点；切到九键即仓方案。
- **长按数字键**：弹出 `A B C 2 a b c` 单行字母条，松手提交字母。
- **选音栏**：只拼已按过的键（如 `55`→`j/k/l`，`54`→`ji`，不会预支未按键上的韵母）。
- **分词 / 重输 / 空格**：分音节、清空未上屏、上屏首选（长按空格出 `0`）。
- **中 / 英 · 123 · 符号**：切英文 26 键、数字键盘、符号面板。
- **九 / 全**：工具栏切换九键与全键盘（记住偏好）。

## 致谢

- [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android)
- [rime-ice / 雾凇拼音](https://github.com/iDvel/rime-ice)
- 仓输入法九宫格方案思路
