package appeng.client.gui.widgets;

import java.util.ArrayList;
import java.util.concurrent.TimeUnit;

import org.jetbrains.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import appeng.client.Point;
import appeng.client.gui.ICompositeWidget;
import appeng.client.gui.Icon;
import appeng.client.gui.Rects;
import appeng.client.gui.Tooltip;
import appeng.client.gui.style.Blitter;
import appeng.client.gui.style.Color;
import appeng.client.gui.style.PaletteColor;
import appeng.client.gui.style.ScreenStyle;
import appeng.client.gui.style.TiledBackground;
import appeng.core.localization.ButtonToolTips;
import appeng.core.localization.GuiText;
import appeng.core.localization.Tooltips;
import appeng.menu.me.crafting.CraftingStatusMenu;
import appeng.util.ReadableNumberConverter;

import com.gto.ae.core.localization.ExtendedLangs;

public class CPUSelectionList implements ICompositeWidget {

    private static final int BASE_ROWS = 6;
    private static final int ROW_HEIGHT = 23;
    private static final int HEADER_HEIGHT = 19;
    private static final int MIN_ROWS = 1;

    private final TiledBackground background;
    private final Blitter buttonBg;
    private final Blitter buttonBgSelected;
    private final CraftingStatusMenu menu;
    private final Color textColor;
    private final int selectedColor;
    private final Scrollbar scrollbar;

    // Relative to the origin of the current screen (not window)
    private Rect2i bounds = Rects.ZERO;
    private int rows = BASE_ROWS;

    public CPUSelectionList(CraftingStatusMenu menu, Scrollbar scrollbar, ScreenStyle style) {
        this.menu = menu;
        this.scrollbar = scrollbar;
        this.background = new TiledBackground(style.getImage("cpuList"), HEADER_HEIGHT, ROW_HEIGHT, BASE_ROWS);
        this.buttonBg = style.getImage("cpuListButton");
        this.buttonBgSelected = style.getImage("cpuListButtonSelected");
        this.textColor = style.getColor(PaletteColor.DEFAULT_TEXT_COLOR);
        this.selectedColor = style.getColor(PaletteColor.SELECTION_COLOR).toARGB();
        this.scrollbar.setCaptureMouseWheel(false);
    }

    @Override
    public void setPosition(Point position) {
        this.bounds = new Rect2i(position.getX(), position.getY(), bounds.getWidth(), bounds.getHeight());
    }

    @Override
    public void setSize(int width, int height) {
        this.bounds = new Rect2i(bounds.getX(), bounds.getY(), width, height);
        this.rows = Math.max(MIN_ROWS,
                Math.floorDiv(height - HEADER_HEIGHT - this.background.getFooterHeight(), ROW_HEIGHT));
    }

    @Override
    public Rect2i getBounds() {
        return bounds;
    }

    @Override
    public boolean onMouseWheel(Point mousePos, double delta) {
        scrollbar.onMouseWheel(mousePos, delta);
        return true;
    }

