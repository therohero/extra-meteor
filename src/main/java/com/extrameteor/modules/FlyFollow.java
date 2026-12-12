package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import com.extrameteor.util.FlightPath;
import io.netty.buffer.Unpooled;
import meteordevelopment.meteorclient.events.entity.player.PlayerMoveEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.mixin.LocalPlayerAccessor;
import meteordevelopment.meteorclient.mixin.ServerboundMovePlayerPacketAccessor;
import meteordevelopment.meteorclient.mixininterface.IVec3;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Portal;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.waypoints.TrackedWaypoint;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Flies after a player and keeps a set distance, finding its way around walls. Out of sight it goes by the locator bar,
 * and without that by the way they were seen going, into the portal if that is where it ends. While it flies, it keeps
 * the server from counting a fall.
 */
public class FlyFollow extends Module {
    // A vanilla server kicks for floating after 80 ticks without moving down.
    private static final int SINK_EVERY = 40;
    private static final double SINK = 0.04;
    // How often the way is worked out again.
    private static final int PLAN_TICKS = 5;
    private static final double AZIMUTH_REACH = 48;
    private static final int TRAIL_LENGTH = 600;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<String> player = sgGeneral.add(new StringSetting.Builder()
        .name("player")
        .description("Who to follow. Empty means whoever is closest when you turn this on.")
        .defaultValue("")
        .build()
    );

    private final Setting<Double> distance = sgGeneral.add(new DoubleSetting.Builder()
        .name("distance")
        .description("How far behind them to stay.")
        .defaultValue(3)
        .range(0, 20)
        .sliderRange(0, 10)
        .build()
    );

    // No more than three blocks per tick, which is as far as you can drop without fall damage.
    private final Setting<Double> speed = sgGeneral.add(new DoubleSetting.Builder()
        .name("speed")
        .description("Blocks per tick.")
        .defaultValue(1)
        .range(0.1, 3)
        .sliderRange(0.1, 3)
        .build()
    );

    /** Somewhere to get to. When there is a range, it is enough to be that close with nothing in between. */
    private record Goal(Vec3 pos, double range) {}

    private final List<Vec3> trail = new ArrayList<>();
    private List<Vec3> path = List.of();
    private String name;
    private UUID id;
    private boolean flying, forgetFall;
    private int ticks, sincePlan, along;
    private Vec3 plannedFor;
    private Level level;
    // How the target is being followed, for the module list.
    private String state;

    public FlyFollow() {
        super(ExtraMeteor.CATEGORY, "fly-follow", "Flies after a player until you turn it off.");
    }

    @Override
    public void onActivate() {
        name = null;
        id = null;
        flying = false;
        ticks = 0;
        level = null;
        forget();
    }

    /** Everything that only holds in the world it was seen in. */
    private void forget() {
        trail.clear();
        path = List.of();
        plannedFor = null;
        along = 0;
    }

    @Override
    public String getInfoString() {
        if (name == null) return "nobody in sight";
        return state == null ? name : state + " " + name;
    }

    @EventHandler
    private void onMove(PlayerMoveEvent event) {
        if (event.type != MoverType.SELF || mc.player.isPassenger()) return;

        if (level != mc.level) {
            level = mc.level;
            forget();
            forgetFall = true;
        }

        FlightPath flight = new FlightPath(mc.player);
        Goal goal = goal(flight);
        // Before the first sighting you move as usual. Losing them later leaves you hovering.
        if (goal == null && !flying) return;

        if (!flying) {
            flying = true;
            forgetFall = true;
            ((LocalPlayerAccessor) mc.player).meteor$setPositionReminder(20);
        }

        Vec3 move = goal == null ? Vec3.ZERO : towards(flight, goal);
        if (++ticks % SINK_EVERY == 0 && !mc.player.onGround()) move = new Vec3(move.x, Math.min(move.y, -SINK), move.z);

        ((IVec3) event.movement).meteor$set(move.x, move.y, move.z);
        mc.player.setDeltaMovement(new Vec3(0, 0, 0));
    }

