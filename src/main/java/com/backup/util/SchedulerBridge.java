package com.backup.util;

import io.papermc.paper.ServerBuildInfo;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.function.Consumer;

/**
 * Folia / Paper 统一调度桥接层。
 *
 * <p>Folia 采用区域化多线程模型，禁止在主线程之外操作世界/实体，
 * 且 Bukkit 的传统调度器在 Folia 上会抛异常。此类统一封装调度：
 * <ul>
 *   <li>全局任务 —— GlobalRegionScheduler；</li>
 *   <li>实体任务 —— EntityScheduler，任务会跟随玩家跨区域；</li>
 *   <li>异步任务 —— AsyncScheduler，用于文件 IO 等不接触 Bukkit API 的工作。</li>
 * </ul>
 * 所有涉及玩家、GUI、世界的回调一律通过实体调度器回到该玩家所属区域执行，
 * 从根本上避免跨区域访问导致的崩溃。</p>
 */
public final class SchedulerBridge {

    private static final boolean FOLIA = detectFolia();

    private SchedulerBridge() {
    }

    private static boolean detectFolia() {
        try {
            return ServerBuildInfo.buildInfo().isBrandCompatible(
                    net.kyori.adventure.key.Key.key("papermc", "folia"));
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isFolia() {
        return FOLIA;
    }

    /** 在全局区域立即执行一个同步任务。 */
    public static void runGlobal(Plugin plugin, Runnable task) {
        try {
            Bukkit.getServer().getGlobalRegionScheduler().execute(plugin, task);
        } catch (Throwable t) {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    /** 在全局区域延迟执行一个同步任务（ticks）。 */
    public static ScheduledTask runGlobalDelayed(Plugin plugin, Runnable task, long delayTicks) {
        try {
            return Bukkit.getServer().getGlobalRegionScheduler()
                    .runDelayed(plugin, ignored -> task.run(), Math.max(1L, delayTicks));
        } catch (Throwable t) {
            BukkitTask bt = Bukkit.getScheduler().runTaskLater(plugin, task, Math.max(1L, delayTicks));
            return new LegacyTaskAdapter(bt);
        }
    }

    /** 在实体所属区域立即执行任务（跟随实体跨区域）。 */
    public static void runEntity(Plugin plugin, Entity entity, Runnable task) {
        if (entity == null) {
            runGlobal(plugin, task);
            return;
        }
        try {
            entity.getScheduler().execute(plugin, task, null, 1L);
        } catch (Throwable t) {
            runGlobal(plugin, task);
        }
    }

    /** 在实体所属区域延迟执行任务（ticks）。 */
    public static void runEntityDelayed(Plugin plugin, Entity entity, Runnable task, long delayTicks) {
        if (entity == null || !entity.isValid()) {
            runGlobalDelayed(plugin, task, delayTicks);
            return;
        }
        long delay = Math.max(1L, delayTicks);
        try {
            entity.getScheduler().runDelayed(plugin, ignored -> task.run(), null, delay);
        } catch (Throwable t) {
            runGlobalDelayed(plugin, task, delay);
        }
    }

    /** 在指定坐标所在区域执行同步任务。 */
    public static void runAtLocation(Plugin plugin, Location location, Runnable task) {
        if (location == null) {
            runGlobal(plugin, task);
            return;
        }
        try {
            Bukkit.getServer().getRegionScheduler().execute(plugin, location, task);
        } catch (Throwable t) {
            runGlobal(plugin, task);
        }
    }

    /** 在异步线程执行任务，用于磁盘 IO；任务内禁止访问 Bukkit 世界/实体。 */
    public static ScheduledTask runAsync(Plugin plugin, Consumer<ScheduledTask> task) {
        try {
            return Bukkit.getServer().getAsyncScheduler().runNow(plugin, task);
        } catch (Throwable t) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> task.accept(null));
            return null;
        }
    }

    /** 把 BukkitTask 适配成 ScheduledTask 的最小实现（仅兜底路径使用）。 */
    private static final class LegacyTaskAdapter implements ScheduledTask {
        private final BukkitTask delegate;

        LegacyTaskAdapter(BukkitTask delegate) {
            this.delegate = delegate;
        }

        @Override
        public Plugin getOwningPlugin() {
            return delegate.getOwner();
        }

        @Override
        public boolean isRepeatingTask() {
            return false;
        }

        @Override
        public CancelledState cancel() {
            delegate.cancel();
            return CancelledState.CANCELLED_BY_CALLER;
        }

        @Override
        public ExecutionState getExecutionState() {
            return delegate.isCancelled() ? ExecutionState.CANCELLED : ExecutionState.RUNNING;
        }
    }
}
