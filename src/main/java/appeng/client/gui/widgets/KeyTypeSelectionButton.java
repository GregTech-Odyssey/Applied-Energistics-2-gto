package appeng.client.gui.widgets;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.jetbrains.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import appeng.api.config.KeyTypeSelection;
import appeng.api.config.TypeFilter;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypes;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.Icon;
import appeng.core.localization.ButtonToolTips;

import com.gto.ae.core.localization.ExtendedLangs;

/**
 * Toolbar button displaying the active {@link KeyTypeSelection}: left-click opens the multi-select overlay, right-click
 * cycles ALL / ITEMS / FLUIDS presets.
 */
public final class KeyTypeSelectionButton extends IconButton {
    private final Predicate<AEKeyType<?>> filter;
    private final Consumer<KeyTypeSelection> onChange;
    private KeyTypeSelection selection;

    public KeyTypeSelectionButton(KeyTypeSelection initial, Predicate<AEKeyType<?>> filter,
            Consumer<KeyTypeSelection> onChange) {
        super(null);
        this.selection = initial;
        this.filter = filter;
        this.onChange = onChange;
    }

    public void set(KeyTypeSelection selection) {
        this.selection = selection;
    }

    public KeyTypeSelection getSelection() {
        return selection;
    }

    @Override
    public void onPress() {
        var mc = Minecraft.getInstance();
        Screen current = mc.screen;
        if (current instanceof AEBaseScreen<?> aeScreen && aeScreen.isHandlingRightClick()) {
            TypeFilter next = switch (selection.toTypeFilter()) {
                case ALL -> TypeFilter.ITEMS;
                case ITEMS -> TypeFilter.FLUIDS;
                case FLUIDS -> TypeFilter.ALL;
            };
            selection = KeyTypeSelection.fromTypeFilter(next);
            onChange.accept(selection);
            return;
        }
        if (current != null) {
            mc.pushGuiLayer(new KeyTypeSelectionScreen(current, selection, filter, next -> {
                this.selection = next;
                this.onChange.accept(next);
            }));
        }
    }

    @Override
    protected @Nullable Icon getIcon() {
        return switch (selection.toTypeFilter()) {
            case ITEMS -> Icon.TYPE_FILTER_ITEMS;
            case FLUIDS -> Icon.TYPE_FILTER_FLUIDS;
            case ALL -> Icon.TYPE_FILTER_ALL;
        };
    }

    @Override
    public List<Component> getTooltipMessage() {
        var lines = new ArrayList<Component>();
        lines.add(ButtonToolTips.TypeFilter.text());
        for (AEKeyType<?> type : AEKeyTypes.getAll()) {
            if (!filter.test(type)) {
                continue;
            }
            boolean included = selection.includes(type);
            lines.add(Component.literal(included ? "✓ " : "✗ ")
                    .append(type.getDescription())
                    .withStyle(included ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY));
        }
        lines.add(ExtendedLangs.KeyTypeFilterHint.text().withStyle(ChatFormatting.GRAY));
        return lines;
    }
}