    /** What is known about where they are, best first. */
    private Goal goal(FlightPath flight) {
        Player target = findTarget();
        if (target != null) {
            state = null;
            id = target.getUUID();
            remember(target.position());
            return new Goal(target.position(), Math.max(distance.get(), 0.8));
        }
        if (name == null) return null;

        TrackedWaypoint waypoint = waypoint();
        Vec3 seen = trail.isEmpty() ? null : trail.getLast();
        double height = seen != null ? seen.y : mc.player.getY();

        if (waypoint != null) {
            int[] numbers = read(waypoint);
            String kind = waypoint.getClass().getSimpleName();
            state = "locating";

            if (kind.startsWith("Vec3i")) return new Goal(new Vec3(numbers[0] + 0.5, numbers[1], numbers[2] + 0.5), Math.max(distance.get(), 0.8));
            if (kind.startsWith("Chunk")) return new Goal(new Vec3(numbers[0] * 16 + 8, height, numbers[1] * 16 + 8), 4);
            if (kind.startsWith("Azimuth")) {
                float angle = Float.intBitsToFloat(numbers[0]);
                Vec3 way = new Vec3(-Math.sin(angle), 0, Math.cos(angle)).scale(AZIMUTH_REACH);
                return new Goal(new Vec3(mc.player.getX() + way.x, height, mc.player.getZ() + way.z), 4);
            }
        }

        state = "lost";
        return seen == null ? null : retrace(flight);
    }

    private void remember(Vec3 position) {
        if (trail.isEmpty() || trail.getLast().distanceToSqr(position) > 1) {
            // A jump is a teleport: the way before it leads nowhere now.
            if (!trail.isEmpty() && trail.getLast().distanceToSqr(position) > 400) trail.clear();
            trail.add(position);
            if (trail.size() > TRAIL_LENGTH) trail.removeFirst();
        }
        along = -1;
    }

    /** Goes the way they went, and through the portal at the end of it. */
    private Goal retrace(FlightPath flight) {
        if (along < 0 || along >= trail.size()) {
            along = 0;
            for (int i = 0; i < trail.size(); i++) {
                if (trail.get(i).distanceToSqr(mc.player.position()) <= trail.get(along).distanceToSqr(mc.player.position())) along = i;
            }
        }
        while (along < trail.size() - 1 && (trail.get(along).distanceTo(mc.player.position()) < 1.5
            || flight.clear(mc.player.position(), trail.get(along + 1)))) along++;

        if (along == trail.size() - 1) {
            Vec3 end = trail.getLast();
            BlockPos at = BlockPos.containing(end);
            for (BlockPos pos : BlockPos.betweenClosed(at.offset(-2, -1, -2), at.offset(2, 2, 2))) {
                if (mc.level.getBlockState(pos).getBlock() instanceof Portal) return new Goal(FlightPath.point(pos), 0);
            }
            return new Goal(end, 0);
        }

        return new Goal(trail.get(along), 0);
    }

    private Vec3 towards(FlightPath flight, Goal goal) {
        Vec3 position = mc.player.position();
        double range = goal.range;

        if (range > 0 && position.distanceTo(goal.pos) <= range + 0.3 && flight.clear(position, goal.pos)) {
            // Close enough. Back off if they walk into you.
            Vec3 away = position.subtract(goal.pos).multiply(1, 0, 1);
            if (away.lengthSqr() < 1.0E-4 || position.distanceTo(goal.pos) > range - 1) return Vec3.ZERO;
            Vec3 back = position.add(away.normalize().scale(Math.min(speed.get(), range - position.distanceTo(goal.pos))));
            return flight.clear(position, back) ? back.subtract(position) : Vec3.ZERO;
        }

        // Straight there when nothing is in the way.
        Vec3 spot = range > 0 ? goal.pos.add(position.subtract(goal.pos).normalize().scale(range)) : goal.pos;
        if (flight.clear(position, spot)) {
            path = List.of();
            return limit(spot.subtract(position));
        }

        if (++sincePlan >= PLAN_TICKS || path.isEmpty() || plannedFor == null || plannedFor.distanceToSqr(goal.pos) > 4) {
            path = flight.find(position, goal.pos, Math.max(range, 0.8));
            plannedFor = goal.pos;
            sincePlan = 0;
        }

        // The furthest point of the way that can be flown to directly.
        for (int i = path.size() - 1; i >= 0; i--) {
            if (position.distanceToSqr(path.get(i)) > 0.01 && flight.clear(position, path.get(i))) return limit(path.get(i).subtract(position));
        }

        // Wedged against something: get back to the middle of the block.
        return path.isEmpty() ? Vec3.ZERO : limit(path.getFirst().subtract(position));
    }

