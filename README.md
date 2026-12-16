# 键月（JianYue）

九键输入法：仓·九宫格为主，全离线。

## 安装

1. 安装两个 APK（**都要装**，缺插件打不出仓·九宫格）：
   - [`release/jianyue-app-arm64-debug.apk`](release/jianyue-app-arm64-debug.apk) — 主程序
   - [`release/jianyue-rime-plugin-arm64-debug.apk`](release/jianyue-rime-plugin-arm64-debug.apk) — **中州韵（RIME）插件**
2. 若已安装商店版小企鹅或旧包，先卸载（签名不同，无法覆盖）。
3. 系统设置 → 语言与输入法 → 启用「键月」，并设为当前输入法。

## 中州韵（RIME）插件怎么弄

主程序本身不含完整中州韵引擎，必须另装插件包，再部署本仓库的 `rime/` 配置。

装好两个 APK 后，主程序会按约定自动发现插件，**一般不必再手动「对接」**。建议打开「键月」→ 插件页，确认中州韵为**已加载**；若提示有变更，点一次 **重新加载插件**。

### 1. 手动安装（手机）

1. 把两个 APK 拷到手机后安装。建议：**先装插件** → **再装主程序**（反过来通常也能用）。
2. 系统设置 → 语言与输入法 → 启用「键月」。
3. 打开「键月」→ 插件 → 确认中州韵已加载。

只装主程序、不装插件时：键盘可能只显示 `t` / 无候选，或选不中「中州韵」。

### 2. 用电脑 adb 安装（可选）

```bash
adb install -r release/jianyue-rime-plugin-arm64-debug.apk
adb install -r release/jianyue-app-arm64-debug.apk
```

### 3. 部署雾凇九宫格配置（`rime/`）

装好插件后，还要把本仓库的 `rime/` 放到键月数据目录（`Android/data/<键月>/files/data/rime/`）。

**方式 A — 电脑 adb（推荐）**

```bash
adb push rime/. /sdcard/Android/data/<键月应用目录>/files/data/rime/
```

`<键月应用目录>` 可在系统「应用信息」或文件管理里看到对应应用私有目录名。

**方式 B — 手机手动拷贝**

1. 打开本仓库的 `rime/`（含 `default.yaml`、`t9.schema.yaml`、词库等）。
2. 拷贝到手机：`Android/data/<键月>/files/data/rime/`（部分系统需 MTP 或有权限的文件管理）。
3. 覆盖同名文件；`rime_ice` 相关词库请保留，不要只拷一个 yaml。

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
- **长按数字键**：弹出字母 / 符号条，松手提交。
- **选音栏**：只拼已按过的键（如 `55`→`j/k/l`，`54`→`ji`）。
- **分词 / 重输 / 空格**：分音节、清空未上屏、上屏首选。
- **布局选择 / 中英**：工具栏选仓·九宫格或全键雾凇；中英进入 English。
- **123 · 符号**：数字键盘、符号面板。

## 致谢

- [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android)
- [rime-ice / 雾凇拼音](https://github.com/iDvel/rime-ice)
- 仓输入法九宫格方案思路
