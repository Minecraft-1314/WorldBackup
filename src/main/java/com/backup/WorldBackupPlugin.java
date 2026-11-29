package com.backup;

import com.backup.command.BackupAdminCommand;
import com.backup.command.BackupCommand;
import com.backup.config.PluginConfig;
import com.backup.core.BackupEngine;
import com.backup.gui.GuiManager;
import com.backup.listener.ChatInputListener;
import com.backup.listener.GuiListener;
import com.backup.util.MsgUtil;
import com.backup.util.SchedulerBridge;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Level;

/**
 * WorldBackup —— 高性能世界存档备份插件（Folia 26.3 / Java 25）。
 *
 * <p>核心特性：
 * <ul>
 *   <li>全局区域线程保存世界，异步线程流式压缩，绝不阻塞服务器主线程；</li>
 *   <li>ZIP64 支持超大世界存档（&gt;4GB），流式写入不占用大量内存；</li>
 *   <li>智能跳过已压缩文件（jar/png/zip 等），DEFLATE 与 STORED 混合策略；</li>
 *   <li>原子写入 + CRC 完整性校验，杜绝损坏备份；</li>
 *   <li>全套 GUI 与中文命令，所有配置可在游戏内修改。</li>
 * </ul>
 */
public final class WorldBackupPlugin extends JavaPlugin {

    private PluginConfig config;
    private BackupEngine backupEngine;
    private GuiManager guiManager;
    private ChatInputListener chatInputListener;

    @Override
    public void onEnable() {
        try {
            // 初始化配置
            config = new PluginConfig(this);

            // 初始化核心引擎
            backupEngine = new BackupEngine(this, config);

            // 初始化 GUI 管理器
            guiManager = new GuiManager(this, config, backupEngine);
            chatInputListener = new ChatInputListener(this, config, guiManager);

            // 注册命令
            registerCommands();

            // 注册事件监听器（Folia 下 Bukkit 事件系统完全兼容）
            Bukkit.getPluginManager().registerEvents(new GuiListener(this, guiManager), this);
            Bukkit.getPluginManager().registerEvents(chatInputListener, this);

            getLogger().info("========================================");
            getLogger().info("  WorldBackup 世界备份插件已启用");
            getLogger().info("  版本: " + getDescription().getVersion());
            getLogger().info("  核心: " + Bukkit.getServer().getVersion());
            getLogger().info("  调度模式: " + (SchedulerBridge.isFolia() ? "Folia 区域调度" : "Bukkit 传统调度"));
            getLogger().info("  自动备份间隔: " + config.getIntervalMinutes() + " 分钟");
            getLogger().info("  指令: /backup (别名 /世界备份, /wb)");
            getLogger().info("========================================");

            // 启动调度（延迟到首次 tick，保证世界加载完成）
            SchedulerBridge.runGlobalDelayed(this, () -> {
                backupEngine.startScheduler();
                if (config.isBackupOnStartup()) {
                    backupEngine.triggerBackup(null, false);
                }
            }, 20L);

        } catch (Throwable t) {
            getLogger().log(Level.SEVERE, "插件启用失败，请检查配置与依赖", t);
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    @Override
    public void onDisable() {
        try {
            if (backupEngine != null) {
                backupEngine.cancelScheduler();
            }
            if (chatInputListener != null) {
                chatInputListener.cancelAll();
            }
            if (guiManager != null) {
                guiManager.closeAllGuis();
            }
            getLogger().info("WorldBackup 已安全停用。");
        } catch (Throwable t) {
            getLogger().log(Level.WARNING, "停用时发生异常", t);
        }
    }

    private void registerCommands() {
        PluginCommand main = getCommand("backup");
        if (main != null) {
            BackupCommand cmd = new BackupCommand(this, config, backupEngine, guiManager);
            main.setExecutor(cmd);
            main.setTabCompleter(cmd);
        } else {
            getLogger().warning("未能注册 /backup 命令，请检查 plugin.yml");
        }

        PluginCommand admin = getCommand("backupadmin");
        if (admin != null) {
            BackupAdminCommand cmd = new BackupAdminCommand(this, config, backupEngine, guiManager);
            admin.setExecutor(cmd);
            admin.setTabCompleter(cmd);
        } else {
            getLogger().warning("未能注册 /backupadmin 命令，请检查 plugin.yml");
        }
    }

    /** 重载配置（供命令/GUI 调用） */
    public void reload() {
        config.load();
        backupEngine.cancelScheduler();
        // 修复 #11：reload 时清理残留的聊天输入与 GUI 会话，避免引用旧状态
        if (chatInputListener != null) {
            chatInputListener.cancelAll();
        }
        if (guiManager != null) {
            guiManager.closeAllGuis();
        }
        backupEngine.startScheduler();
        getLogger().info("配置已重新加载。");
    }

    public PluginConfig getPluginConfig() {
        return config;
    }

    public BackupEngine getBackupEngine() {
        return backupEngine;
    }

    public GuiManager getGuiManager() {
        return guiManager;
    }

    public ChatInputListener getChatInputListener() {
        return chatInputListener;
    }

    /** 给控制台也发送一条彩色消息（用于远程查看） */
    public void log(String message) {
        getLogger().info(message.replace('&', '§'));
    }
}
