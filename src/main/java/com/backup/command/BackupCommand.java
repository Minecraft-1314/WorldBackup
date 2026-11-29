package com.backup.command;

import com.backup.WorldBackupPlugin;
import com.backup.config.PluginConfig;
import com.backup.core.BackupEngine;
import com.backup.gui.GuiManager;
import com.backup.util.MsgUtil;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 备份主命令 /backup：手动备份、状态查询、备份列表、快速跳转 GUI。
 * 同时是 TabCompleter。
 */
public final class BackupCommand implements CommandExecutor, TabCompleter {

    private final WorldBackupPlugin plugin;
    private final PluginConfig config;
    private final BackupEngine backupEngine;
    private final GuiManager guiManager;

    public BackupCommand(WorldBackupPlugin plugin, PluginConfig config, BackupEngine backupEngine, GuiManager guiManager) {
        this.plugin = plugin;
        this.config = config;
        this.backupEngine = backupEngine;
        this.guiManager = guiManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player) {
                guiManager.openMain((Player) sender);
                MsgUtil.info(sender, "已打开备份菜单。使用 &e/backup help &7查看命令帮助。");
            } else {
                sendHelp(sender);
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "help":
            case "帮助":
            case "?":
                sendHelp(sender);
                break;

            case "now":
            case "立即":
            case "备份":
                if (!sender.hasPermission("backup.now")) {
                    MsgUtil.error(sender, "你没有权限执行此操作。");
                    return true;
                }
                if (!backupEngine.triggerBackup(sender, true)) {
                    MsgUtil.warn(sender, "已有备份任务在进行中，请稍候。");
                }
                break;

            case "status":
            case "状态":
                if (!sender.hasPermission("backup.use")) {
                    MsgUtil.error(sender, "你没有权限执行此操作。");
                    return true;
                }
                MsgUtil.title(sender, "┃ 世界备份状态");
                MsgUtil.info(sender, "┃ 自动备份: " + (config.isEnabled() ? "&a已开启" : "&c已关闭")
                        + "  间隔: &e" + config.getIntervalMinutes() + " 分钟");
                MsgUtil.info(sender, "┃ 任务状态: " + (backupEngine.isRunning()
                        ? "&e进行中 - " + backupEngine.getProgress() : "&a空闲"));
                MsgUtil.info(sender, "┃ 上次备份: &7" + backupEngine.getLastResult());
                // 修复 #9：只扫描一次目录，避免 listBackups()+getLatestBackup() 双重磁盘 IO
                List<BackupEngine.BackupInfo> statusList = backupEngine.listBackups();
                MsgUtil.info(sender, "┃ 备份数量: &e" + statusList.size() + " 个");
                MsgUtil.info(sender, "┃ 最新版: &7" + (statusList.isEmpty()
                        ? "无" : statusList.get(0).name));
                break;

            case "list":
            case "列表":
                if (!sender.hasPermission("backup.use")) {
                    MsgUtil.error(sender, "你没有权限执行此操作。");
                    return true;
                }
                List<BackupEngine.BackupInfo> infos = backupEngine.listBackups();
                if (infos.isEmpty()) {
                    MsgUtil.info(sender, "暂无备份记录。使用 &e/backup now &7创建第一个备份。");
                } else {
                    MsgUtil.title(sender, "┃ 备份列表 (共 " + infos.size() + " 个)");
                    int limit = Math.min(infos.size(), 20);
                    for (int i = 0; i < limit; i++) {
                        BackupEngine.BackupInfo info = infos.get(i);
                        MsgUtil.raw(sender, "  &7[" + (i + 1) + "] &e" + info.name
                                + " &7- " + backupEngine.formatSize(info.size));
                    }
                    if (infos.size() > limit) {
                        MsgUtil.info(sender, "┃ 仅显示前 20 个，使用 GUI 查看全部。");
                    }
                }
                break;

            case "gui":
            case "菜单":
                if (!(sender instanceof Player)) {
                    MsgUtil.error(sender, "该命令只能由玩家执行。");
                    return true;
                }
                if (!sender.hasPermission("backup.use")) {
                    MsgUtil.error(sender, "你没有权限执行此操作。");
                    return true;
                }
                guiManager.openMain((Player) sender);
                break;

            default:
                MsgUtil.error(sender, "未知子命令: " + args[0] + "，使用 &e/backup help &7查看帮助。");
                break;
        }
        return true;
    }

    private void sendHelp(CommandSender sender) {
        MsgUtil.title(sender, "┃ 世界备份插件 v" + plugin.getPluginMeta().getVersion() + " 命令帮助");
        MsgUtil.raw(sender, "  &e/backup &7| 打开备份 GUI 菜单");
        MsgUtil.raw(sender, "  &e/backup now &7| 立即执行一次备份");
        MsgUtil.raw(sender, "  &e/backup status &7| 查看备份状态");
        MsgUtil.raw(sender, "  &e/backup list &7| 列出最近的备份");
        MsgUtil.raw(sender, "  &e/backup gui &7| 打开 GUI 菜单");
        MsgUtil.raw(sender, "  &e/backupadmin &7| 管理员设置菜单");
        MsgUtil.info(sender, "┃ 提示: GUI 中左键/右键可调整数值，Shift+点击调整幅度更大。");
        MsgUtil.info(sender, "┃ 备份文件默认位于服务端根目录 &eplugins/WorldBackup/backups");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> options = Arrays.asList("help", "now", "status", "list", "gui");
            List<String> result = new ArrayList<>();
            for (String option : options) {
                if (option.startsWith(prefix)) {
                    result.add(option);
                }
            }
            return result;
        }
        return new ArrayList<>();
    }
}
