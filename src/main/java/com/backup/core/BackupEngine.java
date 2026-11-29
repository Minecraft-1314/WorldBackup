package com.backup.core;

import com.backup.WorldBackupPlugin;
import com.backup.config.PluginConfig;
import com.backup.util.MsgUtil;
import com.backup.util.SchedulerBridge;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.zip.*;

/**
 * 备份核心引擎。
 *
 * <p>流程：全局区域线程保存世界 → 异步线程流式压缩（ZIP64）→ 校验 → 清理旧备份 → 全局区域线程广播结果。
 * 核心原则：任何 Bukkit API（世界/玩家）只在全局区域线程访问；磁盘 IO 全部异步执行。</p>
 */
public final class BackupEngine {

    /** 不参与备份的目录（相对服务端根目录）与文件（大小写不敏感） */
    private static final Set<String> EXCLUDED_DIRS = new HashSet<>(Arrays.asList(
            "plugins/worldbackup/backups",
            "cache", "logs", "libraries", ".paper", "versions",
            "craftengine", ".gradle"
    ));

    private static final Set<String> EXCLUDED_FILES = new HashSet<>(Arrays.asList(
            "world.zip", "start.zip", "folia-26.3-29.zip", "server-icon.png",
            "banned-ips.json", "banned-players.json", "usercache.json"
    ));

    /** 已知高熵（已压缩）文件扩展名，使用 STORED 直接存储以节省 CPU */
    private static final Set<String> COMPRESSED_EXT = new HashSet<>(Arrays.asList(
            "jar", "zip", "gz", "tgz", "bz2", "xz", "7z", "rar", "zst",
            "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico",
            "mp3", "ogg", "wav", "flac", "mp4", "webm", "mkv", "mov",
            "pdf", "db", "sqlite", "mdbx", "dat", "bin", "class"
    ));

    private final WorldBackupPlugin plugin;
    private final PluginConfig config;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile ScheduledTask schedulerTask;
    private volatile long lastBackupStart = 0L;
    private volatile long lastBackupDuration = 0L;
    private volatile String lastBackupFile = "";
    private volatile String lastResult = "尚未备份";

    /** 当前正在备份的进度描述（供 GUI 显示） */
    private volatile String progress = "空闲";

    public BackupEngine(WorldBackupPlugin plugin, PluginConfig config) {
        this.plugin = plugin;
        this.config = config;
    }

    public boolean isRunning() {
        return running.get();
    }

    public String getProgress() {
        return progress;
    }

    public String getLastResult() {
        return lastResult;
    }

    public long getLastBackupStart() {
        return lastBackupStart;
    }

    public long getLastBackupDuration() {
        return lastBackupDuration;
    }

    // ==================== 调度 ====================

    /** 启动自动备份调度 */
    public void startScheduler() {
        cancelScheduler();
        if (!config.isEnabled()) {
            return;
        }
        long intervalTicks = config.getIntervalTicks();
        long initialDelayTicks;
        if (config.isAlignToClock()) {
            // 真实时钟对齐：下一次触发点 = 距离当前时间最近的 N 分钟整点边界。
            // 例如每 30 分钟，则在 HH:00 与 HH:30 触发，与服务器何时重启无关。
            long now = System.currentTimeMillis();
            long intervalMs = config.getIntervalMinutes() * 60_000L;
            long delayMs = intervalMs - (now % intervalMs);
            initialDelayTicks = Math.max(20L, delayMs / 50L);
        } else {
            initialDelayTicks = Math.max(20L, (long) config.getInitialDelaySeconds() * 20L);
        }
        try {
            schedulerTask = Bukkit.getServer().getGlobalRegionScheduler().runAtFixedRate(
                    plugin,
                    task -> {
                        if (!config.isEnabled()) {
                            return;
                        }
                        if (config.isSkipWhenEmpty() && Bukkit.getOnlinePlayers().isEmpty()) {
                            return;
                        }
                        triggerBackup(null, false);
                    },
                    initialDelayTicks,
                    intervalTicks
            );
            plugin.getLogger().info("自动备份已启动：每 " + config.getIntervalMinutes()
                    + " 分钟一次，首次延迟 " + config.getInitialDelaySeconds() + " 秒。"
                    + (SchedulerBridge.isFolia() ? "（Folia 全局区域调度）" : ""));
        } catch (Throwable t) {
            plugin.getLogger().log(Level.SEVERE, "启动自动备份调度失败", t);
        }
    }

