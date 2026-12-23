package com.lizhi.sim.alg;

import com.lizhi.sim.model.Agv;
import com.lizhi.sim.model.FloorMap;
import com.lizhi.sim.model.TimedPath;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * 单层优先级规划：给一台 AGV 规划“取货 → 停留 → 送货 → 停留 → 回自己的停靠位”的时空 A* 路径，
 * 避开其他 AGV 已定的计划（先规划的优先）。时刻以走一格的时间为单位。
 *
 * <p>每条计划都以自己的停靠位结束，而且没有人会经过别人的停靠位。所以从停靠位出发时，
 * 最迟等其他 AGV 都回位后总能规划成功；在半路接任务时可能失败，调用方保留原计划即可。
 */
public class PrioritizedPlanner {

    /** 规划结果：整条路径，以及取货、送货停留结束的时刻。 */
    public record Plan(TimedPath path, int loaded, int unloaded) {
    }

    private static final int MAX_EXPANSIONS = 200_000;
    private static final int[] START_DELAYS = {0, 5, 10, 20, 40, 80};

    private final FloorMap map;
    private final List<Agv> agvs;
    private final boolean[] parking;
    /** 目标格 → 各格到它的最短步数；不穿过停靠位。 */
    private final Map<Integer, int[]> distances = new HashMap<>();

    public PrioritizedPlanner(FloorMap map, List<Agv> agvs) {
        this.map = map;
        this.agvs = agvs;
        this.parking = new boolean[map.size()];
        for (Agv a : agvs) {
            parking[a.parkingCell()] = true;
        }
    }

    /** 静态最短步数；到不了为 Integer.MAX_VALUE。 */
    public int distance(int from, int to) {
        return distances.computeIfAbsent(to, this::bfs)[from];
    }

    /**
     * @param now 当前时刻（格时间，可为小数）
     * @return 规划不出来为 null
     */
    public Plan plan(Agv agv, double now, int pickup, int loadTicks, int delivery, int unloadTicks) {
        int current = (int) Math.floor(now + 1e-9);
        int start = (int) Math.ceil(now - 1e-9);
        int startCell = agv.path() == null ? agv.cell() : agv.path().cellAt(start);
        List<TimedPath> others = new ArrayList<>();
        int clear = start;
        for (Agv o : agvs) {
            if (o != agv) {
                TimedPath p = o.path() != null ? o.path()
                        : new TimedPath(o.id(), new int[]{o.cell()}, new int[]{0});
                others.add(p);
                clear = Math.max(clear, p.end());
            }
        }
        boolean parked = startCell == agv.parkingCell();
        List<Integer> delays = new ArrayList<>(List.of(0));
        if (parked) {
            for (int d : START_DELAYS) {
                if (d > 0 && start + d < clear) {
                    delays.add(d);
                }
            }
            delays.add(clear - start);
        }
        for (int delay : delays) {
            Cells cells = new Cells(start, startCell);
            for (int i = 0; i < delay; i++) {
                cells.add(startCell);
            }
            if (!leg(cells, pickup, loadTicks, others)) {
                continue;
            }
            int loaded = cells.tick();
            if (!leg(cells, delivery, unloadTicks, others)) {
                continue;
            }
            int unloaded = cells.tick();
            if (leg(cells, agv.parkingCell(), 0, others)) {
                return new Plan(cells.toPath(agv.id(), current, agv.cell()), loaded, unloaded);
            }
        }
        return null;
    }

    /** 走到 goal 并停 dwell 个时刻，接在 cells 后面。 */
    private boolean leg(Cells cells, int goal, int dwell, List<TimedPath> others) {
        List<Integer> steps = search(cells.last(), cells.tick(), goal, dwell, others);
        if (steps == null) {
            return false;
        }
        steps.forEach(cells::add);
        for (int i = 0; i < dwell; i++) {
            cells.add(goal);
        }
        return true;
    }

    private record Node(int cell, int tick, int f, int h, Node parent) {
    }

