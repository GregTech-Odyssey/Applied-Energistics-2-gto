package de.mari_023.ae2wtlib;

import java.util.HashMap;
import java.util.Objects;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.InterModEnqueueEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegisterEvent;

import de.mari_023.ae2wtlib.curio.CurioLocator;
import de.mari_023.ae2wtlib.wct.CraftingTerminalHandler;

import appeng.menu.locator.MenuLocators;

@Mod(AE2wtlib.MOD_NAME)
@Mod.EventBusSubscriber(modid = AE2wtlib.MOD_NAME)
public class AE2wtlibForge {
    public static final HashMap<String, Item> ITEMS = new HashMap<>();

    public static final DeferredRegister<RecipeSerializer<?>> RECIPES = DeferredRegister.create(
            ForgeRegistries.RECIPE_SERIALIZERS,
            AE2wtlib.MOD_NAME);

    public AE2wtlibForge() {
        AE2wtlibConfig.init();
        if (Platform.trinketsPresent()) {
            MenuLocators.register(CurioLocator.class, CurioLocator::writeToPacket, CurioLocator::readFromPacket);
        }
        IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();
        RECIPES.register(modEventBus);
        // ExtendedAE 在 common setup 中注册终端，此后才能确定万能终端的能源卡上限。
        modEventBus
                .addListener((InterModEnqueueEvent event) -> event.enqueueWork(UpgradeHelper::addUniversalEnergyCards));
        modEventBus.addListener((RegisterEvent event) -> {
            if (event.getRegistryKey().equals(ForgeRegistries.MENU_TYPES.getRegistryKey())) {
                AE2wtlib.registerMenus();
            } else if (event.getRegistryKey().equals(ForgeRegistries.ITEMS.getRegistryKey())) {
                AE2wtlib.createItems();
                for (var entry : ITEMS.entrySet()) {
                    ForgeRegistries.ITEMS.register(new ResourceLocation(AE2wtlib.MOD_NAME, entry.getKey()),
                            entry.getValue());
                }
                AE2wtlib.onAe2Initialized();
            } else if (event.getRegistryKey().equals(Registries.CREATIVE_MODE_TAB)) {
                AE2WTLibCreativeTab.init(Objects.requireNonNull(event.getVanillaRegistry()));
            }
        });
    }

    @SubscribeEvent
    public static void handle(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        var item = event.getItem();
        var result = event.getResultStack();
        if (!result.isEmpty() && !ItemStack.isSameItemSameTags(item, result)) {
            return;
        }
        AE2wtlibEvents.restock(player, item, result.getCount(), event::setResultStack, player.getUsedItemHand());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void handle(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.isCanceled()) {
            return;
        }
        var item = event.getItemStack();
        AE2wtlibEvents.restock(player, item, item.getCount(), stack -> player.setItemInHand(event.getHand(), stack),
                event.getHand(), false);
    }

    @SubscribeEvent(priority = EventPriority.NORMAL)
    public static void handle(EntityItemPickupEvent event) {
        if (event.isCanceled()) {
            return;
        }
        event.setCanceled(AE2wtlibEvents.insertStackInME(event.getItem().getItem(), event.getEntity()));
    }

    @SubscribeEvent
    public static void handle(PlayerEvent.PlayerLoggedOutEvent event) {
        CraftingTerminalHandler.removePlayer(event.getEntity());
    }

    @SubscribeEvent
    public static void handle(PlayerEvent.Clone event) {
        CraftingTerminalHandler.removePlayer(event.getOriginal());
    }

    @SubscribeEvent
    public static void handle(ServerStoppedEvent event) {
        CraftingTerminalHandler.clearServerPlayers();
    }
}
