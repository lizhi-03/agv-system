package com.lizhi.sim.physics;

import com.lizhi.sim.model.FloorMap;
import com.lizhi.sim.model.TimedPath;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 同层 AGV 顶点冲突和边冲突（交换位置）校验。检出即记一次 collision 并抛 {@link CollisionException}。
 *
 * <p>格号只在一层内有意义，所以每次调用只能传同一 FloorMap 上的 AGV，多层时逐层调用。
 */
public class CollisionValidator {

    private final Runnable collisionCounter;

    /** @param collisionCounter 把 metrics 的 collision 加 1 */
    public CollisionValidator(Runnable collisionCounter) {
        this.collisionCounter = collisionCounter;
    }

    /** 仿真中每步调：本步和上一步各 AGV 所在格。 */
    public void checkStep(double t, Map<String, Integer> cellNow, Map<String, Integer> cellPrev) {
        List<String> ids = new ArrayList<>(new TreeSet<>(cellNow.keySet()));
        Map<Integer, String> occupied = new HashMap<>();
        for (String id : ids) {
            int cell = cellNow.get(id);
            String other = occupied.putIfAbsent(cell, id);
            if (other != null) {
                fail(CollisionException.Type.VERTEX, t, other, id, cell, cell);
            }
        }
        for (String a : ids) {
            Integer from = cellPrev.get(a);
            int to = cellNow.get(a);
            if (from == null || from == to) {
                continue;
            }
            String b = occupied.get(from);
            if (b != null && !b.equals(a) && Integer.valueOf(to).equals(cellPrev.get(b))) {
                fail(CollisionException.Type.EDGE, t, a, b, to, from);
            }
        }
    }

    /** 互斥窄通道：同一通道里同时有两台 AGV 就算冲突，记为 PASSAGE。 */
    public void checkPassages(double t, FloorMap map, Map<String, Integer> cellNow) {
        if (map.passages().isEmpty()) {
            return;
        }
        Map<Integer, String> inside = new HashMap<>();
        for (String id : new TreeSet<>(cellNow.keySet())) {
            int cell = cellNow.get(id);
            int passage = map.passageOf(cell);
            String other = passage < 0 ? null : inside.putIfAbsent(passage, id);
            if (other != null) {
                fail(CollisionException.Type.PASSAGE, t, other, id, cellNow.get(other), cell);
            }
        }
    }

    /** 规划后调：按整数时刻展开成逐时刻占用再比，走完后停在最后一格也算占用。 */
    public void validate(List<TimedPath> paths) {
        if (paths.isEmpty()) {
            return;
        }
        int start = Integer.MAX_VALUE;
        int end = Integer.MIN_VALUE;
        Set<String> ids = new HashSet<>();
        for (TimedPath p : paths) {
            if (!ids.add(p.agvId())) {
                throw new IllegalArgumentException("同一台 AGV 有多条路径：" + p.agvId());
            }
            start = Math.min(start, p.start());
            end = Math.max(end, p.end());
        }
        Map<String, Integer> prev = Map.of();
        for (int t = start; t <= end; t++) {
            Map<String, Integer> now = new HashMap<>();
            for (TimedPath p : paths) {
                now.put(p.agvId(), p.cellAt(t));
            }
            checkStep(t, now, prev);
            prev = now;
        }
    }

    private void fail(CollisionException.Type type, double t, String a, String b, int cellA, int cellB) {
        collisionCounter.run();
        throw new CollisionException(type, t, a, b, cellA, cellB);
    }
}
