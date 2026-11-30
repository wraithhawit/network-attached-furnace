package io.github.wraithhawit.naf;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.Slot;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

@EventBusSubscriber(modid = Naf.ID, value = Dist.CLIENT)
final class NafClient {
    private static final String SORT_EITHER = "key.invtweaks_sort_either.desc";

    private NafClient() {
    }

    @SubscribeEvent
    static void registerScreens(RegisterMenuScreensEvent event) {
        event.register(Naf.MENU.get(), NafScreen::new);
    }

    // Inventory Tweaks handles player inventory sorting separately from its container blacklist.
    @SubscribeEvent(priority = EventPriority.LOWEST)
    static void removeSortButtons(ScreenEvent.Init.Post event) {
        if (event.getScreen() instanceof NafScreen) {
            event.getListenersList().stream()
                    .filter(listener -> listener.getClass().getName().equals("invtweaks.gui.InvTweaksButtonSort"))
                    .toList()
                    .forEach(event::removeListener);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void blockMouseSort(ScreenEvent.MouseButtonPressed.Pre event) {
        if (!(event.getScreen() instanceof NafScreen screen)) {
            return;
        }
        Slot hoveredSlot = screen.getSlotUnderMouse();
        if (hoveredSlot == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        // Inventory Tweaks leaves creative pick block alone on occupied slots.
        if (minecraft.player != null && minecraft.player.hasInfiniteMaterials() && hoveredSlot.hasItem()) {
            return;
        }
        for (KeyMapping mapping : minecraft.options.keyMappings) {
            if (mapping.getName().equals(SORT_EITHER) && mapping.getKeyConflictContext().isActive()
                    && mapping.matchesMouse(event.getButton())) {
                event.setCanceled(true);
                return;
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void blockKeyboardSort(ScreenEvent.KeyPressed.Pre event) {
        if (!(event.getScreen() instanceof NafScreen)) {
            return;
        }
        InputConstants.Key key = InputConstants.getKey(event.getKeyCode(), event.getScanCode());
        for (KeyMapping mapping : Minecraft.getInstance().options.keyMappings) {
            if (isSortMapping(mapping.getName()) && mapping.isActiveAndMatches(key)) {
                event.setCanceled(true);
                return;
            }
        }
    }

    private static boolean isSortMapping(String name) {
        return name.equals(SORT_EITHER) || name.equals("key.invtweaks_sort_player.desc")
                || name.equals("key.invtweaks_sort_inventory.desc");
    }
}
