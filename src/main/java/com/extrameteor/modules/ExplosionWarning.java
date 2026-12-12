package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Warns about hissing creepers and lit TNT, and can raise your shield against them. */
public class ExplosionWarning extends Module {
    private static final Color SIDE = new Color(255, 40, 40, 50);
    private static final Color LINE = new Color(255, 40, 40, 255);

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range")
        .description("Threats closer than this are reported.")
        .defaultValue(12.0)
        .range(3.0, 48.0)
        .sliderRange(3.0, 32.0)
        .build()
    );

    private final Setting<Boolean> sound = sgGeneral.add(new BoolSetting.Builder()
        .name("sound")
        .description("Pings when a new threat appears.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> autoShield = sgGeneral.add(new BoolSetting.Builder()
        .name("auto-shield")
        .description("Faces the closest threat and blocks. The shield must be in your main hand, or in your offhand with a sword, pickaxe or nothing in the main hand.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> shieldRange = sgGeneral.add(new DoubleSetting.Builder()
        .name("shield-range")
        .description("Distance from which the shield goes up.")
        .defaultValue(7.0)
        .range(2.0, 16.0)
        .sliderRange(2.0, 16.0)
        .visible(autoShield::get)
        .build()
    );

    private final List<Entity> threats = new ArrayList<>();
    private final Set<Integer> reported = new HashSet<>();
    private boolean blocking;

    public ExplosionWarning() {
        super(ExtraMeteor.CATEGORY, "explosion-warning", "Warns about creepers and TNT about to blow up.");
    }

    @Override
    public void onDeactivate() {
        lowerShield();
        threats.clear();
        reported.clear();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        threats.clear();
        Set<Integer> present = new HashSet<>();
        Entity closest = null;

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!isThreat(entity) || mc.player.distanceTo(entity) > range.get()) continue;

            threats.add(entity);
            present.add(entity.getId());
            if (closest == null || mc.player.distanceTo(entity) < mc.player.distanceTo(closest)) closest = entity;

            if (!reported.contains(entity.getId())) {
                warning("%s %.0f blocks away!", entity.getName().getString(), mc.player.distanceTo(entity));
                if (sound.get()) mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), 2.0f));
            }
        }

        // A creeper that calms down and hisses again is reported again.
        reported.clear();
        reported.addAll(present);

        if (autoShield.get() && canBlock() && closest != null && mc.player.distanceTo(closest) <= shieldRange.get()) {
            Rotations.rotate(Rotations.getYaw(closest), Rotations.getPitch(closest));
            mc.options.keyUse.setDown(true);
            blocking = true;
        } else {
            lowerShield();
        }
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        for (Entity entity : threats) {
            if (!entity.isRemoved()) event.renderer.box(entity.getBoundingBox(), SIDE, LINE, ShapeMode.Both, 0);
        }
    }

    /** Holding right-click must not eat food or place blocks from the main hand. */
    private boolean canBlock() {
        ItemStack main = mc.player.getMainHandItem();
        if (main.is(Items.SHIELD)) return true;

        return mc.player.getOffhandItem().is(Items.SHIELD)
            && (main.isEmpty() || main.is(ItemTags.SWORDS) || main.is(ItemTags.PICKAXES));
    }

    private void lowerShield() {
        if (!blocking) return;
        mc.options.keyUse.setDown(false);
        blocking = false;
    }

    private boolean isThreat(Entity entity) {
        if (entity instanceof Creeper creeper) return creeper.getSwellDir() > 0 || creeper.isIgnited();
        if (entity instanceof MinecartTNT minecart) return minecart.isPrimed();
        return entity instanceof PrimedTnt;
    }
}