    private Vec3 limit(Vec3 way) {
        return way.length() > speed.get() ? way.normalize().scale(speed.get()) : way;
    }

    private Player findTarget() {
        String wanted = player.get().trim();
        if (!wanted.isEmpty() && !wanted.equalsIgnoreCase(name)) {
            name = wanted;
            id = null;
            forget();
        }

        Player closest = null;
        for (Player other : mc.level.players()) {
            if (other == mc.player || other.isSpectator() || !other.isAlive()) continue;

            if (name != null) {
                if (other.getName().getString().equalsIgnoreCase(name)) return other;
            } else if (closest == null || mc.player.distanceToSqr(other) < mc.player.distanceToSqr(closest)) {
                closest = other;
            }
        }

        if (closest != null) name = closest.getName().getString();
        else if (name == null) pickFromLocator();
        return closest;
    }

    /** Nobody in view, so take the nearest one the locator bar shows. */
    private void pickFromLocator() {
        double[] best = { Double.MAX_VALUE };
        mc.getConnection().getWaypointManager().forEachWaypoint(mc.player, waypoint -> waypoint.id().ifLeft(uuid -> {
            PlayerInfo info = mc.getConnection().getPlayerInfo(uuid);
            if (info == null || uuid.equals(mc.player.getUUID()) || waypoint.distanceSquared(mc.player) > best[0]) return;

            best[0] = waypoint.distanceSquared(mc.player);
            name = info.getProfile().name();
            id = uuid;
        }));
    }

    private TrackedWaypoint waypoint() {
        if (id == null) {
            PlayerInfo info = mc.getConnection().getPlayerInfo(name);
            if (info != null) id = info.getProfile().id();
        }
        if (id == null) return null;

        TrackedWaypoint[] found = { null };
        mc.getConnection().getWaypointManager().forEachWaypoint(mc.player, waypoint -> {
            if (waypoint.id().left().filter(id::equals).isPresent()) found[0] = waypoint;
        });
        return found[0];
    }

    /** The game keeps what a waypoint says to itself, so read it the way it is sent over the network. */
    private int[] read(TrackedWaypoint waypoint) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        waypoint.writeContents(buffer);

        int[] numbers = new int[3];
        if (waypoint.getClass().getSimpleName().startsWith("Azimuth")) numbers[0] = buffer.readInt();
        else for (int i = 0; i < 3 && buffer.isReadable(); i++) numbers[i] = buffer.readVarInt();

        buffer.release();
        return numbers;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    private void onSendPacket(PacketEvent.Send event) {
        if (!flying || mc.player.getAbilities().instabuild || mc.player.isFallFlying()) return;
        if (!(event.packet instanceof ServerboundMovePlayerPacket packet)) return;

        ServerboundMovePlayerPacketAccessor accessor = (ServerboundMovePlayerPacketAccessor) packet;

        if (!forgetFall) {
            accessor.meteor$setOnGround(true);
            return;
        }

        // Moving up while airborne is what makes the server forget a fall from before.
        accessor.meteor$setOnGround(false);
        if (!packet.hasPosition()) return;

        accessor.meteor$setY(Math.max(packet.getY(mc.player.getY()), mc.player.yOld) + 0.01);
        forgetFall = false;
    }
}
