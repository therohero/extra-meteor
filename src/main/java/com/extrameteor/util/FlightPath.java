package com.extrameteor.util;

import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/** Finds a way through loaded blocks for something that flies and is as big as a player. */
public class FlightPath {
    // Positions looked at before settling for the best one found.
    private static final int BUDGET = 40000;
    private static final double LIFT = 0.1;

    private record Open(BlockPos pos, int cost, double total) {}

    private final Player player;
    private final Level level;
    private final Long2BooleanOpenHashMap passable = new Long2BooleanOpenHashMap();

    public FlightPath(Player player) {
        this.player = player;
        this.level = player.level();
    }

    /** Where to be while passing through a block. */
    public static Vec3 point(BlockPos pos) {
        return new Vec3(pos.getX() + 0.5, pos.getY() + LIFT, pos.getZ() + 0.5);
    }

    /**
     * The way from here to within {@code range} of the goal, with nothing solid between the end and the goal. When there
     * is no such way, it leads to the edge of the loaded world closest to the goal, or else the closest spot.
     */
    public List<Vec3> find(Vec3 from, Vec3 goal, double range) {
        BlockPos start = BlockPos.containing(from.add(0, LIFT, 0));

        PriorityQueue<Open> open = new PriorityQueue<>((a, b) -> Double.compare(a.total, b.total));
        Map<BlockPos, BlockPos> parent = new HashMap<>();
        Map<BlockPos, Integer> costs = new HashMap<>();
        open.add(new Open(start, 0, 0));
        costs.put(start, 0);

        BlockPos closest = start, frontier = null;
        double closestLeft = Double.MAX_VALUE, frontierLeft = Double.MAX_VALUE;

        for (int looked = 0; looked < BUDGET && !open.isEmpty(); looked++) {
            Open current = open.poll();
            BlockPos pos = current.pos;
            if (current.cost > costs.get(pos)) continue;

            double left = point(pos).distanceTo(goal);
            if (left <= range && clear(point(pos), goal)) return trace(parent, start, pos);
            if (left < closestLeft) {
                closestLeft = left;
                closest = pos;
            }

            for (Direction direction : Direction.values()) {
                BlockPos next = pos.relative(direction);
                if (next.getY() < level.getMinY() || next.getY() > level.getMaxY() + 8) continue;

                if (!level.hasChunkAt(next)) {
                    if (left < frontierLeft) {
                        frontierLeft = left;
                        frontier = pos;
                    }
                    continue;
                }

                int cost = current.cost + 1;
                if (cost >= costs.getOrDefault(next, Integer.MAX_VALUE) || !passable(next) || !canStep(pos, next)) continue;

                costs.put(next, cost);
                parent.put(next, pos);
                Vec3 point = point(next);
                double guess = Math.abs(point.x - goal.x) + Math.abs(point.y - goal.y) + Math.abs(point.z - goal.z);
                // Weighted a little, so it heads for the goal before it spreads out.
                open.add(new Open(next, cost, cost + guess * 1.2));
            }
        }

        return trace(parent, start, frontier != null ? frontier : closest);
    }

    /** Whether you can fly straight from one point to the other. */
    public boolean clear(Vec3 from, Vec3 to) {
        double length = from.distanceTo(to);
        int steps = Math.max(1, (int) Math.ceil(length / 0.25));

        for (int i = 1; i <= steps; i++) {
            if (!fits(box(from.lerp(to, (double) i / steps)))) return false;
        }
        return true;
    }

    private List<Vec3> trace(Map<BlockPos, BlockPos> parent, BlockPos start, BlockPos end) {
        List<Vec3> path = new ArrayList<>();
        for (BlockPos pos = end; pos != null && !pos.equals(start); pos = parent.get(pos)) path.add(point(pos));
        path.add(point(start));
        Collections.reverse(path);
        return path;
    }

    private boolean passable(BlockPos pos) {
        long key = pos.asLong();
        if (!passable.containsKey(key)) passable.put(key, fits(box(point(pos))));
        return passable.get(key);
    }

    private boolean canStep(BlockPos from, BlockPos to) {
        // Doors, panes and the like can stand between two free spots.
        return fits(box(point(from)).minmax(box(point(to))));
    }

    private AABB box(Vec3 feet) {
        return new AABB(feet.x - 0.3, feet.y, feet.z - 0.3, feet.x + 0.3, feet.y + 1.8, feet.z + 0.3);
    }

    private boolean fits(AABB box) {
        AABB inner = box.deflate(0.001);
        if (!level.noBlockCollision(player, inner)) return false;

        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(inner.getMinPosition()), BlockPos.containing(inner.getMaxPosition()))) {
            if (hurts(level.getBlockState(pos))) return false;
        }
        return true;
    }

    private boolean hurts(BlockState state) {
        return state.getFluidState().is(FluidTags.LAVA) || state.getBlock() instanceof BaseFireBlock
            || state.is(Blocks.COBWEB) || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.POWDER_SNOW);
    }
}
