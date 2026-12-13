package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.entity.player.PlayerMoveEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.mixininterface.IVec3;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.KeybindSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;

/**
 * After a dimension change the server ignores damage until the client confirms its arrival, however long that takes.
 * This holds the confirmation back until the release key is pressed. Until then the server ignores movement, so the
 * player is kept still.
 *
 * <p>Joining works the same way with the "player loaded" report, except that the server stops waiting after 3 seconds.
 */
public class InvulnStretcher extends Module {
    /** How long the server waits for a joining client to report it has loaded. */
    private static final int JOIN_TICKS = 60;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> dimensionSwitch = sgGeneral.add(new BoolSetting.Builder()
        .name("dimension-switch")
        .description("Stays invulnerable after a portal until you press the release key.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> loggingOn = sgGeneral.add(new BoolSetting.Builder()
        .name("logging-on")
        .description("Stays invulnerable for up to 3 seconds after joining a server.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Keybind> releaseKey = sgGeneral.add(new KeybindSetting.Builder()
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
    /** Ticks left of the protection after joining; zero when not holding the loaded report. */
    private volatile int joinTicks;

    public InvulnStretcher() {
        super(ExtraMeteor.CATEGORY, "invuln-stretcher", "Keeps you invulnerable after a portal, and briefly after joining, until you press a key.");
    }

    @Override
    public void onActivate() {
        // Also runs on joining a server, before the client has reported that it loaded.
        if (!loggingOn.get() || mc.getConnection() == null || mc.getConnection().hasClientLoaded()) return;

        joinTicks = JOIN_TICKS;
        info("Invulnerable for up to 3 seconds.");
    }

    @Override
    public void onDeactivate() {
        release();
    }

    @Override
    public String getInfoString() {
        return holding || joinTicks > 0 ? "invulnerable" : null;
    }

    @EventHandler
    private void onReceive(PacketEvent.Receive event) {
        if (!(event.packet instanceof ClientboundRespawnPacket packet)) return;

        // Only a dimension change keeps all player data. Dying and leaving the End do not, and end any hold.
        boolean changedDimension = packet.shouldKeep(ClientboundRespawnPacket.KEEP_ATTRIBUTE_MODIFIERS)
            && packet.shouldKeep(ClientboundRespawnPacket.KEEP_ENTITY_DATA);
        boolean hold = changedDimension && dimensionSwitch.get();
        held = null;
        joinTicks = 0;

        if (hold && !releaseKey.get().isSet()) {
            warning("Set a release-key to stay invulnerable after portals.");
            holding = false;
        } else {
            holding = hold;
            if (holding) info("Invulnerable. Press %s to stop.", releaseKey.get());
        }
    }

    // Last, so a confirmation another module cancels is not sent later.
    @EventHandler(priority = EventPriority.LOWEST)
    private void onSend(PacketEvent.Send event) {
        if (event.isCancelled()) return;

        if (holding && event.packet instanceof ServerboundAcceptTeleportationPacket packet) {
            held = packet;
            event.cancel();
        } else if (joinTicks > 0 && event.packet instanceof ServerboundPlayerLoadedPacket) {
            event.cancel();
        }
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        // The server has given up waiting by now.
        if (joinTicks > 0 && --joinTicks == 0) reportLoaded();
    }

    @EventHandler
    private void onMove(PlayerMoveEvent event) {
        if (holding || joinTicks > 0) ((IVec3) event.movement).meteor$set(0, 0, 0);
    }

    private void onReleaseKey() {
        // Typing the key in chat or a menu does not count.
        if ((holding || joinTicks > 0) && mc.gui.screen() == null) {
            release();
            info("Vulnerable again.");
        }
    }

    private void release() {
        if (joinTicks > 0) {
            joinTicks = 0;
            reportLoaded();
        }

        ServerboundAcceptTeleportationPacket packet = held;
        holding = false;
        held = null;
        // Null when the module is switched off by leaving the server.
        if (packet != null && mc.getConnection() != null) mc.getConnection().send(packet);
    }

    private void reportLoaded() {
        if (mc.getConnection() != null) mc.getConnection().send(new ServerboundPlayerLoadedPacket());
    }
}
