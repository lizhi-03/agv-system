package com.lizhi.sim.physics;

import com.lizhi.sim.model.Carrier;
import com.lizhi.sim.model.HandoverBuffer;
import com.lizhi.sim.model.Lift;
import com.lizhi.sim.model.LiftRequest;

import java.util.List;
import java.util.SplittableRandom;

/**
 * 升降机先到先得。单次转运 τ 含装、运、卸，不计空驶；目标层缓冲满时原地等，放完才接下一趟。
 */
public class LiftService {

    private final BufferRules buffers;
    private final PhysicsEvents events;
    private final SplittableRandom random;

    public LiftService(BufferRules buffers, PhysicsEvents events, SplittableRandom random) {
        this.buffers = buffers;
        this.events = events;
        this.random = random;
    }

    /** 载具车已在起点层缓冲里之后调用。 */
    public void request(Lift lift, LiftRequest request, double now) {
        if (!buffers.contains(request.from(), request.carrier())) {
            throw new IllegalStateException("载具车 " + request.carrier().id() + " 不在 " + request.from().id());
        }
        lift.queue().addLast(request);
        startIfIdle(lift, now);
    }

    /** 处理 LiftTransferDone。 */
    public void onTransferDone(Lift lift, double now) {
        if (lift.broken() || !(now >= lift.doneAt())) {
            return; // 故障期间，或故障前排的旧事件；维修后会按推迟的时刻重排
        }
        lift.setDoneAt(Double.NaN);
        for (LiftRequest r : List.copyOf(lift.inTransit())) {
            if (buffers.tryPut(r.to(), r.carrier(), (b, c, t) -> placed(lift, c, t), now)) {
                placed(lift, r.carrier(), now);
            }
        }
    }

    /** 故障：正在进行的转运暂停，不接新请求。 */
    public void breakDown(Lift lift) {
        lift.setBroken(true);
    }

    /** 修好：剩下的转运接着做，整体推迟 outage。 */
    public void repair(Lift lift, double outage, double now) {
        lift.setBroken(false);
        if (!Double.isNaN(lift.doneAt())) {
            lift.setDoneAt(lift.doneAt() + outage);
            events.liftTransferDone(lift.doneAt(), lift);
        }
        startIfIdle(lift, now);
    }

    private void placed(Lift lift, Carrier carrier, double now) {
        lift.inTransit().removeIf(r -> r.carrier().id().equals(carrier.id()));
        startIfIdle(lift, now);
    }

    private void startIfIdle(Lift lift, double now) {
        if (lift.broken() || !lift.inTransit().isEmpty() || lift.queue().isEmpty()) {
            return;
        }
        HandoverBuffer from = lift.queue().peekFirst().from();
        HandoverBuffer to = lift.queue().peekFirst().to();
        // 只从队首连续取同起点、同终点的请求，遇到不同的就停，不跳过
        while (lift.inTransit().size() < lift.capacity() && !lift.queue().isEmpty()
                && lift.queue().peekFirst().from().id().equals(from.id())
                && lift.queue().peekFirst().to().id().equals(to.id())) {
            lift.inTransit().add(lift.queue().pollFirst());
        }
        // 先占住升降机再取货：取货会放行等待的上游，上游可能立刻发出新请求
        for (LiftRequest r : List.copyOf(lift.inTransit())) {
            if (!buffers.take(r.from(), r.carrier(), now)) {
                throw new IllegalStateException("载具车 " + r.carrier().id() + " 已不在 " + r.from().id());
            }
        }
        lift.setDoneAt(now + lift.transferTime().sampleDuration(random));
        events.liftTransferDone(lift.doneAt(), lift);
    }
}
