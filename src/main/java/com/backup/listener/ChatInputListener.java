package com.backup.listener;

import com.backup.WorldBackupPlugin;
import com.backup.config.PluginConfig;
import com.backup.gui.GuiManager;
import com.backup.util.MsgUtil;
import com.backup.util.SchedulerBridge;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 聊天输入框监听器：当玩家在 GUI 中点击"输入型"配置项时，
 * 关闭 GUI 并让玩家在聊天栏输入新值。支持"取消"退出。
 *
 * <p>Folia 下 AsyncPlayerChatEvent 在异步线程触发，因此所有涉及玩家的
 * 操作都通过 EntityScheduler 回到玩家所属区域执行，杜绝跨线程崩溃。</p>
 */
public final class ChatInputListener implements Listener {

    private final WorldBackupPlugin plugin;
    private final PluginConfig config;
    private final GuiManager guiManager;
    // 修复 #7：异步 onChat 与区域线程 startInput/cancel 并发访问，改用 ConcurrentHashMap
    private final Map<UUID, InputSession> sessions = new ConcurrentHashMap<>();

    public ChatInputListener(WorldBackupPlugin plugin, PluginConfig config, GuiManager guiManager) {
        this.plugin = plugin;
        this.config = config;
        this.guiManager = guiManager;
    }

    /** 开始一次聊天输入 */
    public void startInput(Player player, String key, String title, String currentValue) {
        final UUID uuid = player.getUniqueId();
        sessions.put(uuid, new InputSession(key, System.currentTimeMillis()));
        // 修复 #7：安排 5 分钟定时清理，玩家不再输入时也不会永久吞掉其聊天
        SchedulerBridge.runGlobalDelayed(plugin, () -> {
            InputSession s = sessions.get(uuid);
            if (s != null && System.currentTimeMillis() - s.created >= 5L * 60L * 1000L) {
                if (sessions.remove(uuid, s)) {
                    SchedulerBridge.runEntity(plugin, player, () ->
                            MsgUtil.warn(player, "输入超时，已自动取消本次修改。"));
                }
            }
        }, 5L * 60L * 20L);
        SchedulerBridge.runEntity(plugin, player, () -> {
            player.closeInventory();
            MsgUtil.title(player, "┃ 请输入新的" + title);
            MsgUtil.info(player, "┃ 当前值: " + (currentValue == null ? "无" : currentValue));
            MsgUtil.info(player, "┃ 直接在聊天栏输入新内容，输入 &c取消 &7放弃修改。");
        });
    }

    public boolean isInputting(Player player) {
        return sessions.containsKey(player.getUniqueId());
    }

    public void cancel(Player player) {
        sessions.remove(player.getUniqueId());
    }

    public void cancelAll() {
        sessions.clear();
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        InputSession session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        // 拦截该消息，不让其广播到聊天/其他插件
        event.setCancelled(true);
        String input = event.getMessage().trim();

        // 超时保护：5 分钟未输入自动取消
        if (System.currentTimeMillis() - session.created > 5L * 60L * 1000L) {
            sessions.remove(player.getUniqueId());
            SchedulerBridge.runEntity(plugin, player, () ->
                    MsgUtil.warn(player, "输入超时，已取消本次修改。"));
            return;
        }

        if ("取消".equals(input) || "cancel".equalsIgnoreCase(input)) {
            sessions.remove(player.getUniqueId());
            SchedulerBridge.runEntity(plugin, player, () -> {
                MsgUtil.info(player, "已取消修改。");
                guiManager.openMain(player);
            });
            return;
        }

        // 回到玩家区域线程应用修改
        SchedulerBridge.runEntity(plugin, player, () -> {
            sessions.remove(player.getUniqueId());
            boolean ok = guiManager.applyInput(player, session.key, input);
            if (ok) {
                guiManager.openMain(player);
            } else {
                guiManager.openMain(player);
            }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        sessions.remove(event.getPlayer().getUniqueId());
    }

    private static final class InputSession {
        final String key;
        final long created;

        InputSession(String key, long created) {
            this.key = key;
            this.created = created;
        }
    }
}
