package com.backup.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * 统一的消息工具：使用 Adventure API 发送彩色消息，兼容 Folia。
 * 支持 & 颜色代码、§ 颜色代码，以及中文全角符号。
 */
public final class MsgUtil {

    private static final LegacyComponentSerializer SERIALIZER =
            LegacyComponentSerializer.legacyAmpersand();

    private MsgUtil() {
    }

    /** 主前缀 */
    public static final Component PREFIX = Component.text()
            .append(Component.text("【", NamedTextColor.GOLD))
            .append(Component.text("世界备份", NamedTextColor.YELLOW, TextDecoration.BOLD))
            .append(Component.text("】", NamedTextColor.GOLD))
            .append(Component.text(" ", NamedTextColor.GRAY))
            .build();

    /** 将 & 颜色代码转换为 Component */
    public static Component parse(String text) {
        if (text == null || text.isEmpty()) {
            return Component.empty();
        }
        String normalized = text.replace('§', '&');
        return SERIALIZER.deserialize(normalized);
    }

    /** 发送带前缀的消息 */
    public static void send(CommandSender sender, String text) {
        if (sender == null || text == null) {
            return;
        }
        sender.sendMessage(PREFIX.append(parse(text)));
    }

    /** 发送纯 Component 消息（带前缀） */
    public static void send(CommandSender sender, Component component) {
        if (sender == null || component == null) {
            return;
        }
        sender.sendMessage(PREFIX.append(component));
    }

    /** 不带前缀直接发送 */
    public static void raw(CommandSender sender, String text) {
        if (sender != null && text != null) {
            sender.sendMessage(parse(text.replace('§', '&')));
        }
    }

    /** 发送成功消息（绿色） */
    public static void success(CommandSender sender, String text) {
        send(sender, "&a" + text);
    }

    /** 发送警告消息（黄色） */
    public static void warn(CommandSender sender, String text) {
        send(sender, "&e" + text);
    }

    /** 发送错误消息（红色） */
    public static void error(CommandSender sender, String text) {
        send(sender, "&c" + text);
    }

    /** 发送信息消息（灰色） */
    public static void info(CommandSender sender, String text) {
        send(sender, "&7" + text);
    }

    /** 发送标题消息（金色） */
    public static void title(CommandSender sender, String text) {
        send(sender, "&6" + text);
    }

    /** 给玩家发送 actionbar 提示 */
    public static void actionBar(Player player, String text) {
        if (player == null) {
            return;
        }
        player.sendActionBar(parse(text));
    }

    /** 构造一个按钮名称 Component */
    public static Component button(String name, String description) {
        return Component.text()
                .append(Component.text(name, NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" - ", NamedTextColor.DARK_GRAY))
                .append(Component.text(description, NamedTextColor.GRAY))
                .build();
    }

    /** 构造一行描述 Component */
    public static Component line(String label, String value, NamedTextColor valueColor) {
        return Component.text()
                .append(Component.text(label, NamedTextColor.GRAY))
                .append(Component.text(value, valueColor))
                .build();
    }
}
