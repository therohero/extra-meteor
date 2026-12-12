package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Blows up TNT minecarts at an enemy's feet. A cart only explodes when a burning arrow hits it: a Flame bow shoots
 * one directly, a crossbow arrow catches fire by flying through a fire placed just in front of the cart.
 *
 * <p>The cart is placed in the same moment as the shot, or the target would shove it out of the way. Rails, fire and
 * cart are borrowed into the offhand for that one click, so the held weapon stays drawn and no slot changes. Grass and
 * other plants in the way are broken first: a fire only goes into empty air.
 */
public class CartAura extends Module {
    private enum Weapon { Crossbow, FlameBow }

    private enum Step { Idle, Aim }

    private static final double CROSSBOW_SPEED = 3.15;
    private static final double PLACE_RANGE = 4.5;
    private static final double MIN_HEALTH = 10;
    private static final int DRAW_TICKS = 8;
    // Time to swing or eat before the weapon is picked up again.
    private static final int INTERRUPT_TICKS = 10;
    private static final int COOLDOWN = 4;
    // The server aims a crossbow by the head, which follows a rotation one server tick later.
    private static final int AIM_TICKS = 2;
    private static final int STEP_TIMEOUT = 40;
    private static final int RETRY_TICKS = 10;
    private static final int OFFHAND_BUTTON = 40;
    private static final Color SIDE = new Color(255, 120, 0, 50);
    private static final Color LINE = new Color(255, 120, 0, 255);

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> onlyPlayers = sgGeneral.add(new BoolSetting.Builder()
        .name("only-players")
        .description("Ignores mobs.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> targetRange = sgGeneral.add(new DoubleSetting.Builder()
        .name("target-range")
        .description("How far away something may be targeted.")
        .defaultValue(8.0)
        .range(1.0, 16.0)
        .sliderRange(1.0, 16.0)
        .build()
    );

    private final Setting<Double> minSelfDistance = sgGeneral.add(new DoubleSetting.Builder()
        .name("min-self-distance")
        .description("Carts closer to you than this are never placed or shot.")
        .defaultValue(3.0)
        .range(0.0, 8.0)
        .sliderRange(0.0, 8.0)
        .build()
    );

    private Step step = Step.Idle;
    private LivingEntity target;
    private BlockPos railPos;
    private BlockPos firePos;
    private Weapon weapon;
    // Why nothing is happening, shown next to the module name.
    private String problem;
    private int originSlot = -1;
    private int stepTicks;
    private int wait;
    // Set while this module keeps the use key down.
    private boolean holdingUse;
    private boolean releasing;
    // Hotbar slots that held a cart, as bits. They get the next one.
    private int cartSlots;
    // What the last shot needs free of blocks, and until when.
    private final List<Vec3> flightPath = new ArrayList<>();
    private BlockPos keptRail, keptFire;
    private long keptUntil;

    public CartAura() {
        super(ExtraMeteor.CATEGORY, "cart-aura", "Blows up TNT minecarts at enemies with a crossbow or a Flame bow.");
    }

    @Override
    public void onActivate() {
        wait = 0;
        originSlot = -1;
        problem = null;
    }

    @Override
    public void onDeactivate() {
        cartSlots = 0;
        if (mc.player != null) stop();
    }

    /** Whether a block here would get in the way of the current shot. */
    boolean needsClear(BlockPos pos) {
        if (!isActive() || mc.level.getGameTime() >= keptUntil) return false;
        if (pos.equals(keptRail) || pos.equals(keptFire)) return true;

        AABB box = new AABB(pos).inflate(0.05);
        return flightPath.stream().anyMatch(box::contains);
    }

    /**
     * Has auto-block-explosives wall you off from the cart that is about to be placed. This has to happen first: the
     * cart is gone again before anything could react to it.
     */
    private void cover(Vec3 aim) {
        keptRail = railPos;
        keptFire = firePos;
        keptUntil = mc.level.getGameTime() + STEP_TIMEOUT;
        traceArrow(aim);

        AutoBlockExplosives blocker = Modules.get().get(AutoBlockExplosives.class);
        if (blocker != null && blocker.isActive()) blocker.shield(Vec3.atBottomCenterOf(railPos).add(0, 0.0625, 0));
    }

    /** Points along the way the arrow will fly, up to the cart. */
    private void traceArrow(Vec3 aim) {
        flightPath.clear();
        Vec3 position = arrowOrigin();
        Vec3 velocity = aim.subtract(position).normalize().scale(speed());
        double length = Math.hypot(railPos.getX() + 0.5 - position.x, railPos.getZ() + 0.5 - position.z);

        for (int tick = 0; tick < 20 && Math.hypot(position.x - mc.player.getX(), position.z - mc.player.getZ()) < length; tick++) {
            for (int part = 0; part < 16; part++) flightPath.add(position.add(velocity.scale(part / 16.0)));
            position = position.add(velocity);
            velocity = velocity.scale(0.99).add(0, -0.05, 0);
        }
    }

    @Override
    public String getInfoString() {
        if (problem != null) return problem;
        return target != null ? target.getName().getString() : null;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        refill();

        if (mc.player.isSpectator() || PlayerUtils.getTotalHealth() < MIN_HEALTH) {
            problem = "low health";
            stop();
            return;
        }

        // Opening a screen lifts the use key, which would throw away the draw.
        if (holdingUse) {
            if (mc.player.isUsingItem()) mc.options.keyUse.setDown(true);
            else holdingUse = false;
        }
        if (mc.gui.screen() != null) {
            finish();
            return;
        }

        // You cannot attack or eat while an item is in use, so make way.
        if (mc.options.keyAttack.isDown() || mc.player.getMainHandItem().has(DataComponents.CONSUMABLE)) {
            stop();
            wait = INTERRUPT_TICKS;
            return;
        }

        if (wait > 0) {
            wait--;
            return;
        }

        if (step == Step.Idle) {
            prepare();
            return;
        }

        if (++stepTicks > STEP_TIMEOUT || !stillValid()) {
            stop();
            return;
        }

        aimAndFire();
    }

    // Catches carts you placed by hand during this tick.
    @EventHandler
    private void onTickEnd(TickEvent.Post event) {
        if (mc.player != null) refill();
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (step == Step.Idle || railPos == null) return;
        event.renderer.box(railPos, SIDE, LINE, ShapeMode.Both, 0);
        if (firePos != null) event.renderer.box(firePos, SIDE, LINE, ShapeMode.Lines, 0);
    }

    /** The weapon in your hand wins, then a crossbow, then a Flame bow. */
    private Weapon chooseWeapon() {
        boolean arrows = hasArrows();
        boolean flint = InvUtils.find(Items.FLINT_AND_STEEL).found();
        boolean crossbow = has(this::isUsableCrossbow) && flint && (arrows || has(this::isChargedCrossbow));
        boolean bow = has(this::isFlameBow) && arrows;

        // While the weapon is picked up, what you held before still counts.
        ItemStack held = originSlot >= 0 ? mc.player.getInventory().getItem(originSlot) : mc.player.getMainHandItem();
        if (bow && isFlameBow(held)) return Weapon.FlameBow;
        if (crossbow) return Weapon.Crossbow;
        if (bow) return Weapon.FlameBow;

        if (has(this::isUsableCrossbow) && !flint) missing("no flint and steel");
        else if (has(this::isUsableCrossbow) || has(this::isFlameBow)) missing("no arrows");
        else if (held.is(Items.BOW)) missing("your bow needs Flame");
        else missing("no Flame bow or crossbow in the hotbar");
        return null;
    }

    private void missing(String what) {
        // Said once in chat, then only kept next to the module name.
        if (!what.equals(problem)) warning("%s", what);
        problem = what;
    }

    /** Loads or draws, and starts a shot once the weapon is ready and there is a spot. */
    private void prepare() {
        if (mc.player.isUsingItem() && !holdingUse) return;

        if (!InvUtils.find(Items.TNT_MINECART).found()) {
            missing("no TNT minecarts");
            stop();
            return;
        }

        weapon = chooseWeapon();
        if (weapon == null) {
            stop();
            return;
        }

        target = findTarget(targetRange.get());

        // A crossbow is loaded ahead of time, so the shot is instant.
        if (weapon == Weapon.Crossbow && !has(this::isChargedCrossbow)) {
            use(this::isUsableCrossbow);
            return;
        }

        if (holdingUse && weapon == Weapon.Crossbow) letGo();

        boolean spot = target != null && choosePosition();
        if (!spot) {
            problem = target != null && problem == null ? "no spot by the target" : null;
            stop();
            return;
        }
        problem = null;

        // A bow is drawn once there is something to shoot.
        if (weapon == Weapon.FlameBow) {
            use(this::isFlameBow);
            if (mc.player.getTicksUsingItem() < DRAW_TICKS) return;
        } else {
            FindItemResult item = InvUtils.findInHotbar(this::isChargedCrossbow);
            select(item);
        }

        step = Step.Aim;
        stepTicks = 0;
        look(aim(speed()));
        placeGround();
    }

    private void use(Predicate<ItemStack> wanted) {
        if (mc.player.isUsingItem()) return;

        FindItemResult item = InvUtils.findInHotbar(wanted);
        if (item.found()) startUsing(select(item));
    }

    private void aimAndFire() {
        Vec3 aim = aim(speed());
        look(aim);
        placeGround();
        if (step != Step.Aim || stepTicks < AIM_TICKS) return;
        if (!BaseRailBlock.isRail(mc.level.getBlockState(railPos))) return;

        if (weapon == Weapon.FlameBow) releaseBow(aim);
        else if (hasFire()) shootCrossbow(aim);
    }

    private void shootCrossbow(Vec3 aim) {
        FindItemResult item = InvUtils.findInHotbar(this::isChargedCrossbow);
        if (!item.found()) {
            stop();
            return;
        }

        cover(aim);
        placeCart();
        if (step == Step.Idle) return;

        InteractionHand hand = select(item);

        // The use packet carries the rotation, so it has to be set on the player itself for this one call.
        float yaw = mc.player.getYRot();
        float pitch = mc.player.getXRot();
        mc.player.setYRot(yawTo(aim));
        mc.player.setXRot(pitchTo(aim));
        mc.gameMode.useItem(mc.player, hand);
        mc.player.setYRot(yaw);
        mc.player.setXRot(pitch);

        finish();
        wait = COOLDOWN;
    }

    private void releaseBow(Vec3 aim) {
        if (releasing) return;
        releasing = true;

        // The release packet has no rotation, so it goes out right after one that does.
        Rotations.rotate(yawTo(aim), pitchTo(aim), 100, () -> {
            if (!releasing) return;
            cover(aim);
            placeCart();
            if (step == Step.Idle) return;

            letGo();
            finish();
            wait = COOLDOWN;
        });
    }

    private LivingEntity findTarget(double range) {
        if (onlyPlayers.get()) return TargetUtils.getPlayerTarget(range, SortPriority.LowestDistance);
        return (LivingEntity) TargetUtils.get(entity -> isTarget(entity, range), SortPriority.LowestDistance);
    }

    private boolean isTarget(Entity entity, double range) {
        if (!(entity instanceof LivingEntity living) || living == mc.player || !living.isAlive()) return false;
        if (living instanceof ArmorStand || (living instanceof TamableAnimal pet && pet.isTame())) return false;
        if (living instanceof Player player && (player.isCreative() || player.isSpectator() || !Friends.get().shouldAttack(player))) return false;

        return PlayerUtils.distanceTo(living) <= range;
    }

    /** Moves the next cart into a used up hotbar slot, in the same tick the last one was placed. */
    private void refill() {
        if (mc.gui.screen() != null || mc.player.containerMenu != mc.player.inventoryMenu) return;

        boolean hasCart = false;
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = mc.player.getInventory().getItem(slot);
            if (stack.is(Items.TNT_MINECART)) {
                cartSlots |= 1 << slot;
                hasCart = true;
            } else if (!stack.isEmpty()) {
                cartSlots &= ~(1 << slot);
            }
        }

        for (int slot = 0; slot < 9; slot++) {
            if (!mc.player.getInventory().getItem(slot).isEmpty()) continue;
            // With no cart in the hotbar at all, any free slot will do.
            if ((cartSlots & 1 << slot) == 0 && (hasCart || cartSlots != 0)) continue;

            FindItemResult stored = InvUtils.find(stack -> stack.is(Items.TNT_MINECART), 9, 35);
            if (!stored.found()) return;

            mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId, stored.slot(), slot, ContainerInput.SWAP, mc.player);
            cartSlots |= 1 << slot;
            hasCart = true;
        }
    }

    private boolean choosePosition() {
        if (!hasRails() && !BaseRailBlock.isRail(mc.level.getBlockState(target.blockPosition()))) {
            missing("no rails");
            return false;
        }

        BlockPos feet = target.blockPosition();
        BlockPos[] candidates = { feet, feet.north(), feet.south(), feet.east(), feet.west() };

        for (BlockPos pos : candidates) {
            BlockState state = mc.level.getBlockState(pos);
            boolean rail = BaseRailBlock.isRail(state);

            if (!rail && !isPlant(pos) && !(state.canBeReplaced() && state.getFluidState().isEmpty())) continue;
            if (!rail && (!hasRails() || !hasSupport(pos))) continue;
            if (!inReach(pos) || tooClose(pos) || !canSee(aimPoint(pos))) continue;
            if (targetInTheWay(pos)) continue;

            boolean needsFire = weapon == Weapon.Crossbow;
            BlockPos fire = needsFire ? findFirePos(pos) : null;
            if (needsFire && fire == null) continue;

            railPos = pos.immutable();
            firePos = fire;
            return true;
        }

        return false;
    }

    /** Whether the arrow would hit the target before reaching the cart. */
    private boolean targetInTheWay(BlockPos pos) {
        Vec3 from = arrowOrigin();
        Vec3 to = aimPoint(pos);
        AABB cart = new AABB(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 0.75, pos.getZ() + 1).inflate(0.3);

        Vec3 onTarget = target.getBoundingBox().inflate(0.3).clip(from, to).orElse(null);
        if (onTarget == null) return false;
        Vec3 onCart = cart.clip(from, to).orElse(to);
        // The cart must be clearly in front: the target may nudge it while the arrow is flying.
        return from.distanceTo(onTarget) < from.distanceTo(onCart) + 0.1;
    }

    /** A spot on the arrow's path, as close to the cart as possible. */
    private BlockPos findFirePos(BlockPos cart) {
        Vec3 aim = aimPoint(cart);
        Vec3 back = arrowOrigin().subtract(aim);
        double length = back.length();
        Vec3 direction = back.normalize();

        for (double d = 0.3; d < Math.min(length, 3.0); d += 0.1) {
            Vec3 point = aim.add(direction.scale(d));
            // The arrow has to cross the fire before it touches the cart.
            if (Math.max(Math.abs(point.x - aim.x), Math.abs(point.z - aim.z)) < 0.85) continue;

            BlockPos pos = BlockPos.containing(point);
            if (pos.equals(cart) || !inReach(pos)) continue;

            BlockState state = mc.level.getBlockState(pos);
            if (state.getBlock() instanceof BaseFireBlock) return pos;
            boolean free = isPlant(pos) || state.isAir() && BaseFireBlock.canBePlacedAt(mc.level, pos, Direction.UP);
            if (free && hasSupport(pos) && !mc.player.getBoundingBox().intersects(new AABB(pos))) {
                return pos;
            }
        }

        return null;
    }

    private boolean stillValid() {
        // Once the bow is being released there is nothing left to abort.
        if (releasing) return true;
        if (target == null || !target.isAlive() || target.isRemoved()) return false;
        if (PlayerUtils.distanceTo(target) > targetRange.get()) return false;

        return target.position().distanceTo(Vec3.atBottomCenterOf(railPos)) <= 1.8 && !tooClose(railPos);
    }

    /** The client predicts blocks, so rail, fire and cart can follow each other without waiting. */
    private void placeGround() {
        if (stepTicks % RETRY_TICKS != 0) return;

        clear(railPos);
        if (firePos != null) clear(firePos);

        if (!BaseRailBlock.isRail(mc.level.getBlockState(railPos))) {
            useOn(stack -> stack.is(ItemTags.RAILS), topOf(railPos.below()));
            if (step == Step.Idle) return;
        }
        if (firePos != null && !hasFire()) {
            useOn(stack -> stack.is(Items.FLINT_AND_STEEL), topOf(firePos.below()));
        }
    }

    /** Plants break in one hit, in the same tick the block is placed. */
    private void clear(BlockPos pos) {
        if (isPlant(pos)) mc.gameMode.startDestroyBlock(pos, Direction.UP);
    }

    private boolean isPlant(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        if (state.isAir() || !state.getFluidState().isEmpty() || state.getBlock() instanceof BaseFireBlock) return false;

        return state.getDestroySpeed(mc.level, pos) == 0 && (state.canBeReplaced() || state.getBlock() instanceof VegetationBlock);
    }

    private void placeCart() {
        // One from an earlier try may still be waiting.
        if (cart() != null) return;

        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(railPos), Direction.UP, railPos, false);
        useOn(stack -> stack.is(Items.TNT_MINECART), hit);
        refill();
    }

    /** The cart for this spot. It may have rolled along the rail a little. */
    private MinecartTNT cart() {
        Vec3 center = Vec3.atBottomCenterOf(railPos);
        MinecartTNT closest = null;

        for (MinecartTNT cart : mc.level.getEntitiesOfClass(MinecartTNT.class, new AABB(railPos).inflate(0.4), cart -> !cart.isRemoved())) {
            if (closest == null || cart.position().distanceToSqr(center) < closest.position().distanceToSqr(center)) closest = cart;
        }
        return closest;
    }

    /** Clicks a block with an item from anywhere in the inventory, without changing slots. */
    private void useOn(Predicate<ItemStack> wanted, BlockHitResult hit) {
        if (wanted.test(mc.player.getOffhandItem())) {
            BlockUtils.interact(hit, InteractionHand.OFF_HAND, true);
            return;
        }

        FindItemResult item = InvUtils.find(wanted, 0, 35);
        if (!item.found() || mc.player.containerMenu != mc.player.inventoryMenu) {
            stop();
            return;
        }

        // Swapped in and back within one tick, so whatever was in the offhand never really leaves it.
        swapWithOffhand(item.slot());
        BlockUtils.interact(hit, InteractionHand.OFF_HAND, true);
        swapWithOffhand(item.slot());
    }

    private void swapWithOffhand(int slot) {
        int menuSlot = slot < 9 ? 36 + slot : slot;
        mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId, menuSlot, OFFHAND_BUTTON, ContainerInput.SWAP, mc.player);
    }

    /** Holds the item, keeping the slot selected, and returns the hand it is in. */
    private InteractionHand select(FindItemResult item) {
        if (item.isOffhand()) return InteractionHand.OFF_HAND;

        int selected = mc.player.getInventory().getSelectedSlot();
        if (selected != item.slot()) {
            if (originSlot < 0) originSlot = selected;
            InvUtils.swap(item.slot(), false);
        }
        return InteractionHand.MAIN_HAND;
    }

    private void startUsing(InteractionHand hand) {
        // The key has to stay down, or the game releases the item again.
        mc.options.keyUse.setDown(true);
        holdingUse = true;
        mc.gameMode.useItem(mc.player, hand);
    }

    /** Releases what this module is holding. A drawn bow only shoots when we mean it to. */
    private void letGo() {
        if (!holdingUse) return;
        holdingUse = false;
        mc.options.keyUse.setDown(false);
        if (mc.player == null || !mc.player.isUsingItem()) return;

        if (!mc.player.getUseItem().is(Items.BOW) || releasing) {
            mc.gameMode.releaseUsingItem(mc.player);
        } else {
            // Swapping hands twice ends the use on the server without firing.
            swapHands();
            swapHands();
            mc.player.stopUsingItem();
        }
    }

    private void swapHands() {
        mc.getConnection().send(new ServerboundPlayerActionPacket(
            ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
    }

    /** Ends the current attempt. A load or draw in progress carries on, and keeps its slot. */
    private void finish() {
        step = Step.Idle;
        target = null;
        railPos = null;
        firePos = null;
        releasing = false;

        if (mc.player != null && !holdingUse && originSlot >= 0) {
            InvUtils.swap(originSlot, false);
            originSlot = -1;
        }
    }

    /** Gives everything up and goes back to what you were holding. */
    private void stop() {
        letGo();
        finish();
    }

    private boolean hasFire() {
        return firePos != null && mc.level.getBlockState(firePos).getBlock() instanceof BaseFireBlock;
    }

    private double speed() {
        if (weapon == Weapon.Crossbow) return CROSSBOW_SPEED;

        int drawn = Math.max(mc.player.getTicksUsingItem(), DRAW_TICKS);
        return BowItem.getPowerForTime(drawn) * 3;
    }

    /** Where to point for an arrow of this speed to hit the cart. */
    private Vec3 aim(double speed) {
        MinecartTNT cart = cart();
        return compensate(cart != null ? cart.position().add(0, 0.35, 0) : aimPoint(railPos), speed);
    }

    private float yawTo(Vec3 point) {
        Vec3 way = point.subtract(arrowOrigin());
        return (float) Math.toDegrees(Math.atan2(way.z, way.x)) - 90;
    }

    private float pitchTo(Vec3 point) {
        Vec3 way = point.subtract(arrowOrigin());
        return (float) -Math.toDegrees(Math.atan2(way.y, Math.hypot(way.x, way.z)));
    }

    /** Turns on the server only. */
    private void look(Vec3 point) {
        Rotations.rotate(yawTo(point), pitchTo(point), 50);
    }

    private BlockHitResult topOf(BlockPos pos) {
        return new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false);
    }

    private boolean hasSupport(BlockPos pos) {
        BlockPos below = pos.below();
        // Clicking a chest or the like would open it instead of placing.
        return Block.canSupportRigidBlock(mc.level, below) && !BlockUtils.isClickable(mc.level.getBlockState(below).getBlock());
    }

    /** Measured to the nearest point of the block, like the server does. */
    private boolean inReach(BlockPos pos) {
        return new AABB(pos).distanceToSqr(mc.player.getEyePosition()) <= PLACE_RANGE * PLACE_RANGE;
    }

    private boolean tooClose(BlockPos pos) {
        return mc.player.position().distanceTo(Vec3.atBottomCenterOf(pos)) < minSelfDistance.get();
    }

    private boolean canSee(Vec3 point) {
        ClipContext context = new ClipContext(mc.player.getEyePosition(), point, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, mc.player);
        return mc.level.clip(context).getType() == HitResult.Type.MISS;
    }

    private Vec3 aimPoint(BlockPos pos) {
        return new Vec3(pos.getX() + 0.5, pos.getY() + 0.35, pos.getZ() + 0.5);
    }

    private Vec3 arrowOrigin() {
        return mc.player.getEyePosition().subtract(0, 0.1, 0);
    }

    /** Raises the aim point by as much as the arrow drops on the way there. */
    private Vec3 compensate(Vec3 point, double speed) {
        Vec3 origin = arrowOrigin();
        double distance = Math.hypot(point.x - origin.x, point.z - origin.z);
        double height = point.y - origin.y;
        double aimHeight = height;

        for (int i = 0; i < 5; i++) {
            double angle = Math.atan2(aimHeight, distance);
            double vx = Math.cos(angle) * speed;
            double vy = Math.sin(angle) * speed;
            double x = 0;
            double y = 0;

            for (int tick = 0; tick < 100; tick++) {
                if (x + vx >= distance) {
                    y += vy * (distance - x) / vx;
                    break;
                }
                x += vx;
                y += vy;
                vx *= 0.99;
                vy = vy * 0.99 - 0.05;
            }

            aimHeight += height - y;
        }

        return new Vec3(point.x, origin.y + aimHeight, point.z);
    }

    private boolean has(Predicate<ItemStack> wanted) {
        return InvUtils.findInHotbar(wanted).found();
    }

    private boolean hasRails() {
        return InvUtils.find(stack -> stack.is(ItemTags.RAILS)).found();
    }

    /** Creative mode shoots without any. */
    private boolean hasArrows() {
        return mc.player.hasInfiniteMaterials() || InvUtils.find(stack -> stack.is(ItemTags.ARROWS)).found();
    }

    private boolean isFlameBow(ItemStack stack) {
        return stack.is(Items.BOW) && Utils.hasEnchantment(stack, Enchantments.FLAME);
    }

    private boolean isChargedCrossbow(ItemStack stack) {
        return isUsableCrossbow(stack) && CrossbowItem.isCharged(stack);
    }

    /** A crossbow loaded with a firework would not set off the cart. */
    private boolean isUsableCrossbow(ItemStack stack) {
        if (!stack.is(Items.CROSSBOW)) return false;

        ChargedProjectiles loaded = stack.get(DataComponents.CHARGED_PROJECTILES);
        return loaded == null || !loaded.contains(Items.FIREWORK_ROCKET);
    }
}