    @Nullable
    @Override
    public Tooltip getTooltip(int mouseX, int mouseY) {
        var cpu = hitTestCpu(new Point(mouseX, mouseY));
        if (cpu != null) {
            var tooltipLines = new ArrayList<Component>();
            tooltipLines.add(getCpuName(cpu));

            // Show the number of coprocessors if any are installed
            var coProcessors = cpu.coProcessors();
            if (coProcessors == 1) {
                tooltipLines.add(ButtonToolTips.CpuStatusCoProcessor.text(Tooltips.ofNumber(coProcessors))
                        .withStyle(ChatFormatting.GRAY));
            } else if (coProcessors > 1) {
                tooltipLines.add(ButtonToolTips.CpuStatusCoProcessors.text(Tooltips.ofNumber(coProcessors))
                        .withStyle(ChatFormatting.GRAY));
            }

            // Show the amount of storage in the Crafting CPU
            tooltipLines.add(ButtonToolTips.CpuStatusStorage.text(Tooltips.ofBytes(cpu.storage()))
                    // Vanilla text formatting is broken and inherits the color of the 1st placeholder in the text
                    .withStyle(ChatFormatting.GRAY));

            // Show if the CPU is player or automation only
            var modeText = switch (cpu.mode()) {
                case PLAYER_ONLY -> ButtonToolTips.CpuSelectionModePlayersOnly.text();
                case MACHINE_ONLY -> ButtonToolTips.CpuSelectionModeAutomationOnly.text();
                default -> null;
            };
            if (modeText != null) {
                tooltipLines.add(modeText);
            }

            // Show info on the currently executing job
            var currentJob = cpu.currentJob();
            if (currentJob != null) {
                tooltipLines.add(
                        ButtonToolTips.CpuStatusCrafting.text(
                                Tooltips.ofAmount(currentJob)).append(" ").append(currentJob.what().getDisplayName()));
                if (cpu.paused()) {
                    tooltipLines.add(ExtendedLangs.CpuStatusPaused.text().withStyle(ChatFormatting.GOLD));
                }
                tooltipLines.add(
                        ButtonToolTips.CpuStatusCraftedIn.text(
                                Tooltips.ofPercent(cpu.progress()),
                                Tooltips.ofDuration(cpu.elapsedTimeNanos(), TimeUnit.NANOSECONDS)));
            }
            return new Tooltip(tooltipLines);
        }
        return null;
    }

    @Override
    public boolean onMouseUp(Point mousePos, int button) {
        var cpu = hitTestCpu(mousePos);
        if (cpu != null) {
            menu.selectCpu(cpu.serial());
            return true;
        }

        return false;
    }

    @Nullable
    private CraftingStatusMenu.CraftingCpuListEntry hitTestCpu(Point mousePos) {
        var relX = mousePos.getX() - bounds.getX();
        var relY = mousePos.getY() - bounds.getY();
        relX -= 8;
        if (relX < 0 || relX >= buttonBg.getSrcWidth()) {
            return null;
        }

        relY -= HEADER_HEIGHT;
        var relIdx = relY / (buttonBg.getSrcHeight() + 1);
        if (relIdx < 0 || relIdx >= rows) {
            // Clicked above first or below last button
            return null;
        }
        var buttonIdx = scrollbar.getCurrentScroll() + relIdx;
        if (relY % (buttonBg.getSrcHeight() + 1) == buttonBg.getSrcHeight()) {
            // Clicked right between two buttons
            return null;
        }
        if (relY < 0 || buttonIdx >= menu.filteredCpuList.cpus().size()) {
            // Clicked above first or below last button
            return null;
        }

        var cpus = menu.filteredCpuList.cpus();
        if (buttonIdx >= 0 && buttonIdx < cpus.size()) {
            return cpus.get(buttonIdx);
        }

        return null;
    }

    @Override
    public void updateBeforeRender() {
        // The list is drawn from the filtered set, so the range has to follow it as well.
        var hiddenRows = Math.max(0, menu.filteredCpuList.cpus().size() - rows);
        scrollbar.setRange(0, hiddenRows, Math.max(1, rows / 3));
    }

