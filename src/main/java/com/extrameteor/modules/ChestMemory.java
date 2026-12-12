package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import com.extrameteor.chests.ChestStore;
import meteordevelopment.meteorclient.events.entity.player.InteractBlockEvent;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.packets.InventoryEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.ColorSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.RenderUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Records what is inside every container you open, for the .find command. */
public class ChestMemory extends Module {
    private static final int OPEN_TIMEOUT = 40;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Integer> highlightSeconds = sgGeneral.add(new IntSetting.Builder()
        .name("highlight-seconds")
        .description("How long search results stay highlighted.")
        .defaultValue(30)
        .range(1, 600)
        .sliderRange(5, 120)
        .build()
    );

    private final Setting<Boolean> tracers = sgGeneral.add(new BoolSetting.Builder()
        .name("tracers")
        .description("Draws lines to search results.")
        .defaultValue(true)
        .build()
    );

    private final Setting<SettingColor> color = sgGeneral.add(new ColorSetting.Builder()
        .name("color")
        .description("Highlight color.")
        .defaultValue(new SettingColor(145, 61, 226, 255))
        .build()
    );

    private final List<BlockPos> highlighted = new ArrayList<>();
    private int highlightTicks;

    private BlockPos clickedPos;
    private int clickedTicks;
    private AbstractContainerMenu menu;
    private BlockPos menuPos;

    public ChestMemory() {
        super(ExtraMeteor.CATEGORY, "chest-memory", "Remembers what is in your containers. Search them with .find.");
    }

    @Override
    public void onDeactivate() {
        reset();
    }

    public void highlight(List<BlockPos> positions) {
        highlighted.clear();
        highlighted.addAll(positions);
        highlightTicks = highlightSeconds.get() * 20;
    }

    public void clearHighlight() {
        highlighted.clear();
    }

    @EventHandler
    private void onInteractBlock(InteractBlockEvent event) {
        if (mc.level == null) return;

        BlockPos pos = event.result.getBlockPos();
        BlockEntity entity = mc.level.getBlockEntity(pos);
        boolean container = entity instanceof BaseContainerBlockEntity || entity instanceof EnderChestBlockEntity;

        clickedPos = container ? pos.immutable() : null;
        clickedTicks = 0;
    }

    // Ahead of modules that take items out as soon as they arrive.
    @EventHandler(priority = EventPriority.HIGH)
    private void onInventory(InventoryEvent event) {
        if (mc.player == null) return;

        AbstractContainerMenu open = mc.player.containerMenu;
        if (open == mc.player.inventoryMenu || event.packet.containerId() != open.containerId) return;

        if (open != menu) {
            if (clickedPos == null) return;
            menu = open;
            menuPos = clickedPos;
            clickedPos = null;
        }

        record();
    }

    @EventHandler
    private void onPacketSend(PacketEvent.Send event) {
        // Sent while the menu still holds its final contents.
        if (event.packet instanceof ServerboundContainerClosePacket && record()) {
            ChestStore.save();
            menu = null;
        }
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (clickedPos != null && ++clickedTicks > OPEN_TIMEOUT) clickedPos = null;
        if (highlightTicks > 0 && --highlightTicks == 0) highlighted.clear();

        // The server closed the menu, so nothing was sent.
        if (menu != null && !record()) {
            ChestStore.save();
            menu = null;
        }
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        ChestStore.save();
        reset();
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        for (BlockPos pos : highlighted) {
            SettingColor line = color.get();
            SettingColor side = new SettingColor(line.r, line.g, line.b, 40);
            event.renderer.box(pos, side, line, ShapeMode.Both, 0);

            if (tracers.get()) {
                event.renderer.line(RenderUtils.center.x, RenderUtils.center.y, RenderUtils.center.z,
                    pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, line);
            }
        }
    }

    private void reset() {
        clickedPos = null;
        menu = null;
        menuPos = null;
        highlighted.clear();
    }

    /** Stores the tracked menu's contents. False if it is not the open menu anymore. */
    private boolean record() {
        if (menu == null || mc.player == null || mc.level == null || mc.player.containerMenu != menu) return false;

        BlockState state = mc.level.getBlockState(menuPos);
        BlockPos pos = menuPos;
        boolean ender = mc.level.getBlockEntity(menuPos) instanceof EnderChestBlockEntity;

        // Both halves of a double chest are one entry.
        if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            BlockPos other = ChestBlock.getConnectedBlockPos(pos, state);
            ChestStore.current().remove(other.compareTo(pos) < 0 ? pos.toShortString() : other.toShortString());
            if (other.compareTo(pos) < 0) pos = other;
        }

        Map<String, ChestStore.Stack> stacks = new LinkedHashMap<>();
        for (Slot slot : menu.slots) {
            if (slot.container == mc.player.getInventory() || !slot.hasItem()) continue;
            add(stacks, slot.getItem());

            // Look inside stored shulker boxes too.
            ItemContainerContents inside = slot.getItem().get(DataComponents.CONTAINER);
            if (inside != null) inside.nonEmptyItemCopyStream().forEach(stack -> add(stacks, stack));
        }

        ChestStore.Chest chest = new ChestStore.Chest();
        chest.x = pos.getX();
        chest.y = pos.getY();
        chest.z = pos.getZ();
        chest.ender = ender;
        chest.items = new ArrayList<>(stacks.values());

        // Your ender chest is the same wherever you open it.
        ChestStore.current().put(ender ? "ender" : pos.toShortString(), chest);
        return true;
    }

    private void add(Map<String, ChestStore.Stack> stacks, ItemStack stack) {
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        StringBuilder name = new StringBuilder(stack.getHoverName().getString());
        appendEnchantments(name, stack.get(DataComponents.ENCHANTMENTS));
        appendEnchantments(name, stack.get(DataComponents.STORED_ENCHANTMENTS));

        stacks.computeIfAbsent(id + "|" + name, key -> new ChestStore.Stack(id, name.toString(), 0)).count += stack.getCount();
    }

    private void appendEnchantments(StringBuilder name, ItemEnchantments enchantments) {
        if (enchantments == null) return;

        for (var enchantment : enchantments.keySet()) {
            name.append(", ").append(Enchantment.getFullname(enchantment, enchantments.getLevel(enchantment)).getString());
        }
    }
}
