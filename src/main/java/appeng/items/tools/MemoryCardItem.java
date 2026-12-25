/*
 * This file is part of Applied Energistics 2.
 * Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved.
 *
 * Applied Energistics 2 is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Applied Energistics 2 is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Applied Energistics 2.  If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.items.tools;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.jetbrains.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.ResourceLocationException;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeableLeatherItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;

import appeng.api.config.IKeyTypeSelectionHost;
import appeng.api.config.KeyTypeSelection;
import appeng.api.config.Setting;
import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.implementations.items.IMemoryCard;
import appeng.api.implementations.items.MemoryCardMessages;
import appeng.api.inventories.InternalInventory;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.api.upgrades.IUpgradeableObject;
import appeng.api.util.AEColor;
import appeng.api.util.IConfigurableObject;
import appeng.client.gui.widgets.SettingToggleButton;
import appeng.client.render.SlotGridTooltipComponent;
import appeng.core.AELog;
import appeng.core.localization.GuiText;
import appeng.core.localization.InGameTooltip;
import appeng.core.localization.PlayerMessages;
import appeng.core.localization.Tooltips;
import appeng.helpers.IConfigInvHost;
import appeng.helpers.IPriorityHost;
import appeng.helpers.patternprovider.PatternProviderLogic;
import appeng.items.AEBaseItem;
import appeng.util.InteractionUtil;
import appeng.util.Platform;
import appeng.util.inv.PlayerInternalInventory;

import com.gto.ae.core.localization.ExtendedLangs;

public class MemoryCardItem extends AEBaseItem implements IMemoryCard, DyeableLeatherItem {

    private static final int DEFAULT_BASE_COLOR = 0x9cd3ff;
    private static final String BLANK_SETTINGS_NAME = GuiText.Blank.getTranslationKey();
    private static final String SAVED_SETTINGS_TOOLTIP = ExtendedLangs.MemoryCardSavedSettings.getTranslationKey();
    private static final Component NO_SAVED_SETTINGS_TOOLTIP = ExtendedLangs.MemoryCardNoSavedSettings.text();
    private static final String SETTING_LINE_TOOLTIP = ExtendedLangs.MemoryCardSettingLine.getTranslationKey();
    private static final String MORE_PATTERNS_TOOLTIP = ExtendedLangs.MemoryCardMorePatterns.getTranslationKey();
    private static final Component UPGRADES_LABEL = Component.translatable(SETTING_LINE_TOOLTIP,
            SettingsCategory.UPGRADES.getLabel(), "");
    private static final Component PATTERNS_LABEL = Component.translatable(SETTING_LINE_TOOLTIP,
            GuiText.Patterns.text(),
            "");
    private static final int MAX_VISIBLE_PATTERNS = 9;
    private static final String NBT_UPGRADE_SLOTS = "upgradeSlots";
    private static final Component SETTING_ENABLED_TOOLTIP = ExtendedLangs.MemoryCardSettingEnabled.text();
    private static final Component SETTING_DISABLED_TOOLTIP = ExtendedLangs.MemoryCardSettingDisabled.text();
    private static final Component NO_UPGRADES_TOOLTIP = GuiText.Nothing.text();
    private static final Component PRIORITY_TOOLTIP = GuiText.Priority.text();

    private static final AEColor[] DEFAULT_COLOR_CODE = new AEColor[] { AEColor.TRANSPARENT, AEColor.TRANSPARENT,
            AEColor.TRANSPARENT, AEColor.TRANSPARENT, AEColor.TRANSPARENT, AEColor.TRANSPARENT, AEColor.TRANSPARENT,
            AEColor.TRANSPARENT, };

    public MemoryCardItem(Item.Properties properties) {
        super(properties);
    }

    public static Set<SettingsCategory> exportGenericSettings(Object exportFrom, CompoundTag output) {
        var exported = EnumSet.noneOf(SettingsCategory.class);

        if (exportFrom instanceof IUpgradeableObject upgradeableObject) {
            MemoryCardItem.storeUpgrades(upgradeableObject, output);
            exported.add(SettingsCategory.UPGRADES);
        }

        if (exportFrom instanceof IConfigurableObject configurableObject) {
            var config = configurableObject.getConfigManager();
            config.writeToNBT(output);
            if (exportFrom instanceof IKeyTypeSelectionHost host && host.canConfigureKeyTypeSelection()) {
                var selection = host.getKeyTypeSelection();
                if (selection.isAll()) {
                    var all = new CompoundTag();
                    all.putBoolean(KeyTypeSelection.NBT_ALL, true);
                    output.put(KeyTypeSelection.NBT_KEY, all);
                } else {
                    selection.writeToNBT(output);
                }
            }
            exported.add(SettingsCategory.SETTINGS);
        }

        if (exportFrom instanceof IPriorityHost pHost) {
            output.putInt("priority", pHost.getPriority());
            exported.add(SettingsCategory.PRIORITY);
        }

        if (exportFrom instanceof IConfigInvHost configInvHost) {
            configInvHost.getConfig().writeToChildTag(output, "config");
            exported.add(SettingsCategory.CONFIG_INV);
        }

        return exported;
    }

    public static Set<SettingsCategory> importGenericSettings(Object importTo, CompoundTag input,
            @Nullable Player player) {
        var imported = EnumSet.noneOf(SettingsCategory.class);

        if (player != null && importTo instanceof IUpgradeableObject upgradeableObject) {
            if (restoreUpgrades(player, input, upgradeableObject)) {
                imported.add(SettingsCategory.UPGRADES);
            }
        }

        if (importTo instanceof IConfigurableObject configurableObject) {
            var config = configurableObject.getConfigManager();
            if (config.readFromNBT(input)) {
                imported.add(SettingsCategory.SETTINGS);
            }
            if (importTo instanceof IKeyTypeSelectionHost host && host.canConfigureKeyTypeSelection()
                    && (input.contains(KeyTypeSelection.NBT_KEY, Tag.TAG_COMPOUND)
                            || input.contains(Settings.TYPE_FILTER.getName(), Tag.TAG_STRING))) {
                host.setKeyTypeSelection(KeyTypeSelection.readFromNBT(input).filter(host::supportsKeyTypeForFilter));
                imported.add(SettingsCategory.SETTINGS);
            }
        }

        if (importTo instanceof IPriorityHost pHost && input.contains("priority", Tag.TAG_INT)) {
            pHost.setPriority(input.getInt("priority"));
            imported.add(SettingsCategory.PRIORITY);
        }

        if (importTo instanceof IConfigInvHost configInvHost && input.contains("config")) {
            configInvHost.getConfig().readFromChildTag(input, "config");
            imported.add(SettingsCategory.CONFIG_INV);
        }

        return imported;
    }

    public static void importGenericSettingsAndNotify(Object importTo, CompoundTag input, @Nullable Player player) {
        var imported = importGenericSettings(importTo, input, player);

        if (player != null && !player.getCommandSenderWorld().isClientSide()) {
            if (imported.isEmpty()) {
                player.displayClientMessage(PlayerMessages.InvalidMachine.text(), true);
            } else {
                var restored = Tooltips.conjunction(imported.stream().map(SettingsCategory::getLabel).toList());
                player.displayClientMessage(PlayerMessages.InvalidMachinePartiallyRestored.text(restored), true);
            }
        }
    }

    private static void storeUpgrades(IUpgradeableObject upgradeableObject, CompoundTag output) {
        // Accumulate upgrades as itemId->count NBT
        var desiredUpgradesTag = new CompoundTag();
        var slotContents = new ListTag();
        var upgrades = upgradeableObject.getUpgrades();
        for (int slot = 0; slot < upgrades.size(); slot++) {
            var slotTag = new CompoundTag();
            slotContents.add(slotTag);
            var upgrade = upgrades.getStackInSlot(slot);
            if (upgrade.isEmpty()) {
                continue;
            }
            var itemId = BuiltInRegistries.ITEM.getKey(upgrade.getItem());
            if (itemId.equals(BuiltInRegistries.ITEM.getDefaultKey())) {
                AELog.warn("Cannot save unregistered upgrade to memory card %s", upgrade.getItem());
                continue;
            }
            var key = itemId.toString();
            desiredUpgradesTag.putInt(key, desiredUpgradesTag.getInt(key) + upgrade.getCount());
            upgrade.save(slotTag);
        }

        output.put("upgrades", desiredUpgradesTag);
        if (!slotContents.isEmpty()) {
            output.put(NBT_UPGRADE_SLOTS, slotContents);
        }
    }

    private static boolean restoreUpgrades(Player player, CompoundTag input, IUpgradeableObject upgradeableObject) {
        if (!input.contains("upgrades", Tag.TAG_COMPOUND)) {
            return false;
        }

        var desiredUpgradesTag = input.getCompound("upgrades");
        var desiredUpgrades = new Reference2IntOpenHashMap<Item>();
        for (String itemIdStr : desiredUpgradesTag.getAllKeys()) {
            ResourceLocation itemId;
            try {
                itemId = new ResourceLocation(itemIdStr);
            } catch (ResourceLocationException e) {
                AELog.warn("Memory card contains invalid item id %s", itemIdStr);
                continue;
            }

            var item = BuiltInRegistries.ITEM.getOptional(itemId).orElse(null);
            if (item == null) {
                AELog.warn("Memory card contains unknown item id %s", itemId);
                continue;
            }

            int desiredCount = desiredUpgradesTag.getInt(itemIdStr);
            if (desiredCount > 0) {
                desiredUpgrades.put(item, desiredCount);
            }
        }

        var upgrades = upgradeableObject.getUpgrades();

        // In creative mode, just set it exactly as the memory card says
        if (player.getAbilities().instabuild) {
            // Clear it out first
            for (int i = 0; i < upgrades.size(); i++) {
                upgrades.setItemDirect(i, ItemStack.EMPTY);
            }
            for (ObjectIterator<Reference2IntMap.Entry<Item>> it = desiredUpgrades.reference2IntEntrySet()
                    .fastIterator(); it.hasNext();) {
                var entry = it.next();
                upgrades.addItems(new ItemStack(entry.getKey(), entry.getIntValue()));
            }
            return true;
        }

        var upgradeSources = new ArrayList<InternalInventory>();
        upgradeSources.add(new PlayerInternalInventory(player.getInventory()));

        // Search the player for a network tool
        var networkTool = NetworkToolItem.findNetworkToolInv(player);
        if (networkTool != null) {
            upgradeSources.add(networkTool.getInventory());
        }

        // Move out excess
        for (int i = 0; i < upgrades.size(); i++) {
            var current = upgrades.getStackInSlot(i);
            if (current.isEmpty()) {
                continue;
            }

            var desiredCount = desiredUpgrades.getOrDefault(current.getItem(), 0);
            var totalInstalled = upgradeableObject.getInstalledUpgrades(current.getItem());
            var toRemove = totalInstalled - desiredCount;
            if (toRemove > 0) {
                var removed = upgrades.extractItem(i, toRemove, false);

                for (var upgradeSource : upgradeSources) {
                    if (!removed.isEmpty()) {
                        removed = upgradeSource.addItems(removed);
                    }
                }
                if (!removed.isEmpty()) {
                    player.drop(removed, false);
                }
            }
        }

        // Move in what's still missing
        for (var entry : desiredUpgrades.entrySet()) {
            var missingAmount = entry.getValue() - upgradeableObject.getInstalledUpgrades(entry.getKey());
            if (missingAmount > 0) {
                var potential = new ItemStack(entry.getKey(), missingAmount);
                // Determine how many can we *actually* insert
                var overflow = upgrades.addItems(potential, true);
                if (!overflow.isEmpty()) {
                    missingAmount -= overflow.getCount();
                }

                // Try getting them from the network tool or player inventory
                for (var upgradeSource : upgradeSources) {
                    var cards = upgradeSource.removeItems(missingAmount, potential, null);
                    if (!cards.isEmpty()) {
                        overflow = upgrades.addItems(cards);
                        if (!overflow.isEmpty()) {
                            player.getInventory().placeItemBackInInventory(overflow);
                        }
                        missingAmount -= cards.getCount();
                    }
                    if (missingAmount <= 0) {
                        break;
                    }
                }

                if (missingAmount > 0 && !player.level().isClientSide()) {
                    player.displayClientMessage(
                            PlayerMessages.MissingUpgrades.text(entry.getKey().getDescription(), missingAmount), true);
                }
            }
        }
        return true;
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void appendHoverText(ItemStack stack, Level level, List<Component> lines,
            TooltipFlag advancedTooltips) {
        String settingsName = getSettingsName(stack);
        if (BLANK_SETTINGS_NAME.equals(settingsName)) {
            lines.add(Tooltips.of(NO_SAVED_SETTINGS_TOOLTIP));
            return;
        }

        lines.add(Tooltips.of(Component.translatable(SAVED_SETTINGS_TOOLTIP, getSettingsTranslation(settingsName))));

        final CompoundTag data = stack.getTagElement("Data");
        if (data == null) {
            return;
        }
        if (data.contains("upgrades", Tag.TAG_COMPOUND)) {
            appendUpgradeTooltips(data, lines);
        }
        if (data.contains(PatternProviderLogic.NBT_MEMORY_CARD_PATTERN_CAPACITY, Tag.TAG_INT)
                || data.contains(PatternProviderLogic.NBT_MEMORY_CARD_PATTERNS, Tag.TAG_LIST)) {
            appendPatternTooltip(data, level, lines);
        }

        String autoExport = Settings.AUTO_EXPORT.getName();
        if (data.contains(autoExport, Tag.TAG_STRING)) {
            appendSettingTooltip(Settings.AUTO_EXPORT, data.getString(autoExport), lines);
        }
        for (String key : data.getAllKeys()) {
            if (!key.equals(autoExport) && data.contains(key, Tag.TAG_STRING)) {
                var setting = Settings.get(key);
                if (setting != null) {
                    appendSettingTooltip(setting, data.getString(key), lines);
                }
            }
        }

        if (data.contains("priority", Tag.TAG_INT)) {
            appendSettingLine(lines, PRIORITY_TOOLTIP, data.getInt("priority"));
        }

        if (data.contains("tooltip")) {
            lines.add(Tooltips.of(getSettingsTranslation(data.getString("tooltip"))));
        }

        if (data.contains("p2pFreq")) {
            final short freq = data.getShort("p2pFreq");
            var freqTooltip = Platform.p2p().toColoredHexString(freq).withStyle(ChatFormatting.BOLD);

            lines.add(Tooltips.of(Component.translatable(InGameTooltip.P2PFrequency.getTranslationKey(), freqTooltip)));
        }
    }

    @OnlyIn(Dist.CLIENT)
    private static void appendUpgradeTooltips(CompoundTag data, List<Component> lines) {
        var slotContents = data.getList(NBT_UPGRADE_SLOTS, Tag.TAG_COMPOUND);
        if (!slotContents.isEmpty()) {
            var stacks = new ObjectArrayList<GenericStack>(slotContents.size());
            for (int slot = 0; slot < slotContents.size(); slot++) {
                var itemTag = slotContents.getCompound(slot);
                stacks.add(itemTag.isEmpty() ? null : readSlotStack(itemTag));
            }
            lines.add(new SlotGridTooltipComponent(UPGRADES_LABEL, stacks, null,
                    SlotGridTooltipComponent.Amounts.MULTIPLE).asText());
            return;
        }

        var upgrades = data.getCompound("upgrades");
        var stacks = new ObjectArrayList<GenericStack>(upgrades.size());
        for (String key : upgrades.getAllKeys()) {
            int count = upgrades.getInt(key);
            var id = ResourceLocation.tryParse(key);
            if (count <= 0 || id == null) {
                continue;
            }

            var item = BuiltInRegistries.ITEM.get(id);
            if (item != Items.AIR) {
                stacks.add(new GenericStack(AEItemKey.of(item), count));
            }
        }
        if (stacks.isEmpty()) {
            appendSettingLine(lines, SettingsCategory.UPGRADES.getLabel(), NO_UPGRADES_TOOLTIP);
        } else {
            lines.add(new SlotGridTooltipComponent(UPGRADES_LABEL, stacks, null,
                    SlotGridTooltipComponent.Amounts.MULTIPLE).asText());
        }
    }

    @OnlyIn(Dist.CLIENT)
    private static void appendPatternTooltip(CompoundTag data, @Nullable Level level, List<Component> lines) {
        int visible = data.contains(PatternProviderLogic.NBT_MEMORY_CARD_PATTERN_CAPACITY, Tag.TAG_INT)
                ? Math.clamp(data.getInt(PatternProviderLogic.NBT_MEMORY_CARD_PATTERN_CAPACITY), 0,
                        MAX_VISIBLE_PATTERNS)
                : MAX_VISIBLE_PATTERNS;
        if (visible == 0) {
            return;
        }
        var outputs = new GenericStack[visible];
        int remaining = 0;
        var patterns = data.getList(PatternProviderLogic.NBT_MEMORY_CARD_PATTERNS, Tag.TAG_COMPOUND);
        for (int i = 0; i < patterns.size(); i++) {
            var itemTag = patterns.getCompound(i);
            int slot = itemTag.getInt("Slot");
            if (slot < 0) {
                continue;
            }
            if (slot >= visible) {
                remaining++;
                continue;
            }

            var pattern = ItemStack.of(itemTag.copy());
            if (!pattern.isEmpty()) {
                var details = level == null ? null : PatternDetailsHelper.decodePattern(pattern, level);
                outputs[slot] = details == null ? GenericStack.fromItemStack(pattern) : details.getPrimaryOutput();
            }
        }

        var overflow = remaining > 0 ? Component.translatable(MORE_PATTERNS_TOOLTIP, remaining) : null;
        lines.add(new SlotGridTooltipComponent(PATTERNS_LABEL, Arrays.asList(outputs), overflow,
                SlotGridTooltipComponent.Amounts.NONE).asText());
    }

    @Nullable
    private static GenericStack readSlotStack(CompoundTag itemTag) {
        var stack = ItemStack.of(itemTag.copy());
        return stack.isEmpty() ? null : GenericStack.fromItemStack(stack);
    }

    private static <T extends Enum<T>> void appendSettingTooltip(Setting<T> setting, String savedValue,
            List<Component> lines) {
        for (T value : setting.getValues()) {
            if (!value.name().equals(savedValue)) {
                continue;
            }

            var appearance = SettingToggleButton.getAppearances()
                    .get(new SettingToggleButton.EnumPair<>(setting, value));
            if (appearance != null && appearance.tooltipLines().size() >= 2) {
                var tooltip = appearance.tooltipLines();
                Component description = tooltip.get(1);
                if (setting == Settings.AUTO_EXPORT) {
                    description = YesNo.YES.equals(value) ? SETTING_ENABLED_TOOLTIP : SETTING_DISABLED_TOOLTIP;
                }
                appendSettingLine(lines, tooltip.getFirst(), description);
            }
            return;
        }
    }

    private static void appendSettingLine(List<Component> lines, Component label, Object value) {
        lines.add(Tooltips.of(Component.translatable(SETTING_LINE_TOOLTIP, label, value)));
    }

    private static Component getSettingsTranslation(String key) {
        String legacyKey = key.concat(".name");
        return Component.translatable(I18n.exists(legacyKey) ? legacyKey : key);
    }

    @Override
    public void setMemoryCardContents(ItemStack is, String settingsName, CompoundTag data) {
        final CompoundTag c = is.getOrCreateTag();
        c.putString("Config", settingsName);
        c.put("Data", data);
    }

    @Override
    public String getSettingsName(ItemStack is) {
        final CompoundTag c = is.getTag();
        final String name = c == null ? "" : c.getString("Config");
        return name.isEmpty() ? BLANK_SETTINGS_NAME : name;
    }

    @Override
    public CompoundTag getData(ItemStack is) {
        final CompoundTag c = is.getOrCreateTag();
        CompoundTag o = c.getCompound("Data");
        return o.copy();
    }

    @Override
    public AEColor[] getColorCode(ItemStack is) {
        final CompoundTag tag = this.getData(is);

        if (tag.contains(IMemoryCard.NBT_COLOR_CODE, Tag.TAG_INT_ARRAY)) {
            var frequency = tag.getIntArray(IMemoryCard.NBT_COLOR_CODE);
            var colorArray = AEColor.values();

            if (frequency.length == 8) {
                return new AEColor[] { colorArray[frequency[0]], colorArray[frequency[1]], colorArray[frequency[2]],
                        colorArray[frequency[3]], colorArray[frequency[4]], colorArray[frequency[5]],
                        colorArray[frequency[6]], colorArray[frequency[7]], };
            }
        }

        return DEFAULT_COLOR_CODE;
    }

    @Override
    public void notifyUser(Player player, MemoryCardMessages msg) {
        if (player.getCommandSenderWorld().isClientSide()) {
            return;
        }

        switch (msg) {
            case SETTINGS_CLEARED -> player.displayClientMessage(PlayerMessages.SettingCleared.text(), true);
            case INVALID_MACHINE -> player.displayClientMessage(PlayerMessages.InvalidMachine.text(), true);
            case SETTINGS_LOADED -> player.displayClientMessage(PlayerMessages.LoadedSettings.text(), true);
            case SETTINGS_SAVED -> player.displayClientMessage(PlayerMessages.SavedSettings.text(), true);
            case SETTINGS_RESET -> player.displayClientMessage(PlayerMessages.ResetSettings.text(), true);
            default -> {
            }
        }
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (InteractionUtil.isInAlternateUseMode(context.getPlayer())) {
            Level level = context.getLevel();
            if (!level.isClientSide()) {
                this.clearCard(context.getPlayer(), context.getLevel(), context.getHand());
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        } else {
            return super.useOn(context);
        }
    }

    @Override
    public boolean doesSneakBypassUse(ItemStack stack, LevelReader level, BlockPos pos, Player player) {
        return true;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (InteractionUtil.isInAlternateUseMode(player) && !level.isClientSide) {
            this.clearCard(player, level, hand);
        }

        return super.use(level, player, hand);
    }

    private void clearCard(Player player, Level level, InteractionHand hand) {
        final IMemoryCard mem = (IMemoryCard) player.getItemInHand(hand).getItem();
        mem.notifyUser(player, MemoryCardMessages.SETTINGS_CLEARED);
        player.getItemInHand(hand).setTag(null);
    }

    // Override to change the default color
    @Override
    public int getColor(ItemStack stack) {
        CompoundTag compoundTag = stack.getTagElement(TAG_DISPLAY);
        if (compoundTag != null && compoundTag.contains(TAG_COLOR, 99)) {
            return compoundTag.getInt(TAG_COLOR);
        }
        return DEFAULT_BASE_COLOR;
    }

    public static int getTintColor(ItemStack stack, int tintIndex) {
        if (tintIndex == 1 && stack.getItem() instanceof MemoryCardItem memoryCard) {
            return memoryCard.getColor(stack);
        } else {
            // White
            return 0xFFFFFF;
        }
    }
}
