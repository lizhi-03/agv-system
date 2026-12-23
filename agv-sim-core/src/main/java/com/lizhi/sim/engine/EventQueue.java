package com.lizhi.sim.engine;

import java.util.Comparator;
import java.util.PriorityQueue;

/** 按（时间, 序号）出队；同一时刻的事件按入队先后处理。 */
public class EventQueue {

    /** 事件类型（开发文档 1.3）。 */
    public enum Type {
        JobAnnounced, MachineStop, UnloadDone, DwellDone, LiftTransferDone, Breakdown, Repair, PredictionUpdate,
        ChangeoverDone
    }

    public record Event(double time, long seq, Type type, String subject, Runnable handler) {
    }

    private final PriorityQueue<Event> queue = new PriorityQueue<>(
            Comparator.comparingDouble(Event::time).thenComparingLong(Event::seq));
    private long nextSeq;

    public void add(double time, Type type, String subject, Runnable handler) {
        queue.add(new Event(time, nextSeq++, type, subject, handler));
    }

    /** 下一个事件的时刻；没有事件为正无穷。 */
    public double peekTime() {
        return queue.isEmpty() ? Double.POSITIVE_INFINITY : queue.peek().time();
    }

    public Event poll() {
        return queue.poll();
    }
}