    @Override
    public void drawBackgroundLayer(GuiGraphics guiGraphics, Rect2i bounds, Point mouse) {
        var x = bounds.getX() + this.bounds.getX();
        var y = bounds.getY() + this.bounds.getY();
        this.background.draw(guiGraphics, x, y, this.rows);

        // Move to first button
        x += 8;
        y += HEADER_HEIGHT;

        var pose = guiGraphics.pose();

        var minecraft = Minecraft.getInstance();
        var font = minecraft.font;
        var textColorArgb = textColor.toARGB();
        var cpus = menu.filteredCpuList.cpus().subList(
                Mth.clamp(scrollbar.getCurrentScroll(), 0, menu.filteredCpuList.cpus().size()),
                Mth.clamp(scrollbar.getCurrentScroll() + rows, 0, menu.filteredCpuList.cpus().size()));
        for (var cpu : cpus) {
            if (cpu.serial() == menu.getSelectedCpuSerial()) {
                buttonBgSelected.dest(x, y).blit(guiGraphics);
            } else {
                buttonBg.dest(x, y).blit(guiGraphics);
            }

            var name = getCpuName(cpu);
            pose.pushPose();
            pose.translate(x + 3, y + 2, 0);
            pose.scale(0.666f, 0.666f, 1);
            guiGraphics.drawString(font, name, 0, 0, textColorArgb, false);
            pose.popPose();

            var currentJob = cpu.currentJob();
            if (currentJob != null) {
                // Show what was initially requested
                if (cpu.paused()) {
                    drawPauseIcon(guiGraphics, x + 3, y + 10);
                } else {
                    drawIcon(guiGraphics, Icon.S_CRAFT, x + 2, y + 9);
                }
                var craftAmt = currentJob.what().formatAmount(currentJob.amount(), AmountFormat.SLOT);
                drawScaledText(guiGraphics, font, craftAmt, textColorArgb, x + 14, y + 13);
                drawScaledKey(minecraft, guiGraphics, currentJob.what(), x + 55, y + 9);

                // Draw a bar at the bottom of the button to indicate job progress
                var progress = (int) (cpu.progress() * (buttonBg.getSrcWidth() - 1));
                guiGraphics.fill(
                        x + 1,
                        y + buttonBg.getSrcHeight() - 3,
                        x + 1 + progress,
                        y + buttonBg.getSrcHeight() - 2,
                        cpu.paused() ? 0xFFFFAA00
                                : menu.getSelectedCpuSerial() == cpu.serial() ? 0xFF7da9d2 : selectedColor);
            } else {
                drawIcon(guiGraphics, Icon.S_STORAGE, x + 24, y + 9);
                drawScaledText(guiGraphics, font, formatStorage(cpu), textColorArgb, x + 36, y + 13);

                if (cpu.coProcessors() > 0) {
                    drawIcon(guiGraphics, Icon.S_PROCESSOR, x + 2, y + 9);
                    drawScaledText(guiGraphics, font, ReadableNumberConverter.format(cpu.coProcessors(), 3),
                            textColorArgb, x + 14, y + 13);
                }

                switch (cpu.mode()) {
                    case PLAYER_ONLY -> drawIcon(guiGraphics, Icon.S_TERMINAL, x + 55, y + 9);
                    case MACHINE_ONLY -> drawIcon(guiGraphics, Icon.S_MACHINE, x + 55, y + 9);
                }
            }

            y += buttonBg.getSrcHeight() + 1;
        }
    }

    private static void drawIcon(GuiGraphics guiGraphics, Icon icon, int x, int y) {
        icon.getBlitter().dest(x, y).blit(guiGraphics);
    }

    private static void drawPauseIcon(GuiGraphics guiGraphics, int x, int y) {
        guiGraphics.fill(x, y, x + 2, y + 7, 0xFFFFAA00);
        guiGraphics.fill(x + 4, y, x + 6, y + 7, 0xFFFFAA00);
    }

    private static void drawScaledText(GuiGraphics guiGraphics, Font font, String text, int color, int x, int y) {
        var pose = guiGraphics.pose();
        pose.pushPose();
        pose.translate(x, y, 0);
        pose.scale(0.666f, 0.666f, 1);
        guiGraphics.drawString(font, text, 0, 0, color, false);
        pose.popPose();
    }

    private static void drawScaledKey(Minecraft minecraft, GuiGraphics guiGraphics, AEKey what, int x, int y) {
        var pose = guiGraphics.pose();
        pose.pushPose();
        pose.translate(x, y, 0);
        pose.scale(0.666f, 0.666f, 1);
        AEKeyRendering.drawInGui(minecraft, guiGraphics, 0, 0, what);
        pose.popPose();
    }

    private String formatStorage(CraftingStatusMenu.CraftingCpuListEntry cpu) {
        return ReadableNumberConverter.format(cpu.storage(), 3);
    }

    private Component getCpuName(CraftingStatusMenu.CraftingCpuListEntry cpu) {
        return cpu.name() != null ? cpu.name()
                : GuiText.CPUs.text().append(" #").append(Integer.toString(cpu.serial()));
    }
}
