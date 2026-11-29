# WorldBackup

> 一款为 Folia 26.3 打造的高性能**中文世界存档备份插件**，支持 GUI 图形界面与命令行，全配置项可在游戏内调整。

##  核心特性

| 特性 | 说明 |
|------|------|
| Folia 原生支持 | 通过 `ServerBuildInfo` 检测 Folia，使用区域/全局调度器；Paper/Spigot 自动回退到 Bukkit 调度器 |
| 最优压缩 | 流式 Deflater（level 0–9），默认 level 6；对 `.jar/.png/.zip` 等已压缩文件自动跳过去重压缩 |
| 数据安全 | 先写 `.tmp` → 校验 ZIP 完整性 → 原子改名（不支持时自动降级），避免中断产生损坏备份 |
| 路径安全 | 所有路径经 canonical 化边界校验，拒绝 `../`、绝对路径与盘符路径，杜绝路径穿越与 Zip Slip |
| 全图形化配置 | 所有配置均可通过 GUI 调整，无需手动改文件 |
| 自动清理 | 按备份数量与天数保留策略自动清理旧备份 |

## 命令

### 玩家命令 `/backup`（别名：`世界备份`、`wb`、`wbackup`）

| 命令 | 说明 | 权限 |
|------|------|------|
| `/backup` 或 `/backup gui` | 打开备份 GUI 主菜单 | `backup.use` |
| `/backup now` | 立即执行一次备份 | `backup.now` |
| `/backup status` | 查看备份状态（开关、间隔、上次结果、备份数量） | `backup.use` |
| `/backup list` | 列出最近备份（按时间倒序） | `backup.use` |
| `/backup help` | 显示帮助 | `backup.use` |

### 管理命令 `/backupadmin`（别名：`备份管理`、`wba`）

| 命令 | 说明 | 权限 |
|------|------|------|
| `/backupadmin` | 打开管理 GUI 菜单 | `backup.admin` |
| `/backupadmin reload` | 重载配置 | `backup.admin` |
| `/backupadmin on` / `off` | 开启 / 关闭自动备份 | `backup.admin` |
| `/backupadmin clean` | 立即按保留策略清理旧备份 | `backup.admin` |
| `/backupadmin help` | 显示管理帮助 | `backup.admin` |

### 权限节点

| 权限 | 默认 | 说明 |
|------|------|------|
| `backup.use` | op | 使用基础命令与打开 GUI |
| `backup.now` | op | 立即备份 |
| `backup.admin` | op | 管理命令、GUI 内所有设置修改与删除备份 |
| `backup.notify` | op | 接收备份完成广播 |

##  GUI 界面

执行 `/backup` 打开主菜单（6 行箱子界面）：

- **状态栏**：自动备份开关、间隔、上次备份结果与备份数量
- **立即备份**：触发一次备份（需 `backup.now`）
- **设置入口**：日程、备份内容、压缩、存储、保留策略、通知（均需 `backup.admin`）
- **备份列表**：分页浏览，每页 21 个；二次确认后删除（需 `backup.admin`）
- **总开关**：一键开启/关闭自动备份（需 `backup.admin`）

> 操作提示：左键 / 右键通常对应数值 −1 / +1，Shift+点击调整幅度更大；部分输入框点击后需在聊天栏输入（5 分钟内有效，输入 `取消` 或 `cancel` 放弃）。

完整说明见 [使用文档](docs/使用文档.md)。

##  配置项说明

配置文件位置：`plugins/WorldBackup/config.yml`。所有配置项均可通过 GUI 修改，手动修改后执行 `/backupadmin reload` 生效。

### general（总开关）

| 配置项 | 类型 | 默认值 | 说明 |
|--------|------|--------|------|
| `enabled` | boolean | `true` | 插件/自动备份总开关（GUI 总开关与 `/backupadmin on\|off` 改的就是它） |
| `language` | string | `zh_CN` | 语言（当前仅内置简体中文） |
| `debug` | boolean | `false` | 调试模式，输出详细日志 |

### schedule（定时）

