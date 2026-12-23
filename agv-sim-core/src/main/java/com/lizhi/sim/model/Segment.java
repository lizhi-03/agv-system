package com.lizhi.sim.model;

/** 搬运的一段。RAIL 段的 from、to 写两个车间的接驳点 H，与前后 FLOOR 段首尾相接。 */
public record Segment(Type type, Location from, Location to) {

    public enum Type { FLOOR, LIFT, RAIL }
}
