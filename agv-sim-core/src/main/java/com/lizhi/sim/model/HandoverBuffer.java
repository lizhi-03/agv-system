package com.lizhi.sim.model;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.Set;

/** 接驳缓冲。每车间 3 个：B-HZx-1F-L、B-HZx-2F-L、B-HZx-2F-H。状态只应由 BufferRules 修改。 */
public class HandoverBuffer {

    public enum Kind { LIFT_DOOR, RAIL_HANDOVER }

    private final String id;
    private final String workshop;
    private final int floor;
    private final Kind kind;
    private final int capacity;
    private final Deque<Carrier> slots = new ArrayDeque<>();
    private final Set<String> reserved = new LinkedHashSet<>();
    private final Set<String> outbound = new LinkedHashSet<>();

    public HandoverBuffer(String id, String workshop, int floor, Kind kind, int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("缓冲容量必须 ≥ 1：" + id);
        }
        this.id = id;
        this.workshop = workshop;
        this.floor = floor;
        this.kind = kind;
        this.capacity = capacity;
    }

    public String id() { return id; }

    public String workshop() { return workshop; }

    public int floor() { return floor; }

    public Kind kind() { return kind; }

    public int capacity() { return capacity; }

    /** 已放入的载具车，按放入先后。 */
    public Deque<Carrier> slots() { return slots; }

    /** 已预留格子、还在路上的载具车编号。 */
    public Set<String> reserved() { return reserved; }

    /** 往天轨方向去（上行）的载具车编号，含已预留和已放入的。 */
    public Set<String> outbound() { return outbound; }
}
