package com.lizhi.sim.model;

import com.lizhi.sim.config.Distribution;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** 升降机，每车间 1 部。第 4、5 章的预约表到时再加。 */
public class Lift {

    private final String id;
    private final String workshop;
    private final Distribution transferTime;
    private final int capacity;
    private final Deque<LiftRequest> queue = new ArrayDeque<>();
    private final List<LiftRequest> inTransit = new ArrayList<>();

    /**
     * @param transferTime 单次转运 τ（s），含装、运、卸，不计空驶
     * @param capacity     一趟最多带几个载具车
     */
    public Lift(String id, String workshop, Distribution transferTime, int capacity) {
        this.id = id;
        this.workshop = workshop;
        this.transferTime = transferTime;
        this.capacity = capacity;
    }

    private boolean broken;
    private double doneAt = Double.NaN;

    public String id() { return id; }

    public boolean broken() { return broken; }

    public void setBroken(boolean broken) { this.broken = broken; }

    /** 本趟转运应结束的时刻，故障会推迟它；没有在转运为 NaN。 */
    public double doneAt() { return doneAt; }

    public void setDoneAt(double t) { doneAt = t; }

    public String workshop() { return workshop; }

    public Distribution transferTime() { return transferTime; }

    public int capacity() { return capacity; }

    /** 等待中的请求，按进队先后。 */
    public Deque<LiftRequest> queue() { return queue; }

    /** 正在转运，或已到目标层但还没放下的请求；为空表示空闲。 */
    public List<LiftRequest> inTransit() { return inTransit; }
}
