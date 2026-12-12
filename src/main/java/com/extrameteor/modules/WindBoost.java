package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;

/** One key press: jump and throw a wind charge at your feet in the same tick, then switch off. */
public class WindBoost extends Module {
    public WindBoost() {
        super(ExtraMeteor.CATEGORY, "wind-boost", "Launches you with a wind charge. Bind it to a key.");
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null) return;

        FindItemResult charge = InvUtils.findInHotbar(Items.WIND_CHARGE);
        if (!charge.found()) {
            warning("No wind charge in your hotbar.");
        } else {
            InteractionHand hand = charge.getHand();
            if (hand == null) {
                InvUtils.swap(charge.slot(), true);
                launch(InteractionHand.MAIN_HAND);
                InvUtils.swapBack();
            } else {
                launch(hand);
            }
        }

        toggle();
    }

    private void launch(InteractionHand hand) {
        if (mc.player.getCooldowns().isOnCooldown(mc.player.getItemInHand(hand))) return;

        float pitch = mc.player.getXRot();
        mc.player.setXRot(90);
        if (mc.player.onGround()) mc.player.jumpFromGround();
        mc.gameMode.useItem(mc.player, hand);
        mc.player.setXRot(pitch);
    }
}
