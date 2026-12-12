package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.entity.player.PlayerMoveEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.mixininterface.IVec3;
import meteordevelopment.meteorclient.settings.KeybindSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;

/**
 * After a dimension change the server ignores damage until the client confirms its arrival, however long that takes.
 * This holds the confirmation back until the release key is pressed. Until then the server ignores movement, so the
 * player is kept still.
 */
public class InvulnStretcher extends Module {
    private final Setting<Keybind> releaseKey = settings.getDefaultGroup().add(new KeybindSetting.Builder()
        .name("release-key")
        .description("Ends the invulnerability.")
        .defaultValue(Keybind.none())
        .action(this::onReleaseKey)
        .build()
    );

    // Set on the network thread, ahead of the confirmation it applies to.
    private volatile boolean holding;
    /** The latest confirmation held back; the server only accepts the one for its latest teleport. */
    private ServerboundAcceptTeleportationPacket held;

    public InvulnStretcher() {
        super(ExtraMeteor.CATEGORY, "invuln-stretcher", "Keeps you invulnerable after a portal until you press a key.");
    }

    @Override
    public void onDeactivate() {
        release();
    }

    @Override
    public String getInfoString() {
        return holding ? "invulnerable" : null;
    }

    @EventHandler
    private void onReceive(PacketEvent.Receive event) {
        if (!(event.packet instanceof ClientboundRespawnPacket packet)) return;

        // Only a dimension change keeps all player data. Dying and leaving the End do not, and end any hold.
        boolean changedDimension = packet.shouldKeep(ClientboundRespawnPacket.KEEP_ATTRIBUTE_MODIFIERS)
            && packet.shouldKeep(ClientboundRespawnPacket.KEEP_ENTITY_DATA);
        held = null;

        if (changedDimension && !releaseKey.get().isSet()) {
            warning("Set a release-key to stay invulnerable after portals.");
            holding = false;
        } else {
            holding = changedDimension;
            if (holding) info("Invulnerable. Press %s to stop.", releaseKey.get());
        }
    }

    // Last, so a confirmation another module cancels is not sent later.
    @EventHandler(priority = EventPriority.LOWEST)
    private void onSend(PacketEvent.Send event) {
        if (holding && !event.isCancelled() && event.packet instanceof ServerboundAcceptTeleportationPacket packet) {
            held = packet;
            event.cancel();
        }
    }

    @EventHandler
    private void onMove(PlayerMoveEvent event) {
        if (holding) ((IVec3) event.movement).meteor$set(0, 0, 0);
    }

    private void onReleaseKey() {
        // Typing the key in chat or a menu does not count.
        if (holding && mc.gui.screen() == null) {
            release();
            info("Vulnerable again.");
        }
    }

    private void release() {
        ServerboundAcceptTeleportationPacket packet = held;
        holding = false;
        held = null;
        // Null when the module is switched off by leaving the server.
        if (packet != null && mc.getConnection() != null) mc.getConnection().send(packet);
    }
}
