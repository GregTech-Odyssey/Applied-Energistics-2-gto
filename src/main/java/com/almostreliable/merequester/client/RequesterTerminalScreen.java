package com.almostreliable.merequester.client;

import static com.almostreliable.merequester.Utils.f;

import java.util.ArrayList;
import java.util.Collections;

import javax.annotation.Nullable;

import com.almostreliable.merequester.MERequester;
import com.almostreliable.merequester.Utils;
import com.almostreliable.merequester.client.abstraction.AbstractRequesterScreen;
import com.almostreliable.merequester.client.abstraction.RequesterReference;
import com.almostreliable.merequester.network.RequesterSyncPacket;
import com.almostreliable.merequester.platform.Platform;
import com.almostreliable.merequester.terminal.RequesterTerminalMenu;
import com.google.common.collect.HashMultimap;

import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import appeng.api.config.Settings;
import appeng.api.config.TerminalStyle;
import appeng.api.stacks.AEKey;
import appeng.client.gui.style.ScreenStyle;
import appeng.client.gui.widgets.AETextField;
import appeng.client.gui.widgets.SettingToggleButton;
import appeng.core.AEConfig;
import appeng.core.localization.GuiText;

public class RequesterTerminalScreen<T extends RequesterTerminalMenu> extends AbstractRequesterScreen<T> {

    private static final ResourceLocation TEXTURE = Utils.getRL(f("textures/gui/{}.png", MERequester.TERMINAL_ID));
    private static final Rect2i FOOTER_BBOX = new Rect2i(0, 133, GUI_WIDTH, GUI_FOOTER_HEIGHT);

    private final Long2ObjectOpenHashMap<RequesterReference> byId = new Long2ObjectOpenHashMap<>();
    private final HashMultimap<String, RequesterReference> byName = HashMultimap.create();

    private final ArrayList<String> requesterNames = new ArrayList<>();
    private final AETextField searchField;

    public RequesterTerminalScreen(
            T menu, Inventory playerInventory, Component name, ScreenStyle style) {
        super(menu, playerInventory, name, style, TEXTURE);

        addToLeftToolbar(new SettingToggleButton<>(
                Settings.TERMINAL_STYLE,
                AEConfig.instance().getTerminalStyle(),
                this::toggleTerminalStyle));

        searchField = widgets.addTextField("search");
        searchField.setResponder(str -> refreshList());
        searchField.setPlaceholder(GuiText.SearchPlaceholder.text());
    }

    @Override
    public boolean mouseClicked(double mX, double mY, int button) {
        if (button == 1 && searchField.isMouseOver(mX, mY)) {
            searchField.setValue("");
        }
        return super.mouseClicked(mX, mY, button);
    }

    @Override
    public boolean charTyped(char character, int key) {
        return character == ' ' && searchField.isFocused() && searchField.getValue().isEmpty()
                || super.charTyped(character, key);
    }

    @Override
    protected void init() {
        var availableHeight = height - 2 * config.getTerminalMargin();
        var possibleRows = (availableHeight - GUI_HEADER_HEIGHT - GUI_FOOTER_HEIGHT) / ROW_HEIGHT;
        rowAmount = Math.max(MIN_ROW_COUNT, config.getTerminalStyle().getRows(possibleRows));

        super.init();

        setInitialFocus(searchField);
    }

    @Override
    protected void clear() {
        byId.clear();
    }

    @Override
    public void updateFromMenu(long id, String name, long sortBy, RequesterSyncPacket.Slot[] slots) {
        // Search depends on names and keys. Counts, enabled flags and job progress update the rows in place.
        if (!refreshList && !searchField.getValue().isEmpty()) {
            var requester = byId.get(id);
            if (requester != null) {
                for (var slot : slots) {
                    if (requester.getRequests().getKey(slot.index()) != slot.key()) {
                        refreshList = true;
                        break;
                    }
                }
            }
        }
        super.updateFromMenu(id, name, sortBy, slots);
    }

    @Override
    protected void refreshList() {
        refreshList = false;
        byName.clear();

        var searchQuery = searchField.getValue().toLowerCase();
        for (var requester : byId.values()) {
            boolean found = searchQuery.isEmpty();
            if (!found) {
                var requests = requester.getRequests();
                for (var i = 0; i < requests.size(); i++) {
                    found = keyMatchesSearchQuery(requests.getKey(i), searchQuery);
                    if (found)
                        break;
                }
            }

            if (found || requester.getSearchName().contains(searchQuery)) {
                byName.put(requester.getDisplayName(), requester);
            }
        }

        requesterNames.clear();
        requesterNames.addAll(byName.keySet());
        Collections.sort(requesterNames);

        lines.clear();
        lines.ensureCapacity(requesterNames.size() + byId.size() * Platform.getRequestLimit());

        for (var name : requesterNames) {
            var requesters = new ArrayList<>(byName.get(name));
            lines.add(requesters.size() > 1 ? f("{} ({})", name, requesters.size()) : name);
            Collections.sort(requesters);
            for (var requester : requesters) {
                for (var i = 0; i < requester.getRequests().size(); i++) {
                    lines.add(requester.getRequests().get(i));
                }
            }
        }

        resetScrollbar();
    }

    @Override
    protected RequesterReference getById(long requesterId, String name, long sortBy) {
        RequesterReference requester = byId.get(requesterId);
        if (requester == null) {
            requester = new RequesterReference(requesterId, name, sortBy);
            byId.put(requesterId, requester);
            refreshList = true;
        }
        return requester;
    }

    @Override
    protected Rect2i getFooterBounds() {
        return FOOTER_BBOX;
    }

    private void toggleTerminalStyle(SettingToggleButton<TerminalStyle> button, boolean backwards) {
        TerminalStyle next = button.getNextValue(backwards);
        AEConfig.instance().setTerminalStyle(next);
        button.set(next);
        reinitialize();
    }

    @SuppressWarnings("SuspiciousMethodCalls")
    private void reinitialize() {
        children().removeAll(renderables);
        renderables.clear();
        init();
    }

    private boolean keyMatchesSearchQuery(@Nullable AEKey key, String searchTerm) {
        return key != null && key.getDisplayName().getString().toLowerCase().contains(searchTerm);
    }

}
