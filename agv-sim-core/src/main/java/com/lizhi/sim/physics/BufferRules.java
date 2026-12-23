package com.lizhi.sim.physics;

import com.lizhi.sim.model.Carrier;
import com.lizhi.sim.model.HandoverBuffer;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;

/**
 * 接驳缓冲规则：满时拒绝放入，上游原地等；腾空后按先来先放行。放货动作时间按 0 处理。
 *
 * <p>可以先预留格子再出发（{@link #tryReserve}）。预留的格子不会被别的载具车占用，到达时一定放得进。
 * 上行（往天轨去）的载具车最多占 容量 − 1 格，总给下行留一格。下行只依赖下行，一路能排空，所以不会出现
 * “上行占满接驳点、小车卸不下来、要装上行货的空车又堵在后面”的互等。完整的准入约束在第 4 章做。
 *
 * <p>等待队列按缓冲编号存在本类里。Map 只按键查，不遍历，所以不影响确定性。
 */
public class BufferRules {

    /** 上游设备：之前放不进的载具车终于放进去时回调。 */
    @FunctionalInterface
    public interface Upstream {
        void onPlaced(HandoverBuffer buffer, Carrier carrier, double now);
    }

    /** 下游设备：之前没等到的载具车到货并已取出时回调。 */
    @FunctionalInterface
    public interface Downstream {
        void onTaken(HandoverBuffer buffer, Carrier carrier, double now);
    }

    /** 载具车放进或取出任一缓冲时通知，用来推进搬运。 */
    public interface Listener {
        void placed(HandoverBuffer buffer, Carrier carrier, double now);

        void taken(HandoverBuffer buffer, Carrier carrier, double now);
    }

    private record Waiter(Carrier carrier, Upstream upstream) {
    }

    private static final class State {
        final Deque<Waiter> waiters = new ArrayDeque<>();
        final Map<String, Downstream> takers = new HashMap<>();
        long putCount;
        long takenCount;
    }

    private final Map<String, State> states = new HashMap<>();
    private Listener listener = new Listener() {
        @Override
        public void placed(HandoverBuffer buffer, Carrier carrier, double now) {
        }

        @Override
        public void taken(HandoverBuffer buffer, Carrier carrier, double now) {
        }
    };

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /**
     * 给还没出发的载具车预留一格。有上游在等着放货时不再预留，先让等的放。
     *
     * @param outbound 是否上行
     */
    public boolean tryReserve(HandoverBuffer b, Carrier c, boolean outbound) {
        if (!canReserve(b, outbound)) {
            return false;
        }
        if (outbound) {
            b.outbound().add(c.id());
        }
        b.reserved().add(c.id());
        return true;
    }

    /** 现在能不能预留，只问不占。 */
    public boolean canReserve(HandoverBuffer b, boolean outbound) {
        if (outbound && b.capacity() < 2) {
            throw new IllegalStateException("上下行共用的缓冲容量至少为 2：" + b.id());
        }
        return hasRoom(b) && state(b).waiters.isEmpty()
                && (!outbound || b.outbound().size() < b.capacity() - 1);
    }

    /**
     * 放入载具车。
     *
     * @return true 表示已放进（不回调）；false 表示缓冲满，上游已进等待队列，放进时回调 onPlaced。
     *     同一载具车重复调用不会重复排队。
     */
    public boolean tryPut(HandoverBuffer b, Carrier c, Upstream upstream, double now) {
        State st = state(b);
        if (b.reserved().remove(c.id()) || (hasRoom(b) && st.waiters.isEmpty())) {
            place(b, st, c, null, now);
            return true;
        }
        for (Waiter w : st.waiters) {
            if (w.carrier.id().equals(c.id())) {
                return false;
            }
        }
        st.waiters.addLast(new Waiter(c, upstream));
        return false;
    }

    /** 先进先出取一个，腾出的格子立刻放行一个等待者。 */
    public Optional<Carrier> take(HandoverBuffer b, double now) {
        Carrier c = b.slots().pollFirst();
        if (c == null) {
            return Optional.empty();
        }
        State st = state(b);
        afterTake(b, st, c, now);
        return Optional.of(c);
    }

    /**
     * 取指定的载具车，不在缓冲里返回 false。
     * 升降机口缓冲同时放上楼和下楼的货，升降机和 AGV 要取自己那一个，不能只取最早的。
     */
    public boolean take(HandoverBuffer b, Carrier c, double now) {
        if (!removeById(b, c)) {
            return false;
        }
        afterTake(b, state(b), c, now);
        return true;
    }

    /** 取指定的载具车；还没到就登记等待，到货时取出并回调 onTaken。 */
    public boolean takeOrWait(HandoverBuffer b, Carrier c, Downstream taker, double now) {
        if (take(b, c, now)) {
            return true;
        }
        state(b).takers.put(c.id(), taker);
        return false;
    }

    public boolean contains(HandoverBuffer b, Carrier c) {
        return b.slots().stream().anyMatch(x -> x.id().equals(c.id()));
    }

    public int waitingCount(HandoverBuffer b) {
        return state(b).waiters.size();
    }

    /** 不变量：0 ≤ 数量 ≤ 容量；放进数 = 取出数 + 当前数。前提是缓冲从空开始、只经本类修改。 */
    public void checkInvariant(HandoverBuffer b) {
        State st = state(b);
        int size = b.slots().size();
        if (size > b.capacity() || st.putCount != st.takenCount + size) {
            throw new IllegalStateException("缓冲不变量被破坏 " + b.id() + "：数量 " + size + "，容量 " + b.capacity()
                    + "，放进 " + st.putCount + "，取出 " + st.takenCount);
        }
    }

    private void place(HandoverBuffer b, State st, Carrier c, Upstream upstream, double now) {
        b.slots().addLast(c);
        st.putCount++;
        if (upstream != null) {
            upstream.onPlaced(b, c, now);
        }
        listener.placed(b, c, now);
        Downstream taker = st.takers.remove(c.id());
        if (taker != null && take(b, c, now)) {
            taker.onTaken(b, c, now);
        }
    }

    private void afterTake(HandoverBuffer b, State st, Carrier c, double now) {
        st.takenCount++;
        b.outbound().remove(c.id());
        listener.taken(b, c, now);
        admit(b, st, now);
    }

    private static boolean hasRoom(HandoverBuffer b) {
        return b.slots().size() + b.reserved().size() < b.capacity();
    }

    private void admit(HandoverBuffer b, State st, double now) {
        while (!st.waiters.isEmpty() && hasRoom(b)) {
            Waiter w = st.waiters.pollFirst();
            place(b, st, w.carrier, w.upstream, now);
        }
    }

    private static boolean removeById(HandoverBuffer b, Carrier c) {
        for (Iterator<Carrier> it = b.slots().iterator(); it.hasNext(); ) {
            if (it.next().id().equals(c.id())) {
                it.remove();
                return true;
            }
        }
        return false;
    }

    private State state(HandoverBuffer b) {
        return states.computeIfAbsent(b.id(), k -> new State());
    }
}
