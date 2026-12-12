package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.ItemListSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;

import java.util.List;

/** Uses up the trades you care about whenever a villager's screen is open. */
public class AutoTrade extends Module {
    private static final int MAX_FAILURES = 3;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<List<Item>> sell = sgGeneral.add(new ItemListSetting.Builder()
        .name("sell")
        .description("Items to trade away, such as sticks or paper.")
        .build()
    );

    private final Setting<List<Item>> buy = sgGeneral.add(new ItemListSetting.Builder()
        .name("buy")
        .description("Items to get, such as golden carrots.")
        .build()
    );

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay")
        .description("Ticks between clicks.")
        .defaultValue(3)
        .range(1, 20)
        .sliderRange(1, 20)
        .build()
    );

    private final Setting<Boolean> autoClose = sgGeneral.add(new BoolSetting.Builder()
        .name("auto-close")
        .description("Closes the screen once nothing is left to trade.")
        .defaultValue(false)
        .build()
    );

    private MerchantMenu menu;
    private int selected;
    private int wait;
    private int failures;
    private int skipped;

    public AutoTrade() {
        super(ExtraMeteor.CATEGORY, "auto-trade", "Buys and sells chosen items as soon as you open a villager.");
    }

    @Override
    public void onDeactivate() {
        menu = null;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || !(mc.player.containerMenu instanceof MerchantMenu open)) {
            menu = null;
            return;
        }

        if (open != menu) {
            menu = open;
            selected = -1;
            failures = 0;
            skipped = 0;
            wait = delay.get();
        }

        MerchantOffers offers = menu.getOffers();
        boolean configured = !sell.get().isEmpty() || !buy.get().isEmpty();
        if (!configured || offers.isEmpty() || --wait > 0) return;
        wait = delay.get();

        if (selected < 0) select(offers);
        else take(offers);
    }

    private void select(MerchantOffers offers) {
        for (int i = 0; i < offers.size(); i++) {
            // Offers that failed repeatedly are remembered as bits.
            if ((skipped & 1 << i) != 0 || !isWanted(offers.get(i))) continue;

            selected = i;
            menu.setSelectionHint(i);
            menu.tryMoveItems(i);
            mc.getConnection().send(new ServerboundSelectTradePacket(i));
            return;
        }

        if (autoClose.get()) mc.player.closeContainer();
    }

    private void take(MerchantOffers offers) {
        if (selected < offers.size()) {
            MerchantOffer offer = offers.get(selected);
            int uses = offer.getUses();
            InvUtils.shiftClick().slotId(2);

            // No progress usually means a full inventory.
            if (offer.getUses() > uses) failures = 0;
            else if (++failures >= MAX_FAILURES) {
                skipped |= 1 << selected;
                failures = 0;
            }
        }

        selected = -1;
    }

    private boolean isWanted(MerchantOffer offer) {
        if (offer.isOutOfStock()) return false;
        if (!buy.get().contains(offer.getResult().getItem()) && !sell.get().contains(offer.getCostA().getItem())) return false;

        return canPay(offer.getCostA()) && canPay(offer.getCostB());
    }

    private boolean canPay(ItemStack cost) {
        if (cost.isEmpty()) return true;

        int count = 0;
        // The two payment slots of the screen may already hold some of it.
        for (int slot = 0; slot < 2; slot++) {
            ItemStack stack = menu.getSlot(slot).getItem();
            if (stack.is(cost.getItem())) count += stack.getCount();
        }
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = mc.player.getInventory().getItem(slot);
            if (stack.is(cost.getItem())) count += stack.getCount();
        }

        return count >= cost.getCount();
    }
}