    private List<Integer> search(int from, int t0, int goal, int dwell, List<TimedPath> others) {
        int[] h = distances.computeIfAbsent(goal, this::bfs);
        if (h[from] == Integer.MAX_VALUE) {
            throw new IllegalStateException(map.id() + " 从格 " + from + " 走不到格 " + goal);
        }
        // 目标格最早能停满 dwell 的时刻，作为 f 的下界，避免在目标被占时把整层都搜一遍
        int horizon = t0;
        for (TimedPath p : others) {
            horizon = Math.max(horizon, p.end());
        }
        int earliest = t0 + h[from];
        while (!canStay(goal, earliest, dwell, others)) {
            if (++earliest > horizon + h[from] + 1) {
                return null;
            }
        }
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingInt(Node::f).thenComparingInt(Node::h)
                .thenComparingInt(Node::tick).thenComparingInt(Node::cell));
        Set<Long> seen = new HashSet<>();
        open.add(new Node(from, t0, earliest, h[from], null));
        seen.add(key(from, t0));
        for (int n = 0; !open.isEmpty() && n < MAX_EXPANSIONS; n++) {
            Node u = open.poll();
            if (u.cell == goal && u.tick >= earliest && canStay(goal, u.tick, dwell, others)) {
                List<Integer> steps = new ArrayList<>();
                for (Node v = u; v.parent != null; v = v.parent) {
                    steps.add(0, v.cell);
                }
                return steps;
            }
            int t = u.tick + 1;
            expand(open, seen, u, u.cell, t, goal, from, h, earliest, others);
            int x = u.cell % map.width();
            if (x > 0) {
                expand(open, seen, u, u.cell - 1, t, goal, from, h, earliest, others);
            }
            if (x < map.width() - 1) {
                expand(open, seen, u, u.cell + 1, t, goal, from, h, earliest, others);
            }
            if (u.cell >= map.width()) {
                expand(open, seen, u, u.cell - map.width(), t, goal, from, h, earliest, others);
            }
            if (u.cell + map.width() < map.size()) {
                expand(open, seen, u, u.cell + map.width(), t, goal, from, h, earliest, others);
            }
        }
        return null;
    }

    private void expand(PriorityQueue<Node> open, Set<Long> seen, Node u, int v, int t, int goal, int from, int[] h,
                        int earliest, List<TimedPath> others) {
        if (map.blocked(v) || h[v] == Integer.MAX_VALUE || (parking[v] && v != goal && v != from)
                || !free(v, t, others) || swaps(u.cell, v, t, others) || !seen.add(key(v, t))) {
            return;
        }
        open.add(new Node(v, t, Math.max(earliest, t + h[v]), h[v], u));
    }

    private boolean canStay(int cell, int tick, int dwell, List<TimedPath> others) {
        for (int t = tick; t <= tick + dwell; t++) {
            if (!free(cell, t, others)) {
                return false;
            }
        }
        return true;
    }

    /** 格子没有被占，所在的互斥窄通道里也没有别的 AGV。 */
    private boolean free(int cell, int tick, List<TimedPath> others) {
        int passage = map.passageOf(cell);
        for (TimedPath p : others) {
            int c = p.cellAt(tick);
            if (c == cell || (passage >= 0 && map.passageOf(c) == passage)) {
                return false;
            }
        }
        return true;
    }

    private static boolean swaps(int u, int v, int tick, List<TimedPath> others) {
        if (u == v) {
            return false;
        }
        for (TimedPath p : others) {
            if (p.cellAt(tick) == u && p.cellAt(tick - 1) == v) {
                return true;
            }
        }
        return false;
    }

    private static long key(int cell, int tick) {
        return ((long) tick << 32) | cell;
    }

    private int[] bfs(int goal) {
        int[] d = new int[map.size()];
        Arrays.fill(d, Integer.MAX_VALUE);
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        d[goal] = 0;
        queue.add(goal);
        while (!queue.isEmpty()) {
            int u = queue.poll();
            if (parking[u] && u != goal) {
                continue;
            }
            int x = u % map.width();
            int[] next = {x > 0 ? u - 1 : -1, x < map.width() - 1 ? u + 1 : -1, u - map.width(), u + map.width()};
            for (int v : next) {
                if (v >= 0 && v < map.size() && !map.blocked(v) && d[v] == Integer.MAX_VALUE) {
                    d[v] = d[u] + 1;
                    queue.add(v);
                }
            }
        }
        return d;
    }

    /** 从 start 时刻起逐时刻的格子。 */
    private static final class Cells {
        private final int start;
        private final List<Integer> list = new ArrayList<>();

        Cells(int start, int cell) {
            this.start = start;
            list.add(cell);
        }

        void add(int cell) { list.add(cell); }

        int last() { return list.get(list.size() - 1); }

        int tick() { return start + list.size() - 1; }

        /** 若此刻在两格之间，前面补上当前格，避免提前跳到下一格。 */
        TimedPath toPath(String agvId, int current, int currentCell) {
            int pad = start - current;
            int[] cells = new int[list.size() + pad];
            int[] times = new int[cells.length];
            for (int i = 0; i < cells.length; i++) {
                cells[i] = i < pad ? currentCell : list.get(i - pad);
                times[i] = current + i;
            }
            return new TimedPath(agvId, cells, times);
        }
    }
}
