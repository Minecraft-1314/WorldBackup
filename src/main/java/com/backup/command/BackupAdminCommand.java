package com.backup.command;

import com.backup.WorldBackupPlugin;
import com.backup.config.PluginConfig;
import com.backup.core.BackupEngine;
import com.backup.gui.GuiManager;
import com.backup.util.MsgUtil;
import com.backup.util.SchedulerBridge;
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
 * 管理员命令 /backupadmin：打开配置菜单、重载配置、启停自动备份、清理旧备份。
 */
public final class BackupAdminCommand implements CommandExecutor, TabCompleter {

    private final WorldBackupPlugin plugin;
    private final PluginConfig config;
    private final BackupEngine backupEngine;
    private final GuiManager guiManager;

    public BackupAdminCommand(WorldBackupPlugin plugin, PluginConfig config,
                              BackupEngine backupEngine, GuiManager guiManager) {
        this.plugin = plugin;
        this.config = config;
        this.backupEngine = backupEngine;
        this.guiManager = guiManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("backup.admin")) {
            MsgUtil.error(sender, "你没有权限执行此操作。");
            return true;
        }

        if (args.length == 0) {
            if (sender instanceof Player) {
                guiManager.openMain((Player) sender);
                MsgUtil.info(sender, "已打开备份管理菜单。");
            } else {
                sendHelp(sender);
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload":
            case "重载":
                try {
                    // 修复 #11：统一走 plugin.reload()，确保聊天/GUI 会话一并清理
                    plugin.reload();
                    MsgUtil.success(sender, "配置已重载，所有设置已生效。");
                } catch (Throwable t) {
                    MsgUtil.error(sender, "重载失败: " + t.getMessage());
                    plugin.getLogger().warning("重载配置失败: " + t.getMessage());
                }
                break;

            case "on":
            case "开启":
                config.set("general.enabled", true);
                backupEngine.startScheduler();
                MsgUtil.success(sender, "自动备份已开启，间隔 "
                        + config.getIntervalMinutes() + " 分钟。");
                break;

            case "off":
            case "关闭":
                config.set("general.enabled", false);
                backupEngine.cancelScheduler();
                MsgUtil.warn(sender, "自动备份已关闭。");
                break;

            case "clean":
            case "清理":
                MsgUtil.info(sender, "正在异步清理旧备份...");
                SchedulerBridge.runAsync(plugin, task -> {
                    int removed = backupEngine.cleanNow();
                    SchedulerBridge.runGlobal(plugin, () ->
                            MsgUtil.success(sender, "清理完成，删除了 " + removed + " 个旧备份。"));
                });
                break;

            case "help":
            case "帮助":
            case "?":
                sendHelp(sender);
                break;

            default:
                MsgUtil.error(sender, "未知子命令: " + args[0]
                        + "，使用 &e/backupadmin help &7查看帮助。");
                break;
        }
        return true;
    }

    private void sendHelp(CommandSender sender) {
        MsgUtil.title(sender, "┃ 世界备份管理命令");
        MsgUtil.raw(sender, "  &e/backupadmin &7| 打开管理菜单");
        MsgUtil.raw(sender, "  &e/backupadmin reload &7| 重载配置文件");
        MsgUtil.raw(sender, "  &e/backupadmin on &7| 开启自动备份");
        MsgUtil.raw(sender, "  &e/backupadmin off &7| 关闭自动备份");
        MsgUtil.raw(sender, "  &e/backupadmin clean &7| 立即清理旧备份");
        MsgUtil.info(sender, "┃ 更多设置请通过 &e/backup &7图形界面操作。");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> options = Arrays.asList("reload", "on", "off", "clean", "help");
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
