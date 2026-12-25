package appeng.client.gui.widgets;

import java.util.function.Predicate;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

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
    @FunctionalInterface
    public interface SelectionListener {
        void accept(KeyTypeSelection selection, boolean replaceMissing);
    }

    private static final int PANEL_WIDTH = 176;
    private static final int ROW_HEIGHT = 20;
    private static final int HEADER_HEIGHT = 24;
    private static final int FOOTER_HEIGHT = 28;
    private static final int PADDING = 10;

    private final Predicate<AEKeyType<?>> filter;
    private final SelectionListener onChange;
    private final ObjectArrayList<AEKeyType<?>> availableTypes = new ObjectArrayList<>();
    private final ObjectArrayList<Button> typeButtons = new ObjectArrayList<>();
    private int firstRow;
    private KeyTypeSelection selection;

    private int panelX;
    private int panelY;
    private int panelHeight;

    public KeyTypeSelectionScreen(KeyTypeSelection initial,
            Predicate<AEKeyType<?>> filter, SelectionListener onChange) {
        super(ButtonToolTips.TypeFilter.text());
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
        int maxRows = Math.max(1, (height - HEADER_HEIGHT - FOOTER_HEIGHT - PADDING - 2) / ROW_HEIGHT);
        int rows = Math.clamp(availableTypes.size(), 1, maxRows);
        firstRow = Math.min(firstRow, Math.max(0, availableTypes.size() - rows));
        panelHeight = HEADER_HEIGHT + rows * ROW_HEIGHT + FOOTER_HEIGHT + PADDING;
        panelX = (width - PANEL_WIDTH) / 2;
        panelY = (height - panelHeight) / 2;

        int y = panelY + HEADER_HEIGHT;
        if (availableTypes.size() > rows) {
            addRenderableWidget(Button.builder(Component.literal("▲"), btn -> scroll(-rows))
                    .bounds(panelX + 3, panelY + 3, 18, 18).build());
            addRenderableWidget(Button.builder(Component.literal("▼"), btn -> scroll(rows))
                    .bounds(panelX + PANEL_WIDTH - 21, panelY + 3, 18, 18).build());
        }
        for (int i = 0; i < rows && i < availableTypes.size(); i++) {
            int row = i;
            var button = Button.builder(formatTypeLabel(availableTypes.get(firstRow + row)),
                    btn -> applySelection(selection.toggle(availableTypes.get(firstRow + row)).filter(filter), false))
                    .bounds(panelX + PADDING, y, PANEL_WIDTH - PADDING * 2, 18)
                    .build();
            typeButtons.add(button);
            addRenderableWidget(button);
            y += ROW_HEIGHT;
        }

        int buttonY = panelY + panelHeight - FOOTER_HEIGHT + 2;
        int buttonWidth = (PANEL_WIDTH - PADDING * 2 - 8) / 3;
        addRenderableWidget(
                Button.builder(ExtendedLangs.KeyTypeFilterAll.text(), btn -> applySelection(KeyTypeSelection.ALL, true))
                        .bounds(panelX + PADDING, buttonY, buttonWidth, 18).build());
        addRenderableWidget(
                Button.builder(ExtendedLangs.KeyTypeFilterNone.text(),
                        btn -> applySelection(KeyTypeSelection.EMPTY, true))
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

    private void scroll(int delta) {
        firstRow = Math.clamp(firstRow + delta, 0, availableTypes.size() - typeButtons.size());
        updateLabels();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (availableTypes.size() > typeButtons.size() && delta != 0) {
            scroll(delta > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private void applySelection(KeyTypeSelection next, boolean replaceMissing) {
        selection = next;
        updateLabels();
        onChange.accept(selection, replaceMissing);
    }

    private void updateLabels() {
        for (int i = 0; i < typeButtons.size(); i++) {
            typeButtons.get(i).setMessage(formatTypeLabel(availableTypes.get(firstRow + i)));
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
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