    public void cancelScheduler() {
        ScheduledTask task = schedulerTask;
        if (task != null) {
            try {
                task.cancel();
            } catch (Throwable ignored) {
            }
            schedulerTask = null;
        }
    }

    // ==================== 备份触发 ====================

    /**
     * 触发一次备份。
     * @param initiator 发起者（可为 null，表示自动备份）
     * @param manual 是否手动触发
     * @return true 表示已开始，false 表示已有备份在进行中
     */
    public boolean triggerBackup(CommandSender initiator, boolean manual) {
        if (!running.compareAndSet(false, true)) {
            if (initiator != null && config.isNotifySender()) {
                MsgUtil.warn(initiator, "当前已有备份任务正在执行，请稍后再试。");
            }
            return false;
        }

        lastBackupStart = System.currentTimeMillis();
        progress = "正在保存世界数据...";
        final long startTime = lastBackupStart;

        if (initiator != null && config.isNotifySender()) {
            MsgUtil.info(initiator, "备份任务已启动，正在保存世界数据，请稍候...");
        }

        // 阶段一：全局区域线程 —— 保存世界与玩家数据，收集世界文件夹
        // 修复 #10：调度本身若抛异常，必须回滚 running 标志，否则永久卡死拒绝后续备份。
        try {
            SchedulerBridge.runGlobal(plugin, () -> {
                final List<File> worldFolders = new ArrayList<>();
                try {
                    // 保存所有玩家数据
                    try {
                        Bukkit.savePlayers();
                    } catch (Throwable t) {
                        logDebug("保存玩家数据失败（可忽略）: " + t.getMessage());
                    }
                    // 保存所有世界（Folia 要求在全局区域线程执行）
                    for (World world : Bukkit.getWorlds()) {
                        try {
                            worldFolders.add(world.getWorldFolder().getCanonicalFile());
                            world.save();
                            logDebug("已保存世界: " + world.getName());
                        } catch (Throwable t) {
                            plugin.getLogger().log(Level.WARNING, "保存世界 " + world.getName() + " 失败", t);
                        }
                    }
                } catch (Throwable t) {
                    plugin.getLogger().log(Level.SEVERE, "收集世界数据失败", t);
                }

                // 阶段二：异步线程 —— 纯文件 IO 与压缩
                try {
                    SchedulerBridge.runAsync(plugin, ignored -> {
                        BackupResult result = performBackupAsync(worldFolders, startTime);
                        finishBackup(result, initiator, manual, startTime);
                    });
                } catch (Throwable t) {
                    plugin.getLogger().log(Level.SEVERE, "提交异步备份任务失败", t);
                    running.set(false);
                    progress = "空闲";
                    lastResult = "失败: 提交异步任务异常 - " + t.getMessage();
                }
            });
        } catch (Throwable t) {
            plugin.getLogger().log(Level.SEVERE, "提交全局保存任务失败", t);
            running.set(false);
            progress = "空闲";
            lastResult = "失败: 提交保存任务异常 - " + t.getMessage();
        }

        return true;
    }

    // ==================== 异步压缩主体 ====================

