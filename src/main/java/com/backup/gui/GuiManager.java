package com.backup.gui;

import com.backup.WorldBackupPlugin;
import com.backup.config.PluginConfig;
import com.backup.core.BackupEngine;
import com.backup.util.MsgUtil;
import com.backup.util.SchedulerBridge;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.text.SimpleDateFormat;
import java.util.*;
import java.util.logging.Level;

/**
 * GUI 管理器：提供完整的图形化配置界面。
 *
 * <p>菜单体系：
 * <ul>
 *   <li>主菜单 —— 状态总览、功能入口</li>
 *   <li>自动备份设置 / 内容设置 / 压缩设置 / 存储设置 / 保留策略 / 通知设置</li>
 *   <li>备份列表 —— 查看、删除历史备份</li>
 * </ul>
 * 所有菜单均使用 InventoryHolder 标识，防止与其他插件 GUI 冲突；
 * 点击一律取消默认行为，物品仅作展示。</p>
 */
public final class GuiManager {

    private final WorldBackupPlugin plugin;
    private final PluginConfig config;
    private final BackupEngine backupEngine;
    // 修复 #8：Folia 下不同玩家的区域线程会并发访问，改用 ConcurrentHashMap
    private final Map<UUID, MenuType> currentMenu = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, String> deleteConfirm = new java.util.concurrent.ConcurrentHashMap<>();

    public GuiManager(WorldBackupPlugin plugin, PluginConfig config, BackupEngine backupEngine) {
        this.plugin = plugin;
        this.config = config;
        this.backupEngine = backupEngine;
    }

    public enum MenuType {
        MAIN, SCHEDULE, CONTENT, COMPRESSION, STORAGE, RETENTION, NOTIFICATION, BACKUPS
    }

    /** 自定义 Holder，标识本插件的 GUI */
    public static final class MenuHolder implements InventoryHolder {
        private final MenuType type;
        private final int page;

        public MenuHolder(MenuType type, int page) {
            this.type = type;
            this.page = page;
        }

        public MenuType getType() {
            return type;
        }

        public int getPage() {
            return page;
        }

        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    public boolean isGuiInventory(Inventory inv) {
        return inv != null && inv.getHolder() instanceof MenuHolder;
    }

    private MenuType getType(Inventory inv) {
        if (inv.getHolder() instanceof MenuHolder) {
            return ((MenuHolder) inv.getHolder()).getType();
        }
        return null;
    }

    public void onClose(Player player) {
        currentMenu.remove(player.getUniqueId());
        deleteConfirm.remove(player.getUniqueId());
    }

    public void onQuit(Player player) {
        currentMenu.remove(player.getUniqueId());
        deleteConfirm.remove(player.getUniqueId());
    }

