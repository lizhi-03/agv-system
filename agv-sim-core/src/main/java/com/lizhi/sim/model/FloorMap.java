package com.lizhi.sim.model;

import java.util.List;
import java.util.Map;

/** 楼层栅格图，由 data/maps/*.json 读入。格号 = y * width + x。 */
public class FloorMap {

    /** 互斥窄通道，边界含端点。 */
    public record Passage(String id, int x0, int x1, int y0, int y1) {
    }

    private final String id;
    private final int width;
    private final int height;
    private final boolean[] blocked;
    private final Map<String, Integer> workstations;
    private final Map<Material, Integer> depots;
    private final int liftDoor;
    private final int handover;
    private final List<Integer> parkingCells;
    private final List<Passage> passages;
    /** 每格所属窄通道的下标，-1 表示不在窄通道里。 */
    private final int[] passageOf;

    public FloorMap(String id, int width, int height, boolean[] blocked, Map<String, Integer> workstations,
                    Map<Material, Integer> depots, int liftDoor, int handover, List<Integer> parkingCells,
                    List<Passage> passages) {
        this.id = id;
        this.width = width;
        this.height = height;
        this.blocked = blocked;
        this.workstations = workstations;
        this.depots = depots;
        this.liftDoor = liftDoor;
        this.handover = handover;
        this.parkingCells = parkingCells;
        this.passages = passages;
        this.passageOf = new int[width * height];
        java.util.Arrays.fill(passageOf, -1);
        for (int k = 0; k < passages.size(); k++) {
            Passage p = passages.get(k);
            for (int y = p.y0; y <= p.y1; y++) {
                for (int x = p.x0; x <= p.x1; x++) {
                    passageOf[cell(x, y)] = k;
                }
            }
        }
    }

    public String id() { return id; }

    public String workshop() { return id.substring(0, id.indexOf('-')); }

    public int floor() { return id.endsWith("1F") ? 1 : 2; }

    public int width() { return width; }

    public int height() { return height; }

    public int size() { return width * height; }

    public int cell(int x, int y) { return y * width + x; }

    public boolean blocked(int cell) { return blocked[cell]; }

    /** 机台工位，编号（W1、W2…）→ 格号。没有包覆机的楼层为空。 */
    public Map<String, Integer> workstations() { return workstations; }

    /** 一楼取送点，物料 → 格号。只有 HZ1-1F、HZ2-1F 有。 */
    public Map<Material, Integer> depots() { return depots; }

    public int liftDoor() { return liftDoor; }

    /** 二楼天轨接驳点；一楼为 -1。 */
    public int handover() { return handover; }

    public List<Integer> parkingCells() { return parkingCells; }

    public List<Passage> passages() { return passages; }

    public int passageOf(int cell) { return passageOf[cell]; }
}
