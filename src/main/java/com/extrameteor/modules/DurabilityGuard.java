package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.entity.player.DoAttackEvent;
import meteordevelopment.meteorclient.events.entity.player.StartBreakingBlockEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.EnumSet;

/** Warns when armor runs low and stops you from using a tool that is about to break. */
public class DurabilityGuard extends Module {
    private static final EquipmentSlot[] ARMOR = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET };
    private static final int MESSAGE_COOLDOWN = 40;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> protectTools = sgGeneral.add(new BoolSetting.Builder()
        .name("protect-tools")
        .description("Blocks mining and attacking with a nearly broken item.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> minUses = sgGeneral.add(new IntSetting.Builder()
        .name("min-uses")
        .description("Uses left at which an item is protected.")
        .defaultValue(10)
        .range(1, 200)
        .sliderRange(1, 100)
        .visible(protectTools::get)
        .build()
    );

    private final Setting<Integer> armorPercent = sgGeneral.add(new IntSetting.Builder()
        .name("armor-warning")
        .description("Warns when a worn piece drops below this percentage.")
        .defaultValue(10)
        .range(1, 75)
        .sliderRange(1, 50)
        .build()
    );

    private final EnumSet<EquipmentSlot> warned = EnumSet.noneOf(EquipmentSlot.class);
    private int cooldown;

    public DurabilityGuard() {
        super(ExtraMeteor.CATEGORY, "durability-guard", "Keeps your tools from breaking and warns about worn armor.");
    }

    @Override
    public void onDeactivate() {
        warned.clear();
        cooldown = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null) return;
        if (cooldown > 0) cooldown--;

        for (EquipmentSlot slot : ARMOR) {
            ItemStack stack = mc.player.getItemBySlot(slot);
            boolean low = stack.isDamageableItem() && usesLeft(stack) * 100 <= stack.getMaxDamage() * armorPercent.get();

            if (!low) warned.remove(slot);
            else if (warned.add(slot)) warning("%s has %d uses left.", stack.getHoverName().getString(), usesLeft(stack));
        }
    }

    // After modules that change the held item for a hit.
    @EventHandler(priority = EventPriority.LOW)
    private void onStartBreaking(StartBreakingBlockEvent event) {
        if (isProtected()) event.cancel();
    }

    @EventHandler(priority = EventPriority.LOW)
    private void onAttack(DoAttackEvent event) {
        if (isProtected()) event.cancel();
    }

    private boolean isProtected() {
        if (mc.player == null || !protectTools.get()) return false;

        ItemStack held = mc.player.getMainHandItem();
        if (!held.isDamageableItem() || usesLeft(held) > minUses.get()) return false;

        if (cooldown == 0) {
            warning("%s is about to break (%d uses left).", held.getHoverName().getString(), usesLeft(held));
            cooldown = MESSAGE_COOLDOWN;
        }
        return true;
    }

    private int usesLeft(ItemStack stack) {
        return stack.getMaxDamage() - stack.getDamageValue();
    }
}
