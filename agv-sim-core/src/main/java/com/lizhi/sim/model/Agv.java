package com.lizhi.sim.model;

/** 楼层 AGV，容量 1 个载具车。 */
public class Agv {

    private final String id;
    private final int parkingCell;
    private int cell;
    private TimedPath path;
    private Transport mission;
    private Carrier load;
    private double loadedAt = Double.NaN;
    private double unloadedAt = Double.NaN;

    public Agv(String id, int parkingCell) {
        this.id = id;
        this.parkingCell = parkingCell;
        this.cell = parkingCell;
    }

    public String id() { return id; }

    /** 自己的停靠位，别的 AGV 不从这里经过。 */
    public int parkingCell() { return parkingCell; }

    public int cell() { return cell; }

    public void setCell(int cell) { this.cell = cell; }

    /** 当前计划；没有计划为 null，停在 cell 不动。 */
    public TimedPath path() { return path; }

    public void setPath(TimedPath path) { this.path = path; }

    /** 正在执行的搬运；为 null 表示可以接任务（可能正在回停靠位的路上）。 */
    public Transport mission() { return mission; }

    public void setMission(Transport mission) { this.mission = mission; }

    /** 取货停留应结束的时刻；已取完或没有任务为 NaN。 */
    public double loadedAt() { return loadedAt; }

    public void setLoadedAt(double t) { loadedAt = t; }

    /** 送货停留应结束的时刻；没有任务为 NaN。 */
    public double unloadedAt() { return unloadedAt; }

    public void setUnloadedAt(double t) { unloadedAt = t; }

    public Carrier load() { return load; }

    public void setLoad(Carrier load) { this.load = load; }
}