    private BackupResult performBackupAsync(List<File> worldFolders, long startTime) {
        File root;
        try {
            // 修复 #13：逐层判 null，避免层级不足导致 NPE
            File data = plugin.getDataFolder();
            File plugins = data == null ? null : data.getParentFile();
            File serverRoot = plugins == null ? null : plugins.getParentFile();
            if (serverRoot == null) {
                serverRoot = new File(".").getAbsoluteFile();
            }
            root = serverRoot.getCanonicalFile();
        } catch (IOException e) {
            return BackupResult.fail("无法解析服务端根目录: " + e.getMessage());
        }
        File backupDir = config.resolveBackupFolder();
        try {
            backupDir = backupDir.getCanonicalFile();
        } catch (IOException ignored) {
        }

        // 修复 #2：时间格式由用户配置，必须 sanitize 并校验边界，防止路径穿越
        String stamp;
        try {
            stamp = sanitize(new SimpleDateFormat(config.getTimeFormat()).format(new Date(startTime)));
        } catch (Throwable t) {
            return BackupResult.fail("时间格式无效: " + t.getMessage());
        }
        if (stamp.isEmpty()) {
            stamp = "backup";
        }
        String fileName = sanitize(config.getNamePrefix()) + stamp + ".zip";
        File target = new File(backupDir, fileName);
        File temp = new File(backupDir, fileName + ".tmp");
        if (!isUnder(target, backupDir) || !isUnder(temp, backupDir)) {
            return BackupResult.fail("备份文件名非法（路径越界）");
        }

        try {
            if (!backupDir.exists() && !backupDir.mkdirs()) {
                return BackupResult.fail("无法创建备份目录: " + backupDir.getAbsolutePath());
            }

            // 收集所有要备份的文件（排除自身与缓存）
            progress = "正在扫描文件...";
            List<FileEntry> entries = collectEntries(root, backupDir, worldFolders);
            if (entries.isEmpty()) {
                return BackupResult.fail("没有找到任何可备份的文件");
            }
            long totalBytes = 0L;
            for (FileEntry e : entries) {
                totalBytes += e.size;
            }

            progress = "正在压缩 " + entries.size() + " 个文件...";
            logDebug("开始压缩: " + entries.size() + " 个文件, 共 " + formatSize(totalBytes));

            // 原子写入：先写 .tmp
            int level = config.getLevel();
            int bufferSize = config.getBufferKb() * 1024;
            boolean skipCompressed = config.isSkipCompressed();

            try (OutputStream fos = new BufferedOutputStream(
                            new FileOutputStream(temp), bufferSize);
                 ZipOutputStream zos = new ZipOutputStream(fos, java.nio.charset.StandardCharsets.UTF_8)) {
                zos.setLevel(level);
                zos.setMethod(ZipOutputStream.DEFLATED);
                byte[] buffer = new byte[bufferSize];
                int written = 0;
                // 去重：extra-folders / worlds 列表可能与已收集的目录重叠，
                // 同一 ZIP 路径 putNextEntry 两次会抛 duplicate entry 使整个备份失败。
                Set<String> writtenPaths = new HashSet<>();
                for (FileEntry entry : entries) {
                    if (!entry.file.isFile() || !entry.file.exists()) {
                        continue;
                    }
                    if (!writtenPaths.add(entry.path)) {
                        logDebug("跳过重复路径: " + entry.path);
                        continue;
                    }
                    ZipEntry ze = new ZipEntry(entry.path);
                    ze.setTime(entry.file.lastModified());
                    // 已压缩文件（jar/png/zip 等）：临时把压缩级别切到 0，
                    // Deflater 以"不压缩"模式透传数据。相比 ZIP STORED 模式，
                    // 这种方式不要求预先声明 size/CRC —— 即使文件在异步压缩阶段
                    // 被服务器写入而改变，ZipOutputStream 也会自动计算并写入
                    // 正确的 size/CRC，绝不会产生损坏的压缩包；CPU 消耗与 STORED
                    // 一样低（Deflater level 0 几乎不做事）。
                    boolean passthrough = skipCompressed && isCompressed(entry.file.getName());
                    zos.setLevel(passthrough ? 0 : level);
                    zos.putNextEntry(ze);
                    try (InputStream in = new BufferedInputStream(
                            new FileInputStream(entry.file), bufferSize)) {
                        int len;
                        while ((len = in.read(buffer)) != -1) {
                            zos.write(buffer, 0, len);
                        }
                    }
                    zos.closeEntry();
                    written++;
                    if (written % 200 == 0) {
                        progress = "正在压缩 " + written + "/" + entries.size() + " 个文件...";
                    }
                }
                zos.setLevel(level);
            }

            // 校验完整性
            if (config.isVerifyArchive()) {
                progress = "正在校验压缩包完整性...";
                if (!verifyZip(temp)) {
                    deleteQuietly(temp);
                    return BackupResult.fail("压缩包校验失败，备份已丢弃");
                }
            }

            // 原子改名；文件系统不支持 ATOMIC_MOVE 时降级为普通 REPLACE_EXISTING 移动
            // 修复 #6：不再先 delete 目标（避免目标消失窗口），用 REPLACE_EXISTING 覆盖。
            if (config.isAtomicWrite()) {
                try {
                    Files.move(temp.toPath(), target.toPath(),
                            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    logDebug("文件系统不支持原子移动，降级为普通覆盖: " + e.getMessage());
                    Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } else {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }

            // 写入清单
            if (config.isWriteManifest()) {
                writeManifest(target, entries, startTime);
            }

            // 清理旧备份
            if (config.isAutoClean()) {
                progress = "正在清理旧备份...";
                cleanOldBackups(backupDir);
            }

            long size = target.length();
            logDebug("备份完成: " + fileName + " (" + formatSize(size) + ")");
            return BackupResult.success(target, entries.size(), totalBytes, size);

        } catch (Throwable t) {
            plugin.getLogger().log(Level.SEVERE, "备份过程中发生异常", t);
            deleteQuietly(temp);
            return BackupResult.fail("备份异常: " + t.getMessage());
        }
    }

    // ==================== 文件收集 ====================

    private List<FileEntry> collectEntries(File root, File backupDir, List<File> worldFolders) {
        List<FileEntry> result = new ArrayList<>();
        Set<String> roots = new HashSet<>();
        // 修复 #3：世界文件夹来自 Bukkit，canonical 后仍需在 root 边界内，防止 Zip Slip
        for (File f : worldFolders) {
            if (f != null && f.exists() && isUnder(f, root) && !isUnder(f, backupDir)) {
                roots.add(f.getAbsolutePath());
            }
        }

        // 世界文件夹
        if (config.isIncludeWorlds()) {
            List<String> specified = config.getWorlds();
            if (!specified.isEmpty()) {
                for (String name : specified) {
                    File dir = resolveWithinRoot(root, name);
                    if (dir != null && dir.exists() && dir.isDirectory()
                            && !isUnder(dir, backupDir)) {
                        roots.add(dir.getAbsolutePath());
                    }
                }
            }
            for (String path : roots) {
                File dir = new File(path);
                if (dir.exists()) {
                    collectDirectory(dir, root, backupDir, result);
                }
            }
        } else if (!config.getWorlds().isEmpty()) {
            for (String name : config.getWorlds()) {
                File dir = resolveWithinRoot(root, name);
                if (dir != null && dir.exists() && dir.isDirectory() && !isUnder(dir, backupDir)) {
                    collectDirectory(dir, root, backupDir, result);
                }
            }
        }

        // 插件文件夹
        if (config.isIncludePlugins()) {
            File plugins = new File(root, "plugins");
            if (plugins.exists()) {
                collectDirectory(plugins, root, backupDir, result);
            }
        }

        // 根目录配置文件
        // 修复 #1：即使 backupDir 位于 root 下且包含 .txt 清单文件，也按 canonical 边界排除
        if (config.isIncludeRootConfig()) {
            File[] files = root.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (!f.isFile() || isExcludedFile(f) || isUnder(f, backupDir)) {
                        continue;
                    }
                    String lower = f.getName().toLowerCase(Locale.ROOT);
                    if (lower.endsWith(".yml") || lower.endsWith(".yaml") || lower.endsWith(".json")
                            || lower.endsWith(".properties") || lower.endsWith(".txt")) {
                        addEntry(f, f.getName(), result);
                    }
                }
            }
        }

        // 额外文件夹（允许绝对路径，但必须可解析且不在备份目录内）
        for (String folder : config.getExtraFolders()) {
            File f = new File(folder);
            if (!f.isAbsolute()) {
                f = new File(root, folder);
            }
            try {
                f = f.getCanonicalFile();
            } catch (IOException ignored) {
            }
            if (f.exists() && !isUnder(f, backupDir)) {
                if (f.isDirectory()) {
                    collectDirectory(f, root, backupDir, result);
                } else {
                    addEntry(f, f.getName(), result);
                }
            }
        }

        return result;
    }