| 配置项 | 类型 | 默认值 | 说明 |
|--------|------|--------|------|
| `interval-minutes` | number | `30` | 自动备份间隔（分钟） |
| `backup-on-startup` | boolean | `false` | 启动时是否立即备份一次 |
| `initial-delay-seconds` | number | `60` | 启动后首次备份延迟（秒，防止启动卡顿） |
| `skip-when-empty` | boolean | `false` | 无人在线时是否跳过备份 |
| `align-to-clock` | boolean | `false` | `true`=按固定周期对齐整点，`false`=重启后重新计时 |

### content（备份内容）

| 配置项 | 类型 | 默认值 | 说明 |
|--------|------|--------|------|
| `include-worlds` | boolean | `true` | 是否备份所有世界文件夹 |
| `worlds` | array | `[]` | 指定备份的世界文件夹名（`include-worlds` 为 `false` 时生效） |
| `include-plugins` | boolean | `false` | 是否备份 `plugins` 文件夹 |
| `include-root-config` | boolean | `true` | 是否备份根目录配置文件 |
| `extra-folders` | array | `[]` | 额外备份的文件夹 |

### storage（存储）

| 配置项 | 类型 | 默认值 | 说明 |
|--------|------|--------|------|
| `folder` | string | `plugins/WorldBackup/backups` | 备份输出目录（相对服务端根目录） |
| `name-prefix` | string | `backup_` | 文件名前缀 |
| `time-format` | string | `yyyy-MM-dd_HH-mm-ss` | 时间格式（SimpleDateFormat 兼容） |
| `verify-archive` | boolean | `true` | 备份后校验 ZIP 完整性（强烈建议开启） |
| `atomic-write` | boolean | `true` | 原子写入（先 `.tmp` 再改名，防损坏） |
| `write-manifest` | boolean | `true` | 是否生成 manifest 清单文件 |

### compression（压缩）

| 配置项 | 类型 | 默认值 | 说明 |
|--------|------|--------|------|
| `level` | number | `6` | 压缩级别 0–9：`0`=仅存储最快，`6`=平衡，`9`=最省空间最慢 |
| `skip-compressed` | boolean | `true` | 跳过已压缩文件的重复压缩，强烈建议开启 |
| `buffer-kb` | number | `64` | 压缩缓冲区大小（KB），越大越快但内存占用越高（16–4096） |

> 压缩采用单任务流式执行（稳定性优先），不提供"并发线程数"选项——并行预计算 CRC 会引入 ZIP 损坏风险，本插件刻意规避。

### retention（保留策略）

| 配置项 | 类型 | 默认值 | 说明 |
|--------|------|--------|------|
| `keep-count` | number | `10` | 最多保留备份数（`0`=无限） |
| `keep-days` | number | `0` | 最多保留天数（`0`=无限） |
| `auto-clean` | boolean | `true` | 是否自动删除过期备份 |

### notification（通知）

| 配置项 | 类型 | 默认值 | 说明 |
|--------|------|--------|------|
| `broadcast` | boolean | `true` | 自动备份完成后是否广播 |
| `notify-sender` | boolean | `true` | 手动备份时是否给执行者提示 |
| `sound` | boolean | `true` | 备份开始时是否播放提示音 |

##  备份文件说明

- 位置：`plugins/WorldBackup/backups/`
- 格式：`backup_年-月-日_时-分-秒.zip`（如 `backup_2026-11-29_17-00-26.zip`）
- 内容：按 `content` 配置备份的目录，条目为相对根目录路径（如 `world/region/r.0.0.mca`）
- `.manifest.txt`：同名清单，记录备份时间、文件数、压缩级别、跳过策略与逐文件大小
- **恢复方法**：关闭服务端 → 将 ZIP 解压到服务端根目录覆盖原文件 → 启动服务端（建议恢复前先备份当前目录）

##  性能调优建议

- **默认配置已是最优平衡**（level 6 + skip-compressed + verify-archive），适合绝大多数服务器。
- **追求最快速度**：`level: 0`（流式透传，CPU 占用极低）、`verify-archive: false`（牺牲安全性）。
- **追求最小体积**：`level: 9`，但 CPU 与时间成本显著增加。
- **大世界（数十 GB）**：适当增大 `buffer-kb`（如 128–256）；配合 `align-to-clock` 或增大间隔设在低峰期执行。

##  许可协议

本项目采用 [MIT 许可证](LICENSE)。

## ⭐ 支持我们

如果这个项目对您有帮助，欢迎点亮右上角的 Star 支持我们！
