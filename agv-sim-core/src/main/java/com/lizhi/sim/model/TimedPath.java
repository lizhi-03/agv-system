package com.lizhi.sim.model;

import java.util.Arrays;

/**
 * AGV 的时空路径：times[i] 时刻到达 cells[i]，时刻以“走一格的时间”为单位。
 * 两个到达时刻之间停在前一格；开始前在第一格，走完后停在最后一格。
 */
public record TimedPath(String agvId, int[] cells, int[] times) {

    public TimedPath {
        if (times.length == 0 || times.length != cells.length) {
            throw new IllegalArgumentException("路径为空或 cells、times 不等长：" + agvId);
        }
        for (int i = 1; i < times.length; i++) {
            if (times[i] <= times[i - 1]) {
                throw new IllegalArgumentException("times 不是严格递增：" + agvId);
            }
        }
    }

    public int start() { return times[0]; }

    public int end() { return times[times.length - 1]; }

    /** tick 之后的动作整体推迟 delay，期间停在 tick 时刻所在的格子。 */
    public TimedPath delayedAfter(int tick, int delay) {
        int[] shifted = times.clone();
        for (int i = 0; i < shifted.length; i++) {
            if (shifted[i] > tick) {
                shifted[i] += delay;
            }
        }
        return new TimedPath(agvId, cells, shifted);
    }

    public int cellAt(int tick) {
        int i = Arrays.binarySearch(times, tick);
        if (i < 0) {
            i = Math.max(0, -i - 2);
        }
        return cells[i];
    }
}
