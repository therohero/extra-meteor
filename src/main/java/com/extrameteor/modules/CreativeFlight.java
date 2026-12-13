package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.entity.player.PlayerMoveEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.mixin.LocalPlayerAccessor;
import meteordevelopment.meteorclient.mixin.ServerboundMovePlayerPacketAccessor;
import meteordevelopment.meteorclient.mixininterface.IVec3;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * Double tap jump to fly, as in creative. Vanilla does the flying; this allows it, and keeps a survival server from
 * kicking for floating or counting a fall.
 */
public class CreativeFlight extends Module {
    // A vanilla server kicks for floating after 80 ticks without moving down.
    private static final int SINK_EVERY = 40;
    private static final double SINK = 0.04;

    private boolean wasFlying;
    // From taking off until back on the ground, also if flying is switched off on the way down.
    private boolean noFall;
    // Set until the server has been told to forget the fall from before flying.
    private boolean forgetFall;
    private int ticks;

    public CreativeFlight() {
        super(ExtraMeteor.CATEGORY, "creative-flight", "Lets you fly like in creative: double tap jump.");
    }

    @Override
    public void onActivate() {
        wasFlying = false;
        noFall = false;
        forgetFall = false;
        ticks = 0;
    }

    @Override
    public void onDeactivate() {
        if (mc.player.getAbilities().instabuild || mc.player.isSpectator()) return;
        mc.player.getAbilities().mayfly = false;
        mc.player.getAbilities().flying = false;
    }

    // The server takes this back whenever it sends the abilities again.
    @EventHandler
    private void onPreTick(TickEvent.Pre event) {
        mc.player.getAbilities().mayfly = true;
    }

    @EventHandler
    private void onPlayerMove(PlayerMoveEvent event) {
        if (event.type != MoverType.SELF || mc.player.getAbilities().instabuild || mc.player.isSpectator()) return;

        boolean flying = mc.player.getAbilities().flying;
        if (flying && !wasFlying) {
            noFall = true;
            forgetFall = true;
            ((LocalPlayerAccessor) mc.player).meteor$setPositionReminder(20);
        }
        wasFlying = flying;

        if (flying && ++ticks % SINK_EVERY == 0 && !mc.player.onGround()) {
            ((IVec3) event.movement).meteor$setY(Math.min(event.movement.y, -SINK));
        }

        // The server adds a packet's drop to the fall before it looks at the ground flag, so one packet must not drop
        // further than the safe fall distance.
        double safe = mc.player.getAttributeValue(Attributes.SAFE_FALL_DISTANCE);
        if (noFall && event.movement.y < -safe) ((IVec3) event.movement).meteor$setY(-safe);
    }

    @EventHandler
    private void onPostTick(TickEvent.Post event) {
        if (mc.player.onGround()) noFall = false;
    }

    // Runs last, so nothing takes the ground flag away again.
    @EventHandler(priority = EventPriority.LOWEST)
    private void onSendPacket(PacketEvent.Send event) {
        if (!noFall || mc.player.isFallFlying()) return;
        if (!(event.packet instanceof ServerboundMovePlayerPacket packet)) return;

        ServerboundMovePlayerPacketAccessor accessor = (ServerboundMovePlayerPacketAccessor) packet;

        if (!forgetFall) {
            accessor.meteor$setOnGround(true);
            return;
        }

        // Moving up while airborne is what makes the server forget a fall from before.
        accessor.meteor$setOnGround(false);
        if (!packet.hasPosition()) return;

        accessor.meteor$setY(Math.max(packet.getY(mc.player.getY()), mc.player.yOld) + 0.01);
        forgetFall = false;
    }
}
