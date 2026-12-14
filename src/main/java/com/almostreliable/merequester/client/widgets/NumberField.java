package com.almostreliable.merequester.client.widgets;

import java.math.BigDecimal;
import java.math.MathContext;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.ParsePosition;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.BooleanSupplier;

import javax.annotation.Nullable;

import com.almostreliable.merequester.Utils;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEKey;
import appeng.client.gui.MathExpressionParser;
import appeng.client.gui.style.PaletteColor;
import appeng.client.gui.style.ScreenStyle;
import appeng.client.gui.widgets.ConfirmableTextField;
import appeng.client.gui.widgets.NumberEntryWidget;
import appeng.core.localization.GuiText;

/**
 * yoinked from {@link NumberEntryWidget}
 */
public class NumberField extends ConfirmableTextField {

    private static final int PADDING = 10;
    private static final int WIDTH = 52;
    private static final int HEIGHT = 12;

    private static final int MIN_VALUE = 0;

    private final int textColor;
    private final int errorColor;
    private final int unitColor;
    private final String name;
    private final DecimalFormat decimalFormat;

    private int amountPerUnit = 1;
    private long displayed = -1;
    private boolean isFluid;
    private OptionalLong parsedValue = OptionalLong.empty();

    NumberField(int x, int y, String name, ScreenStyle style, BooleanSupplier onConfirm) {
        super(style, Minecraft.getInstance().font, x, y, WIDTH, HEIGHT);
        this.name = name;
        textColor = style.getColor(PaletteColor.TEXTFIELD_TEXT).toARGB();
        errorColor = style.getColor(PaletteColor.TEXTFIELD_ERROR).toARGB();
        unitColor = style.getColor(PaletteColor.DEFAULT_TEXT_COLOR).toARGB();

        decimalFormat = new DecimalFormat("#.######", new DecimalFormatSymbols());
        decimalFormat.setParseBigDecimal(true);
        decimalFormat.setNegativePrefix("-");

        setBordered(false);
        setVisible(true);
        setMaxLength(18);
        setLongValue(0);
        setResponder(text -> {
            displayed = -1;
            validate();
        });
        setOnConfirm(() -> {
            if (onConfirm.getAsBoolean()) {
                setFocused(false);
            }
        });
        validate();
    }

    @Override
    public void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partial) {
        super.renderWidget(guiGraphics, mouseX, mouseY, partial);
        if (!isFluid)
            return;
        guiGraphics.drawString(
                Minecraft.getInstance().font,
                "B",
                getX() + WIDTH - PADDING,
                getY(),
                unitColor,
                false);
    }

    private void validate() {
        var tooltip = new ArrayList<Component>();
        var input = getValueInternal();
        parsedValue = OptionalLong.empty();
        if (input.isEmpty()) {
            tooltip.add(GuiText.InvalidNumber.text());
        } else {
            var value = input.get();
            var external = value.multiply(BigDecimal.valueOf(amountPerUnit));
            if (value.scale() > (isFluid ? 3 : 0)) {
                tooltip.add(Utils.translate("tooltip", "whole_number"));
            } else if (value.signum() < 0) {
                tooltip.add(GuiText.NumberLessThanMinValue.text("0"));
            } else if (external.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0) {
                tooltip.add(GuiText.NumberGreaterThanMaxValue
                        .text(decimalFormat.format(convertToInternalValue(Long.MAX_VALUE))));
            } else {
                parsedValue = OptionalLong.of(external.longValue());
                if (!isNumber())
                    tooltip.add(Component.literal("= " + decimalFormat.format(value)));
            }
        }
        setTextColor(parsedValue.isPresent() ? textColor : errorColor);
        setTooltipMessage(tooltip);
    }

    private BigDecimal convertToInternalValue(long externalValue) {
        var divisor = BigDecimal.valueOf(amountPerUnit);
        return BigDecimal.valueOf(externalValue).divide(divisor, MathContext.DECIMAL128);
    }

    OptionalLong getLongValue() {
        return parsedValue;
    }

    void setLongValue(long value) {
        if (displayed == value)
            return;
        var internalValue = convertToInternalValue(Math.max(value, MIN_VALUE));
        setValue(decimalFormat.format(internalValue));
        moveCursorToEnd();
        displayed = value;
    }

    private boolean isNumber() {
        var position = new ParsePosition(0);
        var textValue = getValue().trim();
        decimalFormat.parse(textValue, position);
        return position.getErrorIndex() == -1 && position.getIndex() == textValue.length();
    }

    private Optional<BigDecimal> getValueInternal() {
        return MathExpressionParser.parse(getValue(), decimalFormat);
    }

    @Override
    public void setTooltipMessage(List<Component> tooltipMessage) {
        tooltipMessage.add(0, Utils.translate("tooltip", name));
        super.setTooltipMessage(tooltipMessage);
        if (!isFocused() || (tooltipMessage.size() > 1 && !tooltipMessage.get(1).getString().startsWith("=")))
            return;
        tooltipMessage.add(Component.literal("» ").withStyle(ChatFormatting.AQUA)
                .append(Utils.translate(
                        "tooltip",
                        "enter_to_submit",
                        InputConstants.getKey("key.keyboard.enter").getDisplayName()).withStyle(ChatFormatting.GRAY)));
    }

    @Override
    public void setFocused(boolean isFocused) {
        if (isFocused && !isEditable()) {
            return;
        }
        super.setFocused(isFocused);
    }

    void adjustToType(@Nullable AEKey key) {
        int unit = key == null ? 1 : key.getAmountPerUnit();
        boolean fluid = key instanceof AEFluidKey;
        if (amountPerUnit == unit && isFluid == fluid)
            return;
        amountPerUnit = unit;
        isFluid = fluid;
        displayed = -1;
        validate();
        resize(isFluid ? WIDTH - PADDING : WIDTH, HEIGHT);
    }
}
