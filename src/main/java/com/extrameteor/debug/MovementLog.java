package com.extrameteor.debug;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

/**
 * Temporary, for tracking down the "invalid move player packet" kick. Logs who sent the movement packet the server
 * would reject: a second position in one client tick, or a value that is not a number. Remove once found.
 */
public class MovementLog {
    private static final int MAX_REPORTS = 10;

    private Throwable firstPosition;
    private int reports;

    @EventHandler(priority = EventPriority.LOWEST)
    private void onSend(PacketEvent.Send event) {
        if (event.packet instanceof ServerboundClientTickEndPacket) {
            firstPosition = null;
            return;
        }
        if (!(event.packet instanceof ServerboundMovePlayerPacket packet) || event.isCancelled()) return;

        boolean broken = !Double.isFinite(packet.getX(0)) || !Double.isFinite(packet.getY(0)) || !Double.isFinite(packet.getZ(0))
            || !Float.isFinite(packet.getYRot(0)) || !Float.isFinite(packet.getXRot(0));

        if (broken) {
            report("Movement packet with a value that is not a number", new Throwable("sent by"));
        }

        if (!packet.hasPosition()) return;

        Throwable sender = new Throwable("sent by");
        if (firstPosition == null) {
            firstPosition = sender;
        } else {
            sender.addSuppressed(firstPosition);
            report("Second position packet in one tick (the suppressed trace is the first one)", sender);
        }
    }

    private void report(String problem, Throwable trace) {
        if (reports++ < MAX_REPORTS) ExtraMeteor.LOG.warn("[movement-log] {}", problem, trace);
    }
}
