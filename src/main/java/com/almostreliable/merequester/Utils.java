package com.almostreliable.merequester;

import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import org.slf4j.helpers.MessageFormatter;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;

public final class Utils {

    private Utils() {
    }

    public static ResourceLocation getRL(String path) {
        return new ResourceLocation(MERequester.MOD_ID, path);
    }

    public static String f(String input, Object... args) {
        return MessageFormatter.arrayFormat(input, args).getMessage();
    }

    public static int fillColorAlpha(ChatFormatting color) {
        // noinspection ConstantConditions
        return 0xFF << 3 * 8 | color.getColor();
    }

    public static MutableComponent translate(String type, String key, Object... args) {
        return Component.translatable(getTranslationKey(type, key), args);
    }

    public static String translateAsString(String type, String key) {
        return translate(type, key).getString();
    }

    public static void addShiftInfoTooltip(List<Component> tooltip) {
        tooltip.add(Component.literal("» ").withStyle(ChatFormatting.AQUA)
                .append(translate(
                        "tooltip",
                        "shift_for_more",
                        InputConstants.getKey("key.keyboard.left.shift").getDisplayName())
                        .withStyle(ChatFormatting.GRAY)));
    }

    public static <T> T cast(Object o, Class<T> clazz) {
        return clazz.cast(o);
    }

    private static String getTranslationKey(String type, String key) {
        return f("{}.{}.{}", type, MERequester.MOD_ID, key);
    }
}
