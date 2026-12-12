package com.extrameteor.fixes;

import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * The server kicks with "invalid move player packet" when it gets two positions in one client tick, which Meteor
 * modules such as Criticals send. Ending the tick in between makes it accept both.
 */
public class DoublePositionFix {
    private boolean positionSent;

    // Last, so packets cancelled by other modules are not counted.
    @EventHandler(priority = EventPriority.LOWEST)
    private void onSend(PacketEvent.Send event) {
        if (event.packet instanceof ServerboundClientTickEndPacket) {
            positionSent = false;
        } else if (event.packet instanceof ServerboundMovePlayerPacket packet && packet.hasPosition() && !event.isCancelled()) {
            // This runs before the packet is written, so the tick end goes out ahead of it.
            if (positionSent) mc.getConnection().send(ServerboundClientTickEndPacket.INSTANCE);
            positionSent = true;
        }
    }
}
