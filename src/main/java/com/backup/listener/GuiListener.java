package com.backup.listener;

import com.backup.WorldBackupPlugin;
import com.backup.gui.GuiManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * GUI 事件监听器：统一处理所有菜单的点击、拖拽与关闭。
 * Folia 下库存事件本身即在玩家所属区域线程触发，无需额外调度。
 */
public final class GuiListener implements Listener {

    private final WorldBackupPlugin plugin;
    private final GuiManager guiManager;

    public GuiListener(WorldBackupPlugin plugin, GuiManager guiManager) {
        this.plugin = plugin;
        this.guiManager = guiManager;
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        if (!guiManager.isGuiInventory(event.getInventory())) {
            return;
        }
        // 一律取消默认行为（防止玩家拿走展示物品）
        event.setCancelled(true);

        Player player = (Player) event.getWhoClicked();
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= event.getInventory().getSize()) {
            return;
        }
        // 只响应左键与右键（防止中键/数字键复制等异常行为）
        ClickType click = event.getClick();
        if (click != ClickType.LEFT && click != ClickType.RIGHT) {
            return;
        }
        guiManager.handleClick(player, slot, click == ClickType.RIGHT);
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (guiManager.isGuiInventory(event.getInventory())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player) {
            guiManager.onClose((Player) event.getPlayer());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        guiManager.onQuit(event.getPlayer());
    }
}