    public void closeAllGuis() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            try {
                p.closeInventory();
            } catch (Throwable ignored) {
            }
        }
        currentMenu.clear();
        deleteConfirm.clear();
    }

    // ==================== 通用构建工具 ====================

    private Inventory createInventory(MenuHolder holder, int rows, String title) {
        return Bukkit.createInventory(holder, rows * 9, MsgUtil.parse(title));
    }

    private void fillBorder(Inventory inv) {
        ItemStack filler = item(Material.GRAY_STAINED_GLASS_PANE, " ", (List<String>) null);
        for (int i = 0; i < inv.getSize(); i++) {
            if (inv.getItem(i) == null) {
                inv.setItem(i, filler);
            }
        }
    }

    private ItemStack item(Material mat, String name, List<String> lore) {
        ItemStack is = new ItemStack(mat);
        ItemMeta meta = is.getItemMeta();
        if (meta != null) {
            meta.displayName(MsgUtil.parse(name));
            if (lore != null && !lore.isEmpty()) {
                List<Component> comps = new ArrayList<>();
                for (String line : lore) {
                    comps.add(MsgUtil.parse(line));
                }
                meta.lore(comps);
            }
            is.setItemMeta(meta);
        }
        return is;
    }

    private ItemStack item(Material mat, String name, String... lore) {
        return item(mat, name, Arrays.asList(lore));
    }

    private static String bool(boolean b) {
        return b ? "&a已开启" : "&c已关闭";
    }

    /** 修复 #4：管理员操作统一权限校验 */
    private boolean checkAdmin(Player player) {
        if (!player.hasPermission("backup.admin")) {
            MsgUtil.error(player, "你没有权限修改备份设置。");
            return false;
        }
        return true;
    }

    private static String onOff(boolean b) {
        return b ? "ON" : "OFF";
    }

    // ==================== 主菜单 ====================

    public void openMain(Player player) {
        // 修复 #4：GUI 入口权限校验，防止无权限玩家通过 /backup 空参或 admin 命令打开 GUI
        if (!player.hasPermission("backup.use")) {
            MsgUtil.error(player, "你没有权限使用备份菜单。");
            return;
        }
        Inventory inv = createInventory(new MenuHolder(MenuType.MAIN, 0), 6,
                "&6&l世界备份 &7| 主菜单");
        currentMenu.put(player.getUniqueId(), MenuType.MAIN);

        // 状态栏
        String running = backupEngine.isRunning()
                ? "&e&l进行中: " + backupEngine.getProgress()
                : "&a空闲";
        inv.setItem(4, item(Material.CLOCK, "&6&l▌ 系统状态",
                "&7运行状态: " + running,
                "&7自动备份: " + bool(config.isEnabled()),
                "&7备份间隔: &e" + config.getIntervalMinutes() + " 分钟",
                "&7上次结果: &7" + backupEngine.getLastResult(),
                "&7备份总数: &e" + backupEngine.listBackups().size()));

        // 功能按钮
        inv.setItem(10, item(Material.DIAMOND_PICKAXE, "&a&l▌ 立即备份",
                "&7手动触发一次完整备份", "&e左键 &7执行备份"));
        inv.setItem(12, item(Material.CLOCK, "&6&l▌ 自动备份设置",
                "&7设置备份间隔、启动行为等", "&7间隔: &e" + config.getIntervalMinutes() + " 分钟"));
        inv.setItem(14, item(Material.CHEST, "&6&l▌ 备份内容设置",
                "&7选择要备份的世界与文件夹"));
        inv.setItem(16, item(Material.PISTON, "&6&l▌ 压缩设置",
                "&7压缩级别: &e" + config.getLevel() + "/9",
                "&7智能跳过已压缩文件: " + bool(config.isSkipCompressed())));

        inv.setItem(19, item(Material.ENDER_CHEST, "&6&l▌ 存储设置",
                "&7备份目录、命名与校验选项"));
        inv.setItem(21, item(Material.HOPPER, "&6&l▌ 保留策略",
                "&7保留数量: &e" + (config.getKeepCount() == 0 ? "无限" : config.getKeepCount() + " 个"),
                "&7保留天数: &e" + (config.getKeepDays() == 0 ? "无限" : config.getKeepDays() + " 天")));
        inv.setItem(23, item(Material.BELL, "&6&l▌ 通知设置",
                "&7广播: " + bool(config.isBroadcast()),
                "&7提示音: " + bool(config.isSound())));
        inv.setItem(25, item(Material.BOOK, "&6&l▌ 备份列表",
                "&7查看与管理历史备份", "&7共 &e" + backupEngine.listBackups().size() + " &7个备份"));

        inv.setItem(31, item(Material.REDSTONE_BLOCK, "&c&l▌ 关闭插件自动备份 / 重新加载",
                "&7点击切换自动备份总开关", "&7当前: " + bool(config.isEnabled())));

        inv.setItem(49, item(Material.BARRIER, "&c&l退出",
                "&7关闭菜单"));
        fillBorder(inv);
        player.openInventory(inv);
    }

    // ==================== 自动备份设置 ====================

    public void openSchedule(Player player) {
        Inventory inv = createInventory(new MenuHolder(MenuType.SCHEDULE, 0), 5,
                "&6&l自动备份设置");
        currentMenu.put(player.getUniqueId(), MenuType.SCHEDULE);

        inv.setItem(10, item(Material.CLOCK, "&e&l备份间隔",
                "&7当前: &e" + config.getIntervalMinutes() + " 分钟",
                "&7左键 &c-1 &7/ 右键 &a+1 &7分钟",
                "&7Shift+左键 &c-5 &7/ Shift+右键 &a+5"));
        inv.setItem(12, item(Material.FIREWORK_ROCKET, "&e&l服务器启动后立即备份",
                "&7当前: " + bool(config.isBackupOnStartup()), "&7点击切换"));
        inv.setItem(14, item(Material.CLOCK,
                "&e&l首次备份延迟", "&7当前: &e" + config.getInitialDelaySeconds() + " 秒",
                "&7左键 &c-10 &7/ 右键 &a+10 &7秒"));
        inv.setItem(16, item(Material.PLAYER_HEAD, "&e&l无人在线时跳过",
                "&7当前: " + bool(config.isSkipWhenEmpty()), "&7点击切换"));

        inv.setItem(30, item(Material.SUNFLOWER, "&e&l总开关",
                "&7当前: " + bool(config.isEnabled()), "&7点击切换自动备份功能"));
        inv.setItem(32, item(Material.REPEATER, "&e&l对齐真实时钟",
                "&7当前: " + bool(config.isAlignToClock()), "&7点击切换"));

        inv.setItem(40, item(Material.BARRIER, "&c返回主菜单"));
        fillBorder(inv);
        player.openInventory(inv);
    }

    // ==================== 内容设置 ====================

    public void openContent(Player player) {
        Inventory inv = createInventory(new MenuHolder(MenuType.CONTENT, 0), 5,
                "&6&l备份内容设置");
        currentMenu.put(player.getUniqueId(), MenuType.CONTENT);

        inv.setItem(10, item(Material.GRASS_BLOCK, "&e&l备份所有世界",
                "&7当前: " + bool(config.isIncludeWorlds()), "&7点击切换"));
        inv.setItem(12, item(Material.COMPASS, "&e&l指定世界列表",
                "&7当前: &e" + (config.getWorlds().isEmpty() ? "全部" : config.getWorlds().size() + " 个"),
                "&7点击查看/编辑（逗号分隔）"));
        inv.setItem(14, item(Material.CHEST, "&e&l包含 plugins 文件夹",
                "&7当前: " + bool(config.isIncludePlugins()), "&7点击切换"));
        inv.setItem(16, item(Material.NETHER_BRICK, "&e&l包含根目录配置文件",
                "&7当前: " + bool(config.isIncludeRootConfig()), "&7点击切换"));

        inv.setItem(30, item(Material.ENDER_CHEST, "&e&l额外文件夹",
                "&7当前: &e" + (config.getExtraFolders().isEmpty() ? "无" : config.getExtraFolders().size() + " 个"),
                "&7点击查看/编辑（逗号分隔）"));

        inv.setItem(40, item(Material.BARRIER, "&c返回主菜单"));
        fillBorder(inv);
        player.openInventory(inv);
    }

    // ==================== 压缩设置 ====================

    public void openCompression(Player player) {
        Inventory inv = createInventory(new MenuHolder(MenuType.COMPRESSION, 0), 5,
                "&6&l压缩设置");
        currentMenu.put(player.getUniqueId(), MenuType.COMPRESSION);

        inv.setItem(10, item(Material.PISTON, "&e&l压缩级别",
                "&7当前: &e" + config.getLevel() + " / 9",
                "&70=最快(不压缩)  6=平衡  9=最省空间",
                "&7左键 &c-1 &7/ 右键 &a+1"));
        inv.setItem(12, item(Material.DIAMOND, "&e&l智能跳过已压缩文件",
                "&7当前: " + bool(config.isSkipCompressed()),
                "&7对 jar/png/zip 等使用 STORED", "&7大幅降低 CPU 占用，强烈建议开启", "&7点击切换"));
        inv.setItem(14, item(Material.BUCKET, "&e&l压缩缓冲区",
                "&7当前: &e" + config.getBufferKb() + " KB",
                "&7左键 &c-16 &7/ 右键 &a+16 &7KB"));

        inv.setItem(40, item(Material.BARRIER, "&c返回主菜单"));
        fillBorder(inv);
        player.openInventory(inv);
    }

    // ==================== 存储设置 ====================

    public void openStorage(Player player) {
        Inventory inv = createInventory(new MenuHolder(MenuType.STORAGE, 0), 5,
                "&6&l存储设置");
        currentMenu.put(player.getUniqueId(), MenuType.STORAGE);

        inv.setItem(10, item(Material.ENDER_CHEST, "&e&l备份目录",
                "&7当前: &e" + config.getFolder(), "&7点击输入新路径（相对服务端根目录）"));
        inv.setItem(12, item(Material.NAME_TAG, "&e&l文件名前缀",
                "&7当前: &e" + config.getNamePrefix(), "&7点击输入新前缀"));
        inv.setItem(14, item(Material.CLOCK, "&e&l时间格式",
                "&7当前: &e" + config.getTimeFormat(), "&7点击输入 SimpleDateFormat 格式"));
        inv.setItem(16, item(Material.SHIELD, "&e&l校验压缩包完整性",
                "&7当前: " + bool(config.isVerifyArchive()), "&7点击切换"));

        inv.setItem(30, item(Material.ANVIL, "&e&l原子写入",
                "&7当前: " + bool(config.isAtomicWrite()),
                "&7先写 .tmp 再改名，防止中断损坏", "&7点击切换"));
        inv.setItem(32, item(Material.PAPER, "&e&l写入备份清单",
                "&7当前: " + bool(config.isWriteManifest()), "&7点击切换"));

        inv.setItem(40, item(Material.BARRIER, "&c返回主菜单"));
        fillBorder(inv);
        player.openInventory(inv);
    }

    // ==================== 保留策略 ====================

    public void openRetention(Player player) {
        Inventory inv = createInventory(new MenuHolder(MenuType.RETENTION, 0), 5,
                "&6&l保留策略");
        currentMenu.put(player.getUniqueId(), MenuType.RETENTION);

        inv.setItem(10, item(Material.HOPPER, "&e&l保留数量",
                "&7当前: &e" + (config.getKeepCount() == 0 ? "无限" : config.getKeepCount() + " 个"),
                "&70=无限 &7| 左键 &c-1 &7/ 右键 &a+1"));
        inv.setItem(12, item(Material.CLOCK, "&e&l保留天数",
                "&7当前: &e" + (config.getKeepDays() == 0 ? "无限" : config.getKeepDays() + " 天"),
                "&70=无限 &7| 左键 &c-1 &7/ 右键 &a+1"));
        inv.setItem(14, item(Material.FIRE, "&e&l自动清理旧备份",
                "&7当前: " + bool(config.isAutoClean()), "&7点击切换"));

        inv.setItem(40, item(Material.BARRIER, "&c返回主菜单"));
        fillBorder(inv);
        player.openInventory(inv);
    }

    // ==================== 通知设置 ====================

    public void openNotification(Player player) {
        Inventory inv = createInventory(new MenuHolder(MenuType.NOTIFICATION, 0), 5,
                "&6&l通知设置");
        currentMenu.put(player.getUniqueId(), MenuType.NOTIFICATION);

        inv.setItem(10, item(Material.BELL, "&e&l自动备份广播",
                "&7当前: " + bool(config.isBroadcast()), "&7点击切换"));
        inv.setItem(12, item(Material.PLAYER_HEAD, "&e&l通知命令执行者",
                "&7当前: " + bool(config.isNotifySender()), "&7点击切换"));
        inv.setItem(14, item(Material.NOTE_BLOCK, "&e&l完成提示音",
                "&7当前: " + bool(config.isSound()), "&7点击切换"));
        inv.setItem(16, item(Material.BOOK, "&e&l调试模式",
                "&7当前: " + bool(config.isDebug()), "&7输出详细日志，点击切换"));

        inv.setItem(40, item(Material.BARRIER, "&c返回主菜单"));
        fillBorder(inv);
        player.openInventory(inv);
    }

    // ==================== 备份列表 ====================

    public void openBackups(Player player, int page) {
        List<BackupEngine.BackupInfo> backups = backupEngine.listBackups();
        int perPage = 21;
        int maxPage = Math.max(0, (backups.size() - 1) / perPage);
        page = Math.max(0, Math.min(page, maxPage));

        Inventory inv = createInventory(new MenuHolder(MenuType.BACKUPS, page), 6,
                "&6&l备份列表 &7| 第 " + (page + 1) + "/" + (maxPage + 1) + " 页");
        currentMenu.put(player.getUniqueId(), MenuType.BACKUPS);

        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        for (int i = 0; i < perPage; i++) {
            int idx = page * perPage + i;
            if (idx >= backups.size()) {
                break;
            }
            BackupEngine.BackupInfo info = backups.get(idx);
            int slot = 10 + (i / 7) * 9 + (i % 7);
            String time = sdf.format(new Date(info.time));
            String confirm = deleteConfirm.get(player.getUniqueId());
            boolean confirming = info.name.equals(confirm);
            inv.setItem(slot, item(confirming ? Material.RED_WOOL : Material.CHEST,
                    (confirming ? "&c&l⚠ 再次点击确认删除: " : "&e&l▌ ") + info.name,
                    "&7时间: " + time,
                    "&7大小: &e" + backupEngine.formatSize(info.size),
                    confirming ? "&c&l再次点击将永久删除！" : "&7左键 &c删除 &7/ 右键 &7取消"));
        }

        if (page > 0) {
            inv.setItem(45, item(Material.ARROW, "&a上一页"));
        }
        if (page < maxPage) {
            inv.setItem(53, item(Material.ARROW, "&a下一页"));
        }
        inv.setItem(49, item(Material.BARRIER, "&c返回主菜单"));
        fillBorder(inv);
        player.openInventory(inv);
    }

    // ==================== 点击分发 ====================

    public void handleClick(Player player, int slot, boolean rightClick) {
        MenuType type = currentMenu.get(player.getUniqueId());
        if (type == null) {
            return;
        }
        // 统一"返回主菜单"按钮
        if (slot == 40 && type != MenuType.MAIN) {
            openMain(player);
            return;
        }
        if (slot == 49 && type == MenuType.MAIN) {
            player.closeInventory();
            return;
        }

        switch (type) {
            case MAIN:
                handleMain(player, slot);
                break;
            case SCHEDULE:
                handleSchedule(player, slot, rightClick);
                break;
            case CONTENT:
                handleContent(player, slot);
                break;
            case COMPRESSION:
                handleCompression(player, slot, rightClick);
                break;
            case STORAGE:
                handleStorage(player, slot);
                break;
            case RETENTION:
                handleRetention(player, slot, rightClick);
                break;
            case NOTIFICATION:
                handleNotification(player, slot);
                break;
            case BACKUPS:
                handleBackups(player, slot, rightClick);
                break;
            default:
                break;
        }
    }

    private void handleMain(Player player, int slot) {
        switch (slot) {
            case 10:
                // 修复 #4：立即备份需 backup.now 权限
                if (!player.hasPermission("backup.now")) {
                    MsgUtil.error(player, "你没有权限执行备份。");
                    return;
                }
                player.closeInventory();
                if (!backupEngine.triggerBackup(player, true)) {
                    MsgUtil.warn(player, "已有备份任务在进行中。");
                }
                break;
            case 12:
                if (!checkAdmin(player)) return;
                openSchedule(player);
                break;
            case 14:
                if (!checkAdmin(player)) return;
                openContent(player);
                break;
            case 16:
                if (!checkAdmin(player)) return;
                openCompression(player);
                break;
            case 19:
                if (!checkAdmin(player)) return;
                openStorage(player);
                break;
            case 21:
                if (!checkAdmin(player)) return;
                openRetention(player);
                break;
            case 23:
                if (!checkAdmin(player)) return;
                openNotification(player);
                break;
            case 25:
                openBackups(player, 0);
                break;
            case 31:
                // 修复 #4：自动备份总开关需管理员权限
                if (!checkAdmin(player)) return;
                boolean enabled = !config.isEnabled();
                config.set("general.enabled", enabled);
                if (enabled) {
                    backupEngine.startScheduler();
                    MsgUtil.success(player, "自动备份已开启。");
                } else {
                    backupEngine.cancelScheduler();
                    MsgUtil.warn(player, "自动备份已关闭。");
                }
                openMain(player);
                break;
            default:
                break;
        }
    }

    private void handleSchedule(Player player, int slot, boolean rightClick) {
        switch (slot) {
            case 10:
                int delta = rightClick ? 1 : -1;
                config.set("schedule.interval-minutes", Math.max(1, config.getIntervalMinutes() + delta));
                backupEngine.startScheduler();
                openSchedule(player);
                break;
            case 12:
                config.set("schedule.backup-on-startup", !config.isBackupOnStartup());
                openSchedule(player);
                break;
            case 14:
                int d = rightClick ? 10 : -10;
                config.set("schedule.initial-delay-seconds", Math.max(0, config.getInitialDelaySeconds() + d));
                openSchedule(player);
                break;
            case 16:
                config.set("schedule.skip-when-empty", !config.isSkipWhenEmpty());
                openSchedule(player);
                break;
            case 30:
                boolean enabled = !config.isEnabled();
                config.set("general.enabled", enabled);
                if (enabled) {
                    backupEngine.startScheduler();
                } else {
                    backupEngine.cancelScheduler();
                }
                openSchedule(player);
                break;
            case 32:
                config.set("schedule.align-to-clock", !config.isAlignToClock());
                openSchedule(player);
                break;
            default:
                break;
        }
    }

    private void handleContent(Player player, int slot) {
        switch (slot) {
            case 10:
                config.set("content.include-worlds", !config.isIncludeWorlds());
                openContent(player);
                break;
            case 12:
                plugin.getChatInputListener().startInput(player, "worlds", "世界列表",
                        String.join(",", config.getWorlds()));
                break;
            case 14:
                config.set("content.include-plugins", !config.isIncludePlugins());
                openContent(player);
                break;
            case 16:
                config.set("content.include-root-config", !config.isIncludeRootConfig());
                openContent(player);
                break;
            case 30:
                plugin.getChatInputListener().startInput(player, "extra-folders", "额外文件夹",
                        String.join(",", config.getExtraFolders()));
                break;
            default:
                break;
        }
    }

    private void handleCompression(Player player, int slot, boolean rightClick) {
        switch (slot) {
            case 10:
                int d = rightClick ? 1 : -1;
                config.set("compression.level", Math.max(0, Math.min(9, config.getLevel() + d)));
                openCompression(player);
                break;
            case 12:
                config.set("compression.skip-compressed", !config.isSkipCompressed());
                openCompression(player);
                break;
            case 14:
                int db = rightClick ? 16 : -16;
                config.set("compression.buffer-kb", Math.max(16, Math.min(4096, config.getBufferKb() + db)));
                openCompression(player);
                break;
            default:
                break;
        }
    }

    private void handleStorage(Player player, int slot) {
        switch (slot) {
            case 10:
                plugin.getChatInputListener().startInput(player, "folder", "备份目录", config.getFolder());
                break;
            case 12:
                plugin.getChatInputListener().startInput(player, "name-prefix", "文件名前缀", config.getNamePrefix());
                break;
            case 14:
                plugin.getChatInputListener().startInput(player, "time-format", "时间格式", config.getTimeFormat());
                break;
            case 16:
                config.set("storage.verify-archive", !config.isVerifyArchive());
                openStorage(player);
                break;
            case 30:
                config.set("storage.atomic-write", !config.isAtomicWrite());
                openStorage(player);
                break;
            case 32:
                config.set("storage.write-manifest", !config.isWriteManifest());
                openStorage(player);
                break;
            default:
                break;
        }
    }

    private void handleRetention(Player player, int slot, boolean rightClick) {
        switch (slot) {
            case 10:
                int dc = rightClick ? 1 : -1;
                int cur = config.getKeepCount();
                int next = cur == 0 ? (rightClick ? 1 : 0) : Math.max(0, cur + dc);
                config.set("retention.keep-count", next);
                openRetention(player);
                break;
            case 12:
                int dd = rightClick ? 1 : -1;
                int curD = config.getKeepDays();
                int nextD = curD == 0 ? (rightClick ? 1 : 0) : Math.max(0, curD + dd);
                config.set("retention.keep-days", nextD);
                openRetention(player);
                break;
            case 14:
                config.set("retention.auto-clean", !config.isAutoClean());
                openRetention(player);
                break;
            default:
                break;
        }
    }

    private void handleNotification(Player player, int slot) {
        switch (slot) {
            case 10:
                config.set("notification.broadcast", !config.isBroadcast());
                openNotification(player);
                break;
            case 12:
                config.set("notification.notify-sender", !config.isNotifySender());
                openNotification(player);
                break;
            case 14:
                config.set("notification.sound", !config.isSound());
                openNotification(player);
                break;
            case 16:
                config.set("general.debug", !config.isDebug());
                openNotification(player);
                break;
            default:
                break;
        }
    }

    private void handleBackups(Player player, int slot, boolean rightClick) {
        List<BackupEngine.BackupInfo> backups = backupEngine.listBackups();
        int perPage = 21;
        int maxPage = Math.max(0, (backups.size() - 1) / perPage);
        MenuHolder holder = player.getOpenInventory().getTopInventory().getHolder() instanceof MenuHolder
                ? (MenuHolder) player.getOpenInventory().getTopInventory().getHolder()
                : new MenuHolder(MenuType.BACKUPS, 0);
        int page = holder.getPage();

        if (slot == 45 && page > 0) {
            openBackups(player, page - 1);
            return;
        }
        if (slot == 53 && page < maxPage) {
            openBackups(player, page + 1);
            return;
        }
        if (slot == 49) {
            openMain(player);
            return;
        }

        // 计算该 slot 对应的备份索引
        int i = -1;
        for (int k = 0; k < perPage; k++) {
            int s = 10 + (k / 7) * 9 + (k % 7);
            if (s == slot) {
                i = k;
                break;
            }
        }
        if (i < 0) {
            return;
        }
        int idx = page * perPage + i;
        if (idx >= backups.size()) {
            return;
        }
        String name = backups.get(idx).name;
        if (rightClick) {
            deleteConfirm.remove(player.getUniqueId());
            openBackups(player, page);
            return;
        }
        // 修复 #4：删除备份需管理员权限
        if (!checkAdmin(player)) {
            return;
        }
        String confirm = deleteConfirm.get(player.getUniqueId());
        if (name.equals(confirm)) {
            deleteConfirm.remove(player.getUniqueId());
            if (backupEngine.deleteBackup(name)) {
                MsgUtil.success(player, "已删除备份: " + name);
            } else {
                MsgUtil.error(player, "删除失败，请检查文件权限。");
            }
            openBackups(player, page);
        } else {
            deleteConfirm.put(player.getUniqueId(), name);
            openBackups(player, page);
        }
    }

    // ==================== 聊天输入应用 ====================

    /** 将玩家聊天输入应用到指定配置项。返回是否成功 */
    public boolean applyInput(Player player, String key, String input) {
        try {
            switch (key) {
                case "worlds":
                    config.set("content.worlds", parseList(input));
                    MsgUtil.success(player, "世界列表已更新: " + input);
                    return true;
                case "extra-folders":
                    config.set("content.extra-folders", parseList(input));
                    MsgUtil.success(player, "额外文件夹已更新: " + input);
                    return true;
                case "folder":
                    if (input.isEmpty()) {
                        MsgUtil.error(player, "目录不能为空。");
                        return false;
                    }
                    config.set("storage.folder", input);
                    MsgUtil.success(player, "备份目录已更新: " + input);
                    return true;
                case "name-prefix":
                    if (input.isEmpty()) {
                        MsgUtil.error(player, "前缀不能为空。");
                        return false;
                    }
                    config.set("storage.name-prefix", input);
                    MsgUtil.success(player, "文件名前缀已更新: " + input);
                    return true;
                case "time-format":
                    // 修复 #2：时间格式不得含路径分隔符或盘符，防止路径穿越。
                    // SimpleDateFormat 允许字母/数字/-_:. 等字符，但 : 在 Windows 文件名
                    // 中非法，故一并拒绝；不对 ".." 做整串拒绝以免误伤合法格式（如 yyMMdd）。
                    if (input.isEmpty() || input.contains("/") || input.contains("\\")
                            || input.contains(":")) {
                        MsgUtil.error(player, "时间格式不能包含 / \\ .. : 等路径字符。");
                        return false;
                    }
                    try {
                        new SimpleDateFormat(input);
                    } catch (Throwable t) {
                        MsgUtil.error(player, "时间格式无效，请检查 SimpleDateFormat 语法。");
                        return false;
                    }
                    config.set("storage.time-format", input);
                    MsgUtil.success(player, "时间格式已更新: " + input);
                    return true;
                default:
                    MsgUtil.error(player, "未知的配置项: " + key);
                    return false;
            }
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "应用聊天输入失败", t);
            MsgUtil.error(player, "设置失败: " + t.getMessage());
            return false;
        }
    }

    private List<String> parseList(String input) {
        List<String> list = new ArrayList<>();
        if (input == null || input.trim().isEmpty() || "无".equals(input)) {
            return list;
        }
        for (String s : input.split("[,，;；]")) {
            String trimmed = s.trim();
            if (!trimmed.isEmpty()) {
                list.add(trimmed);
            }
        }
        return list;
    }
}
