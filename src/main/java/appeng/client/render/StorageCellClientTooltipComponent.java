package appeng.client.render;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.network.chat.Component;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import appeng.api.stacks.GenericStack;
import appeng.core.localization.GuiText;
import appeng.items.storage.StorageCellTooltipComponent;

public class StorageCellClientTooltipComponent implements ClientTooltipComponent {
    private static final Component UPGRADES_LABEL = GuiText.StorageCellTooltipUpgrades.text();
    private static final Component MORE_CONTENT = Component.literal("…");

    @Nullable
    private final SlotGridTooltipComponent content;
    @Nullable
    private final SlotGridTooltipComponent upgrades;

    public StorageCellClientTooltipComponent(StorageCellTooltipComponent tooltip) {
        this.content = tooltip.content().isEmpty() ? null
                : new SlotGridTooltipComponent(null, tooltip.content(), tooltip.hasMoreContent() ? MORE_CONTENT : null,
                        tooltip.showAmounts() ? SlotGridTooltipComponent.Amounts.ALL
                                : SlotGridTooltipComponent.Amounts.NONE);

        if (tooltip.upgrades().isEmpty()) {
            this.upgrades = null;
        } else {
            var upgradeStacks = new ObjectArrayList<GenericStack>(tooltip.upgrades().size());
            for (var item : tooltip.upgrades()) {
                upgradeStacks.add(item.isEmpty() ? null : GenericStack.fromItemStack(item));
            }
            this.upgrades = new SlotGridTooltipComponent(UPGRADES_LABEL, upgradeStacks, null,
                    SlotGridTooltipComponent.Amounts.NONE);
        }
    }

    @Override
    public int getHeight() {
        return contentHeight() + (upgrades == null ? 0 : upgrades.getHeight());
    }

    @Override
    public int getWidth(Font font) {
        return Math.max(content == null ? 0 : content.getWidth(font), upgrades == null ? 0 : upgrades.getWidth(font));
    }

    @Override
    public void renderText(Font font, int x, int y, Matrix4f matrix, MultiBufferSource.BufferSource buffers) {
        if (content != null) {
            content.renderText(font, x, y, matrix, buffers);
        }
        if (upgrades != null) {
            upgrades.renderText(font, x, y + contentHeight(), matrix, buffers);
        }
    }

    @Override
    public void renderImage(Font font, int x, int y, GuiGraphics graphics) {
        if (content != null) {
            content.renderImage(font, x, y, graphics);
        }
        if (upgrades != null) {
            upgrades.renderImage(font, x, y + contentHeight(), graphics);
        }
    }

    private int contentHeight() {
        return content == null ? 0 : content.getHeight();
    }
}
