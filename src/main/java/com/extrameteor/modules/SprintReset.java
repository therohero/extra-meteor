package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.entity.player.AttackEntityEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/** Restarts your sprint after each hit, so the next one has sprint knockback again. An automatic W-tap. */
public class SprintReset extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay")
        .description("Ticks after the hit before sprinting again.")
        .defaultValue(1)
        .range(1, 10)
        .sliderRange(1, 10)
        .build()
    );

    private final Setting<Boolean> onlyPlayers = sgGeneral.add(new BoolSetting.Builder()
        .name("only-players")
        .description("Ignores hits on mobs.")
        .defaultValue(false)
        .build()
    );

    private int ticks;

    public SprintReset() {
        super(ExtraMeteor.CATEGORY, "sprint-reset", "Restarts sprinting after every hit for full knockback.");
    }

    @Override
    public void onDeactivate() {
        ticks = 0;
    }

    @EventHandler
    private void onAttack(AttackEntityEvent event) {
        if (mc.player == null || !mc.player.isSprinting()) return;
        if (!(event.entity instanceof LivingEntity) || (onlyPlayers.get() && !(event.entity instanceof Player))) return;

        ticks = delay.get();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || ticks == 0 || --ticks > 0) return;
        if (!mc.options.keyUp.isDown() || mc.player.horizontalCollision || mc.player.isUsingItem()) return;

        send(ServerboundPlayerCommandPacket.Action.STOP_SPRINTING);
        send(ServerboundPlayerCommandPacket.Action.START_SPRINTING);
        mc.player.setSprinting(true);
    }

    private void send(ServerboundPlayerCommandPacket.Action action) {
        mc.getConnection().send(new ServerboundPlayerCommandPacket(mc.player, action));
    }
}
