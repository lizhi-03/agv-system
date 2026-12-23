package com.lizhi.sim.model;

import java.util.List;

/** 一次载具车搬运，按段接力。 */
public class Transport {

    private final Carrier carrier;
    private final ChangeoverJob job;
    private final List<Segment> segments;
    private final List<Transport> predecessors;
    private int current;
    private double release = Double.NaN;
    private double delivered = Double.NaN;

    /** @param job 所属换批作业；单独构造的搬运可为 null */
    public Transport(Carrier carrier, ChangeoverJob job, List<Segment> segments, List<Transport> predecessors) {
        this.carrier = carrier;
        this.job = job;
        this.segments = List.copyOf(segments);
        this.predecessors = List.copyOf(predecessors);
    }

    public String id() { return carrier.id(); }

    public Carrier carrier() { return carrier; }

    public Material material() { return carrier.material(); }

    public ChangeoverJob job() { return job; }

    public List<Segment> segments() { return segments; }

    /** 必须先送达的搬运。 */
    public List<Transport> predecessors() { return predecessors; }

    public Segment segment() { return segments.get(current); }

    public boolean isLastSegment() { return current == segments.size() - 1; }

    public void advance() { current++; }

    /** 当前段的终点仍在去天轨的路上（包括同车间上楼）。 */
    public boolean headsOutbound() {
        for (int i = current; i < segments.size(); i++) {
            Segment s = segments.get(i);
            if (s.type() == Segment.Type.RAIL) {
                return i > current;
            }
            if (s.type() == Segment.Type.LIFT) {
                return s.to().floor() == 2;
            }
        }
        return false;
    }

    public double release() { return release; }

    public void setRelease(double t) { release = t; }

    public double delivered() { return delivered; }

    public void setDelivered(double t) { delivered = t; }

    public boolean isDelivered() { return !Double.isNaN(delivered); }
}