    /**
     * 把用户配置的名称解析为 root 下的规范化路径；若含 "../" 逃出 root 则返回 null。
     * 修复 #3：阻止 Zip Slip 与越界读取。
     */
    private File resolveWithinRoot(File root, String name) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        try {
            File f = new File(root, name).getCanonicalFile();
            return isUnder(f, root) ? f : null;
        } catch (IOException e) {
            return null;
        }
    }

    private void collectDirectory(File dir, File root, File backupDir, List<FileEntry> result) {
        try {
            Files.walkFileTree(dir.toPath(), new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes attrs) {
                    File fd = d.toFile();
                    if (isExcludedDir(fd, root, backupDir)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path p, BasicFileAttributes attrs) {
                    File f = p.toFile();
                    // 修复 #1：canonical 边界判断，任何情况下都不把备份目录内的文件写入 zip
                    if (!f.isFile() || isExcludedFile(f) || isUnder(f, backupDir)) {
                        return FileVisitResult.CONTINUE;
                    }
                    // 计算 zip 内相对路径（相对服务端根目录）
                    String rel = getRelativePath(root, f);
                    addEntry(f, rel, result);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path p, IOException e) {
                    logDebug("无法读取文件 " + p + ": " + e.getMessage());
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "扫描目录失败: " + dir, t);
        }
    }

    private void addEntry(File f, String path, List<FileEntry> result) {
        if (path == null || path.isEmpty()) {
            return;
        }
        String normalized = path.replace('\\', '/');
        // 修复 #3：防御性拒绝 Zip Slip 条目。
        // 注意：只拒绝「路径段恰好等于 ..」，不能用 contains("..")，否则会误杀
        // map..db 这类 Windows 合法文件名。
        if (normalized.startsWith("/") || normalized.matches("^[A-Za-z]:.*")) {
            logDebug("拒绝非法 ZIP 条目路径: " + path);
            return;
        }
        for (String segment : normalized.split("/")) {
            if ("..".equals(segment)) {
                logDebug("拒绝含上级目录跳转的 ZIP 条目路径: " + path);
                return;
            }
        }
        result.add(new FileEntry(f, normalized, f.length()));
    }

    private String getRelativePath(File root, File file) {
        try {
            Path rel = root.toPath().relativize(file.toPath());
            String s = rel.toString().replace('\\', '/');
            return s.isEmpty() ? file.getName() : s;
        } catch (Throwable t) {
            return file.getName();
        }
    }

    private boolean isExcludedDir(File dir, File root, File backupDir) {
        String path = getRelativePath(root, dir).toLowerCase(Locale.ROOT);
        String abs = dir.getAbsolutePath();
        if (abs.equals(backupDir.getAbsolutePath()) || isUnder(dir, backupDir)) {
            return true;
        }
        for (String ex : EXCLUDED_DIRS) {
            if (path.equals(ex) || path.startsWith(ex + "/") || path.endsWith("/" + ex)) {
                return true;
            }
        }
        return false;
    }

    private boolean isExcludedFile(File f) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        if (EXCLUDED_FILES.contains(name)) {
            return true;
        }
        if (name.endsWith(".tmp") || name.endsWith(".lock") || name.endsWith(".lck")) {
            return true;
        }
        // 跳过已有的备份 zip（防止嵌套备份）
        if (name.startsWith(sanitize(config.getNamePrefix())) && name.endsWith(".zip")) {
            return true;
        }
        return false;
    }

    private boolean isUnder(File child, File parent) {
        try {
            Path c = child.toPath().toAbsolutePath().normalize();
            Path p = parent.toPath().toAbsolutePath().normalize();
            return c.startsWith(p);
        } catch (Throwable t) {
            return false;
        }
    }

    // ==================== 校验 / 清理 / 清单 ====================

    private boolean verifyZip(File zip) {
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))) {
            byte[] buf = new byte[8192];
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                long size = 0L;
                CRC32 crc = new CRC32();
                int len;
                while ((len = zis.read(buf)) != -1) {
                    crc.update(buf, 0, len);
                    size += len;
                }
                if (entry.getSize() >= 0 && size != entry.getSize()) {
                    return false;
                }
                if (entry.getCrc() >= 0 && crc.getValue() != entry.getCrc()) {
                    return false;
                }
            }
            return true;
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "校验压缩包失败: " + t.getMessage());
            return false;
        }
    }

    private void writeManifest(File zip, List<FileEntry> entries, long startTime) {
        File manifest = new File(zip.getParentFile(), zip.getName() + ".manifest.txt");
        try (PrintWriter pw = new PrintWriter(new OutputStreamWriter(
                new FileOutputStream(manifest), java.nio.charset.StandardCharsets.UTF_8))) {
            pw.println("WorldBackup 备份清单");
            pw.println("========================================");
            pw.println("备份时间: " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date(startTime)));
            pw.println("文件数量: " + entries.size());
            pw.println("压缩级别: " + config.getLevel());
            pw.println("跳过已压缩文件: " + config.isSkipCompressed());
            pw.println("插件版本: " + plugin.getDescription().getVersion());
            pw.println("========================================");
            for (FileEntry e : entries) {
                pw.println(e.path + "  (" + e.size + " bytes)");
            }
        } catch (Throwable t) {
            logDebug("写入清单失败: " + t.getMessage());
        }
    }

    /**
     * 供管理命令调用：立即清理所有过期/超额备份，返回删除数量。
     * 设计为异步线程执行（由调用方调度）。
     */
    public int cleanNow() {
        File backupDir = config.resolveBackupFolder();
        if (backupDir == null || !backupDir.exists()) {
            return 0;
        }
        File[] files = backupDir.listFiles((dir, name) -> name.endsWith(".zip"));
        if (files == null || files.length == 0) {
            return 0;
        }
        List<File> sorted = new ArrayList<>(Arrays.asList(files));
        sorted.sort(Comparator.comparingLong(File::lastModified));
        int keepCount = config.getKeepCount();
        int keepDays = config.getKeepDays();
        long cutoff = System.currentTimeMillis() - (long) keepDays * 24L * 60L * 60L * 1000L;
        int deleted = 0;
        for (int i = 0; i < sorted.size(); i++) {
            File f = sorted.get(i);
            boolean tooOld = keepDays > 0 && f.lastModified() < cutoff;
            boolean excess = keepCount > 0 && (i < sorted.size() - keepCount);
            if (tooOld || excess) {
                if (deleteQuietly(f)) {
                    deleted++;
                    File manifest = new File(backupDir, f.getName() + ".manifest.txt");
                    if (manifest.exists()) {
                        deleteQuietly(manifest);
                    }
                }
            }
        }
        if (deleted > 0) {
            logDebug("手动清理删除了 " + deleted + " 个旧备份。");
        }
        return deleted;
    }

    private void cleanOldBackups(File backupDir) {
        if (backupDir == null || !backupDir.exists()) {
            return;
        }
        File[] files = backupDir.listFiles((dir, name) -> name.endsWith(".zip"));
        if (files == null || files.length == 0) {
            return;
        }
        // 只按 zip 备份计数（manifest 随其 zip 一起删除），按时间从旧到新
        List<File> sorted = new ArrayList<>(Arrays.asList(files));
        sorted.sort(Comparator.comparingLong(File::lastModified));
        int keepCount = config.getKeepCount();
        int keepDays = config.getKeepDays();
        long cutoff = System.currentTimeMillis() - (long) keepDays * 24L * 60L * 60L * 1000L;
        int deleted = 0;

        for (int i = 0; i < sorted.size(); i++) {
            File f = sorted.get(i);
            boolean tooOld = keepDays > 0 && f.lastModified() < cutoff;
            boolean excess = keepCount > 0 && (i < sorted.size() - keepCount);
            if (tooOld || excess) {
                if (deleteQuietly(f)) {
                    deleted++;
                    logDebug("已删除旧备份: " + f.getName());
                    File manifest = new File(backupDir, f.getName() + ".manifest.txt");
                    if (manifest.exists()) {
                        deleteQuietly(manifest);
                    }
                }
            }
        }
        if (deleted > 0) {
            plugin.getLogger().info("已清理 " + deleted + " 个旧备份文件。");
        }
    }

    // ==================== 完成回调 ====================

    private void finishBackup(BackupResult result, CommandSender initiator,
                              boolean manual, long startTime) {
        running.set(false);
        lastBackupDuration = System.currentTimeMillis() - startTime;
        progress = "空闲";

        if (result.success) {
            lastBackupFile = result.file == null ? "" : result.file.getName();
            lastResult = "成功: " + lastBackupFile + " (" + formatSize(result.archiveSize) + ")";
        } else {
            lastResult = "失败: " + result.message;
        }

        final BackupResult r = result;
        SchedulerBridge.runGlobal(plugin, () -> {
            // 通知发起者
            if (initiator != null && config.isNotifySender()) {
                if (r.success) {
                    MsgUtil.success(initiator, "备份完成！文件: " + r.file.getName()
                            + "，共 " + r.fileCount + " 个文件，大小 " + formatSize(r.archiveSize)
                            + "，耗时 " + (lastBackupDuration / 1000.0) + " 秒。");
                } else {
                    MsgUtil.error(initiator, "备份失败: " + r.message);
                }
            }
            // 广播（修复 #12：仅发给拥有 backup.notify 权限的玩家）
            if (config.isBroadcast()) {
                Component msg = r.success
                        ? MsgUtil.parse("&a[世界备份] 自动备份完成 → " + r.file.getName()
                                + " (" + formatSize(r.archiveSize) + ")")
                        : MsgUtil.parse("&c[世界备份] 自动备份失败: " + r.message);
                Bukkit.getOnlinePlayers().stream()
                        .filter(p -> p.hasPermission("backup.notify"))
                        .forEach(p -> p.sendMessage(msg));
            }
            // 提示音（修复 #5：Folia 下玩家坐标读取/音效必须在实体所属区域线程执行）
            if (config.isSound() && r.success) {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    SchedulerBridge.runEntity(plugin, p, () -> {
                        try {
                            p.playSound(p.getLocation(),
                                    org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.0f);
                        } catch (Throwable ignored) {
                        }
                    });
                }
            }
        });
    }

    // ==================== 备份列表管理 ====================

    /** 备份信息 */
    public static final class BackupInfo {
        public final File file;
        public final String name;
        public final long size;
        public final long time;

        BackupInfo(File file) {
            this.file = file;
            this.name = file.getName();
            this.size = file.length();
            this.time = file.lastModified();
        }
    }

    public List<BackupInfo> listBackups() {
        List<BackupInfo> list = new ArrayList<>();
        File dir = config.resolveBackupFolder();
        File[] files = dir.listFiles((d, n) -> n.endsWith(".zip"));
        if (files != null) {
            for (File f : files) {
                list.add(new BackupInfo(f));
            }
            list.sort(Comparator.comparingLong((BackupInfo b) -> b.time).reversed());
        }
        return list;
    }

    public BackupInfo getLatestBackup() {
        List<BackupInfo> list = listBackups();
        return list.isEmpty() ? null : list.get(0);
    }

    public boolean deleteBackup(String name) {
        File dir = config.resolveBackupFolder();
        File f = new File(dir, name);
        // 安全检查：必须在备份目录内且是 .zip
        try {
            if (!f.getCanonicalPath().startsWith(dir.getCanonicalPath() + File.separator)
                    || !name.endsWith(".zip")) {
                return false;
            }
        } catch (IOException e) {
            return false;
        }
        boolean ok = deleteQuietly(f);
        File manifest = new File(dir, name + ".manifest.txt");
        if (manifest.exists()) {
            deleteQuietly(manifest);
        }
        return ok;
    }

    public String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024) {
            return String.format(Locale.ROOT, "%.2f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    // ==================== 辅助方法 ====================

    private static boolean isCompressed(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return false;
        }
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return COMPRESSED_EXT.contains(ext);
    }

    private static String sanitize(String s) {
        if (s == null) {
            return "backup_";
        }
        return s.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private static boolean deleteQuietly(File f) {
        try {
            return f.delete();
        } catch (Throwable t) {
            return false;
        }
    }

    private void logDebug(String msg) {
        if (config.isDebug()) {
            plugin.getLogger().info("[DEBUG] " + msg);
        }
    }

    private static final class FileEntry {
        final File file;
        final String path;
        final long size;

        FileEntry(File file, String path, long size) {
            this.file = file;
            this.path = path;
            this.size = size;
        }
    }

    private static final class BackupResult {
        final boolean success;
        final String message;
        final File file;
        final int fileCount;
        final long totalBytes;
        final long archiveSize;

        private BackupResult(boolean success, String message, File file,
                             int fileCount, long totalBytes, long archiveSize) {
            this.success = success;
            this.message = message;
            this.file = file;
            this.fileCount = fileCount;
            this.totalBytes = totalBytes;
            this.archiveSize = archiveSize;
        }

        static BackupResult success(File file, int count, long total, long archive) {
            return new BackupResult(true, "", file, count, total, archive);
        }

        static BackupResult fail(String message) {
            return new BackupResult(false, message, null, 0, 0L, 0L);
        }
    }
}
