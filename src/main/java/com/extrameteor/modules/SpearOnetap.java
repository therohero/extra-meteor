package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.component.KineticWeapon;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * A charged spear hits harder the faster you move, and the server takes a player's speed from their last position
 * packet. Stepping back and forward again at the end of every tick makes it see a very fast charge while you stand
 * still.
 */
public class SpearOnetap extends Module {
    // The server rejects moves of more than 10 blocks.
    private static final double MAX_STEP = 9;
    // Shorter steps would not kill through full armor.
    private static final double MIN_STEP = 6;
    private static final double SAMPLE = 0.25;
    // Only send packets when something is near enough to be hit.
    private static final double TARGET_RANGE = 6;
    // Raise the spear again this many ticks before its charge stops dealing damage.
    private static final int RECHARGE_EARLY = 20;

    private boolean sending;

    public SpearOnetap() {
        super(ExtraMeteor.CATEGORY, "spear-onetap", "Hold right click with a spear and aim at someone to kill them in one hit.");
    }

    @Override
    public void onDeactivate() {
        sending = false;
    }

    // The tick end is the last packet of the tick, so no other movement can follow ours.
    @EventHandler
    private void onSend(PacketEvent.Send event) {
        if (sending || !(event.packet instanceof ServerboundClientTickEndPacket)) return;
        if (mc.player == null || mc.level == null || !mc.player.isUsingItem() || mc.player.isPassenger()) return;

        KineticWeapon weapon = mc.player.getUseItem().get(DataComponents.KINETIC_WEAPON);
        if (weapon == null) return;

        int used = mc.player.getTicksUsingItem();
        if (used > weapon.computeDamageUseDuration() - RECHARGE_EARLY) {
            // With the key still held the game raises the spear again.
            mc.gameMode.releaseUsingItem(mc.player);
            return;
        }
        if (used < weapon.delayTicks() || !targetNearby()) return;

        Vec3 position = mc.player.position();
        Vec3 behind = stepBack();
        if (behind == null) return;

        sending = true;
        // Not on the ground, so the server never counts this as landing. DoublePositionFix separates the two.
        mc.getConnection().send(new ServerboundMovePlayerPacket.Pos(position.add(behind), false, false));
        mc.getConnection().send(new ServerboundMovePlayerPacket.Pos(position, mc.player.onGround(), mc.player.horizontalCollision));
        sending = false;
    }

    private boolean targetNearby() {
        AABB area = mc.player.getBoundingBox().inflate(TARGET_RANGE);
        return !mc.level.getEntities(mc.player, area, this::isTarget).isEmpty();
    }

    private boolean isTarget(Entity entity) {
        return entity instanceof LivingEntity living && living.isAlive() && !living.isSpectator();
    }

    /** As far straight back from where you look as there is room, or null if too little to matter. */
    private Vec3 stepBack() {
        Vec3 back = Vec3.directionFromRotation(0, mc.player.getYRot()).reverse();
        AABB box = mc.player.getBoundingBox().deflate(1.0E-5);

        double clear = 0;
        while (clear < MAX_STEP && mc.level.noCollision(mc.player, box.move(back.scale(clear + SAMPLE)))) {
            clear += SAMPLE;
        }
        return clear < MIN_STEP ? null : back.scale(clear);
    }
}
