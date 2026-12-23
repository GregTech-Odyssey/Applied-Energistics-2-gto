package appeng.client.gui.widgets;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import appeng.api.config.KeyTypeSelection;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypes;
import appeng.client.guidebook.color.LightDarkMode;
import appeng.core.localization.ButtonToolTips;

import com.gto.ae.core.localization.ExtendedLangs;

/**
 * Lightweight modal overlay for toggling multiple {@link AEKeyType} filters without closing the underlying container.
 */
public final class KeyTypeSelectionScreen extends Screen {
    private static final int PANEL_WIDTH = 176;
    private static final int ROW_HEIGHT = 20;
    private static final int HEADER_HEIGHT = 24;
    private static final int FOOTER_HEIGHT = 28;
    private static final int PADDING = 10;

    private final Screen parent;
    private final Predicate<AEKeyType<?>> filter;
    private final Consumer<KeyTypeSelection> onChange;
    private final List<AEKeyType<?>> availableTypes = new ArrayList<>();
    private final List<Button> typeButtons = new ArrayList<>();
    private KeyTypeSelection selection;

    private int panelX;
    private int panelY;
    private int panelHeight;

    public KeyTypeSelectionScreen(Screen parent, KeyTypeSelection initial,
            Predicate<AEKeyType<?>> filter, Consumer<KeyTypeSelection> onChange) {
        super(ButtonToolTips.TypeFilter.text());
        this.parent = parent;
        this.selection = initial;
        this.filter = filter;
        this.onChange = onChange;
        for (AEKeyType<?> type : AEKeyTypes.getAll()) {
            if (filter.test(type)) {
                availableTypes.add(type);
            }
        }
    }

    @Override
    protected void init() {
        typeButtons.clear();
        int rows = Math.max(1, availableTypes.size());
        panelHeight = HEADER_HEIGHT + rows * ROW_HEIGHT + FOOTER_HEIGHT + PADDING;
        panelX = (width - PANEL_WIDTH) / 2;
        panelY = (height - panelHeight) / 2;

        int y = panelY + HEADER_HEIGHT;
        for (var type : availableTypes) {
            var button = Button.builder(formatTypeLabel(type), btn -> applySelection(selection.toggle(type)))
                    .bounds(panelX + PADDING, y, PANEL_WIDTH - PADDING * 2, 18)
                    .build();
            typeButtons.add(button);
            addRenderableWidget(button);
            y += ROW_HEIGHT;
        }

        int buttonY = panelY + panelHeight - FOOTER_HEIGHT + 2;
        int buttonWidth = (PANEL_WIDTH - PADDING * 2 - 8) / 3;
        addRenderableWidget(Button.builder(ExtendedLangs.KeyTypeFilterAll.text(), btn -> applyAll())
                .bounds(panelX + PADDING, buttonY, buttonWidth, 18).build());
        addRenderableWidget(
                Button.builder(ExtendedLangs.KeyTypeFilterNone.text(), btn -> applySelection(KeyTypeSelection.EMPTY))
                        .bounds(panelX + PADDING + buttonWidth + 4, buttonY, buttonWidth, 18).build());
        addRenderableWidget(Button.builder(ExtendedLangs.KeyTypeFilterDone.text(), btn -> onClose())
                .bounds(panelX + PADDING + (buttonWidth + 4) * 2, buttonY, buttonWidth, 18).build());
    }

    private Component formatTypeLabel(AEKeyType<?> type) {
        boolean included = selection.includes(type);
        return Component.literal(included ? "[✓] " : "[ ] ")
                .append(type.getDescription())
                .withStyle(included ? ChatFormatting.GREEN : ChatFormatting.GRAY);
    }

    private void applyAll() {
        var next = KeyTypeSelection.ALL;
        for (AEKeyType<?> type : AEKeyTypes.getAll()) {
            if (!filter.test(type) && !selection.includes(type)) {
                next = next.with(type, false);
            }
        }
        applySelection(next);
    }

    private void applySelection(KeyTypeSelection next) {
        selection = next;
        for (int i = 0; i < availableTypes.size() && i < typeButtons.size(); i++) {
            typeButtons.get(i).setMessage(formatTypeLabel(availableTypes.get(i)));
        }
        onChange.accept(selection);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        parent.render(guiGraphics, -1, -1, partialTick);
        guiGraphics.fill(0, 0, width, height, 0x80000000);
        boolean dark = LightDarkMode.current() == LightDarkMode.DARK_MODE;
        int borderColor = dark ? 0xFF555555 : 0xFF3A3A3A;
        int fillColor = dark ? 0xFF2B2B2B : 0xFFC6C6C6;
        int titleColor = dark ? 0xFFE6E6E6 : 0xFF404040;
        guiGraphics.fill(panelX - 1, panelY - 1, panelX + PANEL_WIDTH + 1, panelY + panelHeight + 1, borderColor);
        guiGraphics.fill(panelX, panelY, panelX + PANEL_WIDTH, panelY + panelHeight, fillColor);
        guiGraphics.drawCenteredString(font, title, panelX + PANEL_WIDTH / 2, panelY + 8, titleColor);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (mouseX < panelX || mouseX > panelX + PANEL_WIDTH || mouseY < panelY || mouseY > panelY + panelHeight) {
            onClose();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().popGuiLayer();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
