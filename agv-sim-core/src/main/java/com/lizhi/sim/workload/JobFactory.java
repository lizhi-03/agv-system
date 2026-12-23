package com.lizhi.sim.workload;

import com.lizhi.sim.engine.SimWorld;
import com.lizhi.sim.model.Carrier;
import com.lizhi.sim.model.ChangeoverJob;
import com.lizhi.sim.model.Location;
import com.lizhi.sim.model.Machine;
import com.lizhi.sim.model.Material;
import com.lizhi.sim.model.Transport;
import com.lizhi.sim.model.TransportSplitter;

import java.util.List;

/** 由换批计划生成作业和它的 14 次搬运。 */
public class JobFactory {

    private final SimWorld world;
    private final TransportSplitter splitter;

    public JobFactory(SimWorld world) {
        this.world = world;
        this.splitter = new TransportSplitter(world.maps());
    }

    public ChangeoverJob create(String jobId, ChangeoverPlan plan) {
        Machine machine = world.machines().get(plan.machine());
        if (machine == null) {
            throw new IllegalArgumentException("没有机台 " + plan.machine());
        }
        ChangeoverJob job = new ChangeoverJob(jobId, machine, plan.announceTime(), plan.predictedStop(),
                plan.actualStop());
        add(job, Material.BAOFU_LIAO, 3, true, List.of());
        add(job, Material.KONG_ZAIJU, 4, true, List.of());
        add(job, Material.KONG_GUAN, 3, false, List.of());
        add(job, Material.BAOFU_SHA, 4, false, job.transports(Material.KONG_ZAIJU));
        return job;
    }

    private void add(ChangeoverJob job, Material material, int count, boolean toMachine, List<Transport> before) {
        Location depot = world.depot(material);
        Location ws = job.machine().workstation();
        for (int i = 1; i <= count; i++) {
            Carrier carrier = new Carrier(job.id() + "-" + material + "-" + i, material, job.id());
            job.transports().add(new Transport(carrier, job,
                    toMachine ? splitter.split(depot, ws) : splitter.split(ws, depot), before));
        }
    }
}
