package com.backup.config;

import com.backup.WorldBackupPlugin;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Level;

/**
 * 配置管理类：封装 config.yml 的所有读写，并提供类型安全的访问器。
 * 所有修改立即写回磁盘（saveConfig），保证 GUI 修改后掉电不丢失。
 */
public final class PluginConfig {

    private final WorldBackupPlugin plugin;
    private FileConfiguration config;

    public PluginConfig(WorldBackupPlugin plugin) {
        this.plugin = plugin;
        load();
    }

    public void load() {
        plugin.saveDefaultConfig();
        plugin.reloadConfig();
        this.config = plugin.getConfig();
        // 补齐低版本中缺失的配置项
        applyDefaults();
    }

    /** 为旧版本配置文件补齐新增的默认值 */
    private void applyDefaults() {
        boolean changed = false;
        changed |= setIfAbsent("general.enabled", true);
        changed |= setIfAbsent("general.language", "zh_CN");
        changed |= setIfAbsent("general.debug", false);
        changed |= setIfAbsent("schedule.interval-minutes", 30);
        changed |= setIfAbsent("schedule.backup-on-startup", false);
        changed |= setIfAbsent("schedule.initial-delay-seconds", 60);
        changed |= setIfAbsent("schedule.skip-when-empty", false);
        changed |= setIfAbsent("schedule.align-to-clock", false);
        changed |= setIfAbsent("content.include-worlds", true);
        changed |= setIfAbsent("content.worlds", Collections.emptyList());
        changed |= setIfAbsent("content.include-plugins", false);
        changed |= setIfAbsent("content.include-root-config", true);
        changed |= setIfAbsent("content.extra-folders", Collections.emptyList());
        changed |= setIfAbsent("storage.folder", "plugins/WorldBackup/backups");
        changed |= setIfAbsent("storage.name-prefix", "backup_");
        changed |= setIfAbsent("storage.time-format", "yyyy-MM-dd_HH-mm-ss");
        changed |= setIfAbsent("storage.verify-archive", true);
        changed |= setIfAbsent("storage.atomic-write", true);
        changed |= setIfAbsent("storage.write-manifest", true);
        changed |= setIfAbsent("compression.level", 6);
        changed |= setIfAbsent("compression.skip-compressed", true);
        changed |= setIfAbsent("compression.buffer-kb", 64);
        changed |= setIfAbsent("compression.threads", 0);
        changed |= setIfAbsent("retention.keep-count", 10);
        changed |= setIfAbsent("retention.keep-days", 0);
        changed |= setIfAbsent("retention.auto-clean", true);
        changed |= setIfAbsent("notification.broadcast", true);
        changed |= setIfAbsent("notification.notify-sender", true);
        changed |= setIfAbsent("notification.sound", true);
        if (changed) {
            save();
        }
    }

    private boolean setIfAbsent(String path, Object value) {
        if (!config.contains(path)) {
            config.set(path, value);
            return true;
        }
        return false;
    }

    public void save() {
        try {
            plugin.saveConfig();
        } catch (Throwable t) {
            plugin.getLogger().log(Level.SEVERE, "保存配置文件失败", t);
        }
    }

    public FileConfiguration raw() {
        return config;
    }

    // ============ 通用读写（供 GUI 使用） ============

    public Object get(String path) {
        return config.get(path);
    }

    public void set(String path, Object value) {
        config.set(path, value);
        save();
    }

    // ============ general ============

    public boolean isEnabled() { return config.getBoolean("general.enabled", true); }
    public String getLanguage() { return config.getString("general.language", "zh_CN"); }
    public boolean isDebug() { return config.getBoolean("general.debug", false); }

    // ============ schedule ============

    public int getIntervalMinutes() {
        return Math.max(1, config.getInt("schedule.interval-minutes", 30));
    }

    public boolean isBackupOnStartup() { return config.getBoolean("schedule.backup-on-startup", false); }

    public int getInitialDelaySeconds() {
        return Math.max(0, config.getInt("schedule.initial-delay-seconds", 60));
    }

    public boolean isSkipWhenEmpty() { return config.getBoolean("schedule.skip-when-empty", false); }
    public boolean isAlignToClock() { return config.getBoolean("schedule.align-to-clock", false); }

    // ============ content ============

    public boolean isIncludeWorlds() { return config.getBoolean("content.include-worlds", true); }

    public List<String> getWorlds() {
        List<String> list = config.getStringList("content.worlds");
        return new ArrayList<>(list);
    }

    public boolean isIncludePlugins() { return config.getBoolean("content.include-plugins", false); }
    public boolean isIncludeRootConfig() { return config.getBoolean("content.include-root-config", true); }

    public List<String> getExtraFolders() {
        return new ArrayList<>(config.getStringList("content.extra-folders"));
    }

    // ============ storage ============

    public String getFolder() {
        String s = config.getString("storage.folder", "plugins/WorldBackup/backups");
        return (s == null || s.trim().isEmpty()) ? "plugins/WorldBackup/backups" : s.trim();
    }

    public String getNamePrefix() {
        String s = config.getString("storage.name-prefix", "backup_");
        return s == null ? "backup_" : s;
    }

    public String getTimeFormat() {
        String s = config.getString("storage.time-format", "yyyy-MM-dd_HH-mm-ss");
        return (s == null || s.trim().isEmpty()) ? "yyyy-MM-dd_HH-mm-ss" : s;
    }

    public boolean isVerifyArchive() { return config.getBoolean("storage.verify-archive", true); }
    public boolean isAtomicWrite() { return config.getBoolean("storage.atomic-write", true); }
    public boolean isWriteManifest() { return config.getBoolean("storage.write-manifest", true); }

    // ============ compression ============

    public int getLevel() {
        return Math.max(0, Math.min(9, config.getInt("compression.level", 6)));
    }

    public boolean isSkipCompressed() { return config.getBoolean("compression.skip-compressed", true); }

    public int getBufferKb() {
        return Math.max(16, Math.min(4096, config.getInt("compression.buffer-kb", 64)));
    }

    public int getThreads() {
        return Math.max(0, config.getInt("compression.threads", 0));
    }

    // ============ retention ============

    public int getKeepCount() { return Math.max(0, config.getInt("retention.keep-count", 10)); }
    public int getKeepDays() { return Math.max(0, config.getInt("retention.keep-days", 0)); }
    public boolean isAutoClean() { return config.getBoolean("retention.auto-clean", true); }

    // ============ notification ============

    public boolean isBroadcast() { return config.getBoolean("notification.broadcast", true); }
    public boolean isNotifySender() { return config.getBoolean("notification.notify-sender", true); }
    public boolean isSound() { return config.getBoolean("notification.sound", true); }

    /** 计算自动备份间隔的 tick 数（20 tick = 1 秒） */
    public long getIntervalTicks() {
        return Math.max(20L, (long) getIntervalMinutes() * 60L * 20L);
    }

    /** 解析备份目录（相对路径基于服务端根目录） */
    public File resolveBackupFolder() {
        File folder = new File(getFolder());
        if (!folder.isAbsolute()) {
            // 修复 #13：逐层判 null，避免 dataFolder 层级不足时的 NPE
            File data = plugin.getDataFolder();
            File plugins = data == null ? null : data.getParentFile();
            File root = plugins == null ? null : plugins.getParentFile();
            if (root == null) {
                root = new File(".").getAbsoluteFile();
            }
            folder = new File(root, getFolder());
        }
        return folder;
    }
}
