package com.lizhi.sim.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 一次换批，共 14 次搬运：包覆料送达 3、空包覆管回收 3、空载具车送达 4、包覆纱回收 4。
 *
 * <p>先后关系：先卸空管再上料，先上空载具车再落纱。
 * 开机条件：3 车包覆料上机、4 车空载具车到位、落纱完成；回收类搬运不阻塞开机。
 */
public class ChangeoverJob {

    private final String id;
    private final Machine machine;
    private final double announceTime;
    private final double predictedStop;
    private final double actualStop;
    private final List<Transport> transports = new ArrayList<>();
    private boolean stopped;
    private boolean unloaded;
    private boolean doffStarted;
    private boolean doffed;
    private double readyTime = Double.NaN;

    public ChangeoverJob(String id, Machine machine, double announceTime, double predictedStop, double actualStop) {
        this.id = id;
        this.machine = machine;
        this.announceTime = announceTime;
        this.predictedStop = predictedStop;
        this.actualStop = actualStop;
    }

    public String id() { return id; }

    public Machine machine() { return machine; }

    public double announceTime() { return announceTime; }

    public double predictedStop() { return predictedStop; }

    public double actualStop() { return actualStop; }

    public List<Transport> transports() { return transports; }

    public List<Transport> transports(Material material) {
        return transports.stream().filter(t -> t.material() == material).toList();
    }

    public boolean allDelivered(Material material) {
        return transports.stream().filter(t -> t.material() == material).allMatch(Transport::isDelivered);
    }

    public void markStopped() { stopped = true; }

    public boolean isStopped() { return stopped; }

    /** 空包覆管已从机台卸下。 */
    public void markUnloaded() { unloaded = true; }

    /** 机台已停且 4 车空载具车到位，才能开始落纱；只返回一次 true。 */
    public boolean tryStartDoffing() {
        if (doffStarted || !stopped || !allDelivered(Material.KONG_ZAIJU)) {
            return false;
        }
        doffStarted = true;
        return true;
    }

    public void markDoffed() { doffed = true; }

    /** 开机条件首次满足时记下时刻并返回 true。包覆料可以提前送到，但要等空管卸完才能上机。 */
    public boolean tryReady(double now) {
        if (isReady() || !unloaded || !doffed || !allDelivered(Material.BAOFU_LIAO)) {
            return false;
        }
        readyTime = now;
        return true;
    }

    public boolean isReady() { return !Double.isNaN(readyTime); }

    /** 停机等待 D_j = max(0, 开机条件满足时刻 − s_j)。 */
    public double downtime() { return Math.max(0, readyTime - actualStop); }

    /** 7 车送达类物料是否都在实际停机之前到位。 */
    public boolean deliveredOnTime() {
        return transports.stream()
                .filter(t -> t.material() == Material.BAOFU_LIAO || t.material() == Material.KONG_ZAIJU)
                .allMatch(t -> t.isDelivered() && t.delivered() <= actualStop);
    }
}
