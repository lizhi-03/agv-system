package com.lizhi.sim.model;

import java.util.ArrayDeque;
import java.util.Deque;

/** 天轨小车，容量 1 个载具车。 */
public class RailCar {

    /** 没有任务的车照样巡行；IDLE 只是还没开始运行时的初始状态。 */
    public enum State { IDLE, MOVING, DWELLING, BLOCKED }

    private final String id;
    private double s;
    private State state = State.IDLE;
    private Carrier load;
    private final Deque<RailStop> chain = new ArrayDeque<>();

    public RailCar(String id, double s) {
        this.id = id;
        this.s = s;
    }

    private boolean broken;
    private double doneAt = Double.NaN;

    public boolean broken() { return broken; }

    /** 故障的车停在原地，后车排队。 */
    public void setBroken(boolean broken) { this.broken = broken; }

    /** 本次停靠应结束的时刻，故障会推迟它；没有在停靠计时为 NaN。 */
    public double doneAt() { return doneAt; }

    public void setDoneAt(double t) { doneAt = t; }

    /** 接一段天轨搬运：到 from 站装，到 to 站卸。 */
    public void assign(Carrier carrier, RailStation from, RailStation to) {
        chain.addLast(new RailStop(from, RailStop.Action.LOAD, carrier));
        chain.addLast(new RailStop(to, RailStop.Action.UNLOAD, carrier));
    }

    public String id() { return id; }

    public double s() { return s; }

    public void setS(double s) { this.s = s; }

    public State state() { return state; }

    public void setState(State state) { this.state = state; }

    public Carrier load() { return load; }

    public void setLoad(Carrier load) { this.load = load; }

    /** 任务链，按停靠先后。 */
    public Deque<RailStop> chain() { return chain; }
}
