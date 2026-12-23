package com.lizhi.sim.physics;

/** AGV 冲突。是 IllegalStateException，另带可直接断言的字段。 */
public class CollisionException extends IllegalStateException {

    public enum Type { VERTEX, EDGE, PASSAGE }

    private final Type type;
    private final double time;
    private final String agvA;
    private final String agvB;
    private final int cellA;
    private final int cellB;

    /** 顶点冲突时 cellA = cellB；边冲突时是 A、B 交换之后各自所在的格子。 */
    public CollisionException(Type type, double time, String agvA, String agvB, int cellA, int cellB) {
        super(type + " 冲突，t=" + time + "，" + agvA + " 在格 " + cellA + "，" + agvB + " 在格 " + cellB);
        this.type = type;
        this.time = time;
        this.agvA = agvA;
        this.agvB = agvB;
        this.cellA = cellA;
        this.cellB = cellB;
    }

    public Type type() { return type; }

    /** 检出时刻；边冲突发生在上一时刻到本时刻之间。 */
    public double time() { return time; }

    public String agvA() { return agvA; }

    public String agvB() { return agvB; }

    public int cellA() { return cellA; }

    public int cellB() { return cellB; }
}
