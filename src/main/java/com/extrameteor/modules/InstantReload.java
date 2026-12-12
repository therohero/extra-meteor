package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Never tells the server that you stopped loading your crossbow. It still shoots whenever you click, and as the
 * charge it counts is already full, it reloads on the tick after every shot.
 */
public class InstantReload extends Module {
    // The hand the server still believes to be loading, or null.
    private InteractionHand held;
    private LocalPlayer holder;

    public InstantReload() {
        super(ExtraMeteor.CATEGORY, "instant-reload", "Load your crossbow once, then it reloads instantly after every shot.");
    }

    @Override
    public void onDeactivate() {
        stopHolding();
    }

    @Override
    public String getInfoString() {
        return held != null ? "ready" : null;
    }

    @EventHandler
    private void onSend(PacketEvent.Send event) {
        if (mc.player == null) return;

        if (event.packet instanceof ServerboundPlayerActionPacket packet) {
            if (packet.getAction() == ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND) {
                held = null;
            } else if (packet.getAction() == ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM) {
                keepLoading(event);
            }
        } else if (event.packet instanceof ServerboundSetCarriedItemPacket) {
            // Changing slots ends a use in the main hand, but not one in the offhand.
            if (held == InteractionHand.MAIN_HAND) held = null;
        } else if (event.packet instanceof ServerboundUseItemPacket packet && held != null) {
            // The server starts nothing new while it thinks you are loading, so food or a bow needs it to stop first.
            ItemStack stack = mc.player.getItemInHand(packet.hand());
            if (!stack.is(Items.CROSSBOW) && stack.getUseDuration(mc.player) > 0) stopHolding();
        }
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null) return;

        // A new player object after dying or changing worlds, or the crossbow has left the hand.
        if (held != null && (mc.player != holder || !mc.player.getItemInHand(held).is(Items.CROSSBOW))) held = null;
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        held = null;
    }

    /** Swallows the release once the crossbow is loaded. */
    private void keepLoading(PacketEvent.Send event) {
        ItemStack using = mc.player.getUseItem();
        if (!using.is(Items.CROSSBOW)) return;

        InteractionHand hand = mc.player.getUsedItemHand();
        if (!CrossbowItem.isCharged(using) && hand != held) return;

        event.cancel();
        held = hand;
        holder = mc.player;
    }

    private void stopHolding() {
        if (held == null || mc.getConnection() == null) return;
        held = null;
        mc.getConnection().send(new ServerboundPlayerActionPacket(
            ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
    }
}
