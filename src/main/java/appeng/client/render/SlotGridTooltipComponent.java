package appeng.client.render;

import java.util.List;

import com.mojang.datafixers.util.Either;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraftforge.client.event.RenderTooltipEvent;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AmountFormat;
import appeng.api.stacks.GenericStack;
import appeng.client.gui.Icon;
import appeng.client.gui.me.common.StackSizeRenderer;
import appeng.client.gui.style.Blitter;

/** Each null entry occupies a slot without an icon. */
public record SlotGridTooltipComponent(@Nullable Component label, List<@Nullable GenericStack> stacks,
        @Nullable Component overflow, Amounts amounts) implements ClientTooltipComponent, TooltipComponent {

    private static final int SLOT_SIZE = 18;
    private static final int TEXT_GAP = 2;
    private static final Blitter SLOT = Icon.SLOT_BACKGROUND.getBlitter();

    public Component asText() {
        var text = MutableComponent.create(new IconRow(this));
        if (label != null) {
            text.append(label);
        }
        boolean hasItem = false;
        for (int i = 0; i < stacks.size(); i++) {
            var stack = stacks.get(i);
            if (stack == null) {
                continue;
            }
            if (hasItem) {
                text.append(", ");
            }
            text.append(stack.what().getDisplayName());
            hasItem = true;
        }
        if (overflow != null) {
            text.append(overflow);
        }
        return text;
    }

    public static void gatherComponents(RenderTooltipEvent.GatherComponents event) {
        var elements = event.getTooltipElements();
        for (int i = 0; i < elements.size(); i++) {
            if (elements.get(i).map(text -> text, image -> null) instanceof Component component
                    && component.getContents() instanceof IconRow row) {
                elements.set(i, Either.right(row.tooltip()));
            }
        }
    }

    @Override
    public int getHeight() {
        return SLOT_SIZE + 1;
    }

    @Override
    public int getWidth(Font font) {
        return labelWidth(font) + stacks.size() * SLOT_SIZE + (overflow == null ? 0 : TEXT_GAP + font.width(overflow));
    }

    @Override
    public void renderText(Font font, int x, int y, Matrix4f matrix, MultiBufferSource.BufferSource buffers) {
        int textY = y + (SLOT_SIZE - font.lineHeight) / 2;
        if (label != null) {
            font.drawInBatch(label, x, textY, 0xAAAAAA, true, matrix, buffers,
                    Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
        }
        if (overflow != null) {
            int textX = x + labelWidth(font) + stacks.size() * SLOT_SIZE + TEXT_GAP;
            font.drawInBatch(overflow, textX, textY, 0xAAAAAA, true, matrix, buffers,
                    Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
        }
    }

    @Override
    public void renderImage(Font font, int x, int y, GuiGraphics graphics) {
        int slotX = x + labelWidth(font);
        for (int i = 0; i < stacks.size(); i++) {
            SLOT.dest(slotX + i * SLOT_SIZE, y).blit(graphics);
        }

        var minecraft = Minecraft.getInstance();
        for (int i = 0; i < stacks.size(); i++) {
            var stack = stacks.get(i);
            if (stack == null) {
                continue;
            }
            int iconX = slotX + i * SLOT_SIZE + 1;
            AEKeyRendering.drawInGui(minecraft, graphics, iconX, y + 1, stack.what());
            if (amounts == Amounts.ALL || (amounts == Amounts.MULTIPLE && stack.amount() > 1)) {
                var amount = stack.what().formatAmount(stack.amount(), AmountFormat.SLOT);
                StackSizeRenderer.renderSizeLabel(graphics, font, iconX, y + 1, amount, false);
            }
        }
    }

    private int labelWidth(Font font) {
        return label == null ? 0 : font.width(label) + TEXT_GAP;
    }

    private record IconRow(SlotGridTooltipComponent tooltip) implements ComponentContents {
    }

    public enum Amounts {
        NONE,
        MULTIPLE,
        ALL
    }
}
