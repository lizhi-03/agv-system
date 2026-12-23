package com.lizhi.sim.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 一次换批，共 14 次搬运：包覆料送达 3、空包覆管回收 3、空载具车送达 4、包覆纱回收 4。
 *
 * <p>开机条件：3 车包覆料上机、4 车空载具车到位、落纱完成；回收类搬运不阻塞开机。
 * 落纱（含卸空管）从停机时刻起算，历时 doffTime。包覆料可以提前送到，等空管卸完再上机。
 * 包覆纱要装上空载具车才能运走，所以 4 车空载具车都到位后才释放回收。
 */
public class ChangeoverJob {

    private final String id;
    private final Machine machine;
    private final double announceTime;
    private double predictedStop;
    private final double actualStop;
    private final List<Transport> transports = new ArrayList<>();
    private boolean stopped;
    private boolean doffed;
    private boolean yarnReleased;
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

    /** 华智滚动更新预计停机时刻；实际停机时刻不变。 */
    public void setPredictedStop(double t) { predictedStop = t; }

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

    /** 落纱完成，空包覆管也已卸下。 */
    public void markDoffed() { doffed = true; }

    /** 包覆纱可以运走：落纱完成且 4 车空载具车到位；只返回一次 true。 */
    public boolean tryReleaseYarn() {
        if (yarnReleased || !doffed || !allDelivered(Material.KONG_ZAIJU)) {
            return false;
        }
        yarnReleased = true;
        return true;
    }

    /** 开机条件首次满足时记下时刻并返回 true。 */
    public boolean tryReady(double now) {
        if (isReady() || !doffed || !allDelivered(Material.BAOFU_LIAO) || !allDelivered(Material.KONG_ZAIJU)) {
            return false;
        }
        readyTime = now;
        return true;
    }

    public boolean isReady() { return !Double.isNaN(readyTime); }

    /** 停机等待 D_j = max(0, 开机条件满足时刻 − s_j)。 */
    public double downtime() { return Math.max(0, readyTime - actualStop); }

    /** 按时到位：3 车包覆料和 4 车空载具车全部在实际停机时刻或之前（≤ s_j）送到，与 doffTime 无关。 */
    public boolean deliveredOnTime() {
        return transports.stream()
                .filter(t -> t.material() == Material.BAOFU_LIAO || t.material() == Material.KONG_ZAIJU)
                .allMatch(t -> t.isDelivered() && t.delivered() <= actualStop);
    }
}
