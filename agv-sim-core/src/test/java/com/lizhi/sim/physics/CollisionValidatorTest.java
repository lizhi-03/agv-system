package com.lizhi.sim.physics;

import static org.junit.jupiter.api.Assertions.*;

import com.lizhi.sim.model.TimedPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

class CollisionValidatorTest {
    private static final String A1 = "HZ3-1F-A1", A2 = "HZ3-1F-A2";
    private int collisions;
    private final CollisionValidator validator = new CollisionValidator(() -> collisions++);

    private static TimedPath everySecond(String id, int... cells) {
        return new TimedPath(id, cells, IntStream.range(0, cells.length).toArray());
    }

    private CollisionException conflict(TimedPath a, TimedPath b) {
        CollisionException e = assertThrows(CollisionException.class, () -> validator.validate(List.of(a, b)));
        assertEquals(1, collisions);
        assertTrue(e.getMessage().contains(A1) && e.getMessage().contains(A2));
        return e;
    }

    @Test
    @DisplayName("4a 迎面撞在同一格")
    void vertex() {
        CollisionException e = conflict(everySecond(A1, 0, 1, 2, 3, 4), everySecond(A2, 4, 3, 2, 1, 0));
        assertEquals(CollisionException.Type.VERTEX, e.type());
        assertEquals(2, e.time());
        assertEquals(2, e.cellA());
    }

    @Test
    @DisplayName("4b 迎面交换位置")
    void edge() {
        CollisionException e = conflict(everySecond(A1, 0, 1, 2, 3), everySecond(A2, 3, 2, 1, 0));
        assertEquals(CollisionException.Type.EDGE, e.type());
        assertEquals(2, e.time());
        assertEquals(2, e.cellA());
        assertEquals(1, e.cellB());
    }

    @Test
    @DisplayName("4c 停着也算占用")
    void waitingOccupies() {
        CollisionException e = conflict(new TimedPath(A1, new int[]{0, 1}, new int[]{0, 3}), everySecond(A2, 2, 1, 0));
        assertEquals(CollisionException.Type.VERTEX, e.type());
        assertEquals(2, e.time());
        assertEquals(0, e.cellA());
    }

    @Test
    @DisplayName("4d 让到旁边一行就没有冲突（格号 = y * 5 + x）")
    void giveWay() {
        validator.validate(List.of(everySecond(A1, 0, 1, 2, 3, 4), everySecond(A2, 4, 9)));
        assertEquals(0, collisions);
    }

    @Test
    @DisplayName("4e 逐步检查在 t = 2 抛出")
    void stepwise() {
        int[] a = {0, 1, 2, 3, 4}, b = {4, 3, 2, 1, 0};
        Map<String, Integer> prev = new HashMap<>();
        for (int t = 0; t < 2; t++) {
            Map<String, Integer> now = Map.of(A1, a[t], A2, b[t]);
            validator.checkStep(t, now, prev);
            prev = now;
        }
        Map<String, Integer> last = prev;
        CollisionException e = assertThrows(CollisionException.class,
                () -> validator.checkStep(2, Map.of(A1, a[2], A2, b[2]), last));
        assertEquals(2, e.time());
        assertEquals(1, collisions);
    }

    @Test
    @DisplayName("补充：跟着前车走进它刚离开的格子不算冲突")
    void followingIsFine() {
        validator.validate(List.of(everySecond(A1, 1, 2, 3), everySecond(A2, 0, 1, 2)));
        assertEquals(0, collisions);
    }
}
