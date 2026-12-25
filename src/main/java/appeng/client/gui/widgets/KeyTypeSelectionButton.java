package appeng.client.gui.widgets;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.jetbrains.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import appeng.api.config.KeyTypeSelection;
import appeng.api.config.TypeFilter;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypes;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.Icon;
import appeng.core.localization.ButtonToolTips;
import appeng.core.sync.network.NetworkHandler;

import com.gto.ae.core.localization.ExtendedLangs;
import com.gto.ae.core.sync.packets.SetKeyTypeSelectionPacket;

/**
 * Toolbar button displaying the active {@link KeyTypeSelection}: left-click opens the multi-select overlay, right-click
 * cycles ALL / ITEMS / FLUIDS presets.
 */
public final class KeyTypeSelectionButton extends IconButton {
    private final Predicate<AEKeyType<?>> filter;
    private final Consumer<KeyTypeSelection> onChange;
    private KeyTypeSelection selection;
    private @Nullable ObjectArrayList<Component> tooltipLines;

    public KeyTypeSelectionButton(KeyTypeSelection initial, Predicate<AEKeyType<?>> filter,
            Consumer<KeyTypeSelection> onChange) {
        super(null);
        this.selection = initial;
        this.filter = filter;
        this.onChange = onChange;
    }

    public void set(KeyTypeSelection selection) {
        if (!this.selection.equals(selection)) {
            this.selection = selection;
            tooltipLines = null;
        }
    }

    public KeyTypeSelection getSelection() {
        return selection;
    }

    @Override
    public void onPress() {
        var mc = Minecraft.getInstance();
        Screen current = mc.screen;
        if (current instanceof AEBaseScreen<?> aeScreen && aeScreen.isHandlingRightClick()) {
            var next = nextPreset(selection, filter);
            if (!selection.equals(next)) {
                applySelection(next, next.isAll());
            }
            return;
        }
        if (current != null) {
            mc.pushGuiLayer(new KeyTypeSelectionScreen(selection, filter, this::applySelection));
        }
    }

    private void applySelection(KeyTypeSelection next, boolean replaceMissing) {
        set(next);
        onChange.accept(next);
        NetworkHandler.instance().sendToServer(new SetKeyTypeSelectionPacket(next, replaceMissing));
    }

    static KeyTypeSelection nextPreset(KeyTypeSelection selection, Predicate<AEKeyType<?>> filter) {
        var current = selection.toTypeFilter();
        if (current == TypeFilter.ALL && filter.test(AEKeyTypes.ITEMS)) {
            return KeyTypeSelection.of(AEKeyTypes.ITEMS);
        }
        if (current != TypeFilter.FLUIDS && filter.test(AEKeyTypes.FLUIDS)) {
            return KeyTypeSelection.of(AEKeyTypes.FLUIDS);
        }
        return KeyTypeSelection.ALL;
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
        if (tooltipLines != null) {
            return tooltipLines;
        }
        var lines = new ObjectArrayList<Component>();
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
        tooltipLines = lines;
        return lines;
    }
}
