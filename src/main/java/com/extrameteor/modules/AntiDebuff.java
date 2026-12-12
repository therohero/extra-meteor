package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Gets rid of negative effects in the two ways a vanilla server allows. Your own game decides how you move and what you
 * see, so those effects are simply ignored. Everything else lives on the server, and only milk or honey ends it there.
 */
public class AntiDebuff extends Module {
    private static final List<Holder<MobEffect>> IGNORABLE = List.of(
        MobEffects.SLOWNESS, MobEffects.LEVITATION, MobEffects.BLINDNESS, MobEffects.DARKNESS, MobEffects.NAUSEA);
    private static final Identifier SLOWNESS_MODIFIER = Identifier.withDefaultNamespace("effect.slowness");
    private static final int OFFHAND_SLOT = 40;
    // Not worth a bucket if it is about to run out anyway.
    private static final int ALMOST_OVER = 60;
    private static final int COOLDOWN = 10;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> drink = sgGeneral.add(new BoolSetting.Builder()
        .name("use-milk")
        .description("Drinks milk, or honey against poison, for negative effects that cannot be ignored. Milk also ends good effects.")
        .defaultValue(true)
        .build()
    );

    // Negative effects only the server can end, and the tick they run out at.
    private final Map<Holder<MobEffect>, Long> active = new HashMap<>();
    private long time;
    private int drinkingFrom = -1;
    private int wait;

    public AntiDebuff() {
        super(ExtraMeteor.CATEGORY, "anti-debuff", "Ignores slowness, levitation and vision effects, and drinks milk to remove the rest.");
    }

    @Override
    public void onActivate() {
        active.clear();
        drinkingFrom = -1;
        wait = 0;
    }

    @Override
    public void onDeactivate() {
        if (mc.player != null && drinkingFrom >= 0) stopDrinking();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null) return;
        time++;
        track();
        ignore();

        if (drinkingFrom >= 0) {
            if (mc.player.isUsingItem()) mc.options.keyUse.setDown(true);
            else stopDrinking();
            return;
        }
        if (wait > 0) wait--;
        else if (drink.get()) startDrinking();
    }

    @EventHandler
    private void onReceivePacket(PacketEvent.Receive event) {
        if (mc.player != null && event.packet instanceof ClientboundRemoveMobEffectPacket packet) {
            mc.execute(() -> {
                if (mc.player != null && packet.getEntity(mc.level) == mc.player) active.remove(packet.effect());
            });
        }
    }

    private void track() {
        for (MobEffectInstance effect : mc.player.getActiveEffects()) {
            if (effect.getEffect().value().getCategory() != MobEffectCategory.HARMFUL || IGNORABLE.contains(effect.getEffect())) continue;
            active.put(effect.getEffect(), effect.isInfiniteDuration() ? Long.MAX_VALUE : time + effect.getDuration());
        }
        active.values().removeIf(until -> until <= time);
    }

    private void ignore() {
        for (Holder<MobEffect> effect : IGNORABLE) {
            if (mc.player.hasEffect(effect)) mc.player.removeEffectNoUpdate(effect);
        }

        // Slowness also arrives as a change to your walking speed.
        AttributeInstance speed = mc.player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(SLOWNESS_MODIFIER);
    }

    private void startDrinking() {
        if (mc.gui.screen() != null || mc.player.isUsingItem() || mc.player.containerMenu != mc.player.inventoryMenu) return;
        if (mc.player.isCreative() || mc.player.isSpectator()) return;
        if (active.values().stream().noneMatch(until -> until - time > ALMOST_OVER)) return;

        FindItemResult item = find(Items.MILK_BUCKET);
        if (!item.found() && active.size() == 1 && active.containsKey(MobEffects.POISON)) item = find(Items.HONEY_BOTTLE);
        if (!item.found()) return;

        // Drunk from the offhand, so your selected slot stays as it is.
        drinkingFrom = item.slot();
        if (drinkingFrom != OFFHAND_SLOT) swapWithOffhand(drinkingFrom);
        mc.options.keyUse.setDown(true);
        mc.gameMode.useItem(mc.player, InteractionHand.OFF_HAND);
    }

    private void stopDrinking() {
        mc.options.keyUse.setDown(false);
        if (mc.player.isUsingItem()) mc.gameMode.releaseUsingItem(mc.player);
        if (drinkingFrom != OFFHAND_SLOT && mc.player.containerMenu == mc.player.inventoryMenu) swapWithOffhand(drinkingFrom);

        drinkingFrom = -1;
        wait = COOLDOWN;
    }

    private FindItemResult find(Item item) {
        if (mc.player.getOffhandItem().is(item)) return new FindItemResult(OFFHAND_SLOT, 1);
        return InvUtils.find(stack -> stack.is(item), 0, 35);
    }

    private void swapWithOffhand(int slot) {
        int menuSlot = slot < 9 ? 36 + slot : slot;
        mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId, menuSlot, OFFHAND_SLOT, ContainerInput.SWAP, mc.player);
    }
}
