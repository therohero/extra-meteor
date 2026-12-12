package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.packets.InventoryEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.ScreenHandlerListSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;

import java.util.List;

public class InstantSteal extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<List<MenuType<?>>> containers = sgGeneral.add(new ScreenHandlerListSetting.Builder()
        .name("containers")
        .description("Which container types to steal from.")
        .defaultValue(MenuType.GENERIC_9x3, MenuType.GENERIC_9x6, MenuType.SHULKER_BOX)
        .build()
    );

    private final Setting<Boolean> autoClose = sgGeneral.add(new BoolSetting.Builder()
        .name("auto-close")
        .description("Close the container right after taking the items.")
        .defaultValue(true)
        .build()
    );

    // The server can resend a container's contents, so remember which one was already handled.
    private AbstractContainerMenu lastMenu;

    public InstantSteal() {
        super(ExtraMeteor.CATEGORY, "instant-steal", "Takes everything from a container the moment it opens.");
    }

    @Override
    public void onDeactivate() {
        lastMenu = null;
    }

    @EventHandler
    private void onInventory(InventoryEvent event) {
        if (mc.player == null) return;

        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == mc.player.inventoryMenu || menu == lastMenu) return;
        if (event.packet.containerId() != menu.containerId || !isWanted(menu)) return;
        lastMenu = menu;

        for (Slot slot : menu.slots) {
            if (slot.container == mc.player.getInventory() || !slot.hasItem()) continue;
            InvUtils.shiftClick().slotId(slot.index);
        }

        if (autoClose.get()) mc.player.closeContainer();
    }

    private boolean isWanted(AbstractContainerMenu menu) {
        try {
            return containers.get().contains(menu.getType());
        } catch (UnsupportedOperationException e) {
            // Some menus, such as horse inventories, have no type.
            return false;
        }
    }
}
