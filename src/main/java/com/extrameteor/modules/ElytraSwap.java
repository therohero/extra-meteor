package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.equipment.Equippable;

/** Press jump while falling to put on your elytra and glide; landing puts the chestplate back. */
public class ElytraSwap extends Module {
    // Meteor counts armor from the boots up.
    private static final int CHEST_ARMOR = 2;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> restore = sgGeneral.add(new BoolSetting.Builder()
        .name("restore-chestplate")
        .description("Puts the chestplate back on after landing.")
        .defaultValue(true)
        .build()
    );

    private boolean jumpWasDown;
    private boolean startGliding;
    private boolean swapped;

    public ElytraSwap() {
        super(ExtraMeteor.CATEGORY, "elytra-swap", "Equips your elytra when you press jump mid-air.");
    }

    @Override
    public void onDeactivate() {
        jumpWasDown = false;
        startGliding = false;
        swapped = false;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null) return;

        boolean jump = mc.options.keyJump.isDown();
        boolean pressed = jump && !jumpWasDown;
        jumpWasDown = jump;

        if (startGliding) {
            startGliding = false;
            if (mc.player.tryToStartFallFlying()) {
                mc.getConnection().send(new ServerboundPlayerCommandPacket(mc.player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
            }
            return;
        }

        // Moving items with another container open would click the wrong slots.
        if (mc.player.containerMenu != mc.player.inventoryMenu) return;

        ItemStack worn = mc.player.getItemBySlot(EquipmentSlot.CHEST);
        boolean grounded = mc.player.onGround() || mc.player.isInWater();

        if (swapped && grounded) {
            swapped = false;
            if (restore.get() && isElytra(worn)) equip(InvUtils.find(this::isChestplate));
        } else if (pressed && !grounded && !mc.player.getAbilities().flying
            && mc.player.getDeltaMovement().y < 0 && !isElytra(worn)) {
            if (equip(InvUtils.find(stack -> isElytra(stack) && !stack.nextDamageWillBreak()))) {
                swapped = true;
                startGliding = true;
            }
        }
    }

    private boolean equip(FindItemResult item) {
        if (!item.found() || item.isArmor()) return false;
        InvUtils.move().from(item.slot()).toArmor(CHEST_ARMOR);
        return true;
    }

    private boolean isElytra(ItemStack stack) {
        return stack.has(DataComponents.GLIDER);
    }

    private boolean isChestplate(ItemStack stack) {
        Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
        return equippable != null && equippable.slot() == EquipmentSlot.CHEST && !isElytra(stack);
    }
}
