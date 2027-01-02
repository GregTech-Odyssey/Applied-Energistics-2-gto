/*
 * This file is part of Applied Energistics 2.
 * Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved.
 *
 * Applied Energistics 2 is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Applied Energistics 2 is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Applied Energistics 2.  If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.me.service;

import java.util.Objects;
import java.util.PriorityQueue;
import java.util.concurrent.TimeUnit;

import com.google.common.base.Stopwatch;

import org.jetbrains.annotations.Nullable;

import net.minecraft.CrashReport;
import net.minecraft.ReportedException;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;

import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridServiceProvider;
import appeng.api.networking.ticking.IGridTickable;
import appeng.api.networking.ticking.ITickManager;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.networking.ticking.TickingRequest;
import appeng.me.GridNode;
import appeng.me.service.helpers.TickTracker;

public class TickManagerService implements ITickManager, IGridServiceProvider {

    public static boolean MONITORING_ENABLED = false;

    private static final int TICK_RATE_SPEED_UP_FACTOR = 2;
    private static final int TICK_RATE_SLOW_DOWN_FACTOR = 1;

    // 每次注册对应一个实例。休眠只改变调度状态，不再跨表迁移节点。
    private static final class Device extends TickTracker {
        private boolean sleeping;
        private boolean removed;

        private Device(TickingRequest request, IGridNode node, IGridTickable tickable, long currentTick) {
            super(request, node, tickable, currentTick);
            sleeping = request.isSleeping();
        }

        private long averageTime() {
            var stats = getRecordedStatistics();
            return stats == null ? 0 : (long) stats.getAverage();
        }

        private long overallTime() {
            var stats = getRecordedStatistics();
            return stats == null ? 0 : stats.getSum();
        }

        private long maximumTime() {
            var stats = getRecordedStatistics();
            return stats == null ? Long.MIN_VALUE : stats.getMax();
        }
    }

    // 活跃和休眠节点共用一个表，降低负载因子以减少未命中的探测次数。
    private final Reference2ReferenceOpenHashMap<IGridNode, Device> devices = new Reference2ReferenceOpenHashMap<>(8,
            0.4f);
    private final Reference2ReferenceOpenHashMap<Level, PriorityQueue<Device>> upcomingTicks = new Reference2ReferenceOpenHashMap<>();

    private PriorityQueue<Device> currentlyTickingQueue = null;

    private long currentTick = 0;
    private final Stopwatch stopWatch = Stopwatch.createUnstarted();
    // 只有本服务的监控路径会写入样本。关闭监控后仍需读取历史，不能直接看全局开关。
    private boolean hasRecordedTimes;
    @Nullable
    private Device currentlyTicking;

    public TickManagerService() {
    }

    @Override
    public void onServerStartTick() {
        this.currentTick++;
    }

    @Override
    public void onLevelEndTick(Level level) {
        this.tickLevelQueue(level);
    }

    @Override
    public void onServerEndTick(MinecraftServer server) {
        this.tickLevelQueue(null);
    }

    @Override
    public boolean hasLevelEndTick() {
        var size = upcomingTicks.size();
        if (size == 0) {
            return false;
        }
        if (size > 1) {
            return true;
        }
        return !upcomingTicks.containsKey(null);
    }

    private void tickLevelQueue(@Nullable Level level) {
        var queue = this.upcomingTicks.get(level);

        if (queue != null) {
            currentlyTickingQueue = queue;

            try {
                tickQueue(queue);
            } finally {
                currentlyTickingQueue = null;
            }

            if (queue.isEmpty()) {
                this.upcomingTicks.remove(level);
            }
        }
    }

    private void tickQueue(PriorityQueue<Device> queue) {
        Device tt;

        while (!queue.isEmpty()) {
            // Peek and stop once it reaches a TickTracker running at a later tick
            tt = queue.peek();
            if (tt.getNextTick() > this.currentTick) {
                break;
            }

            if (queue.poll() != tt) {
                throw new IllegalStateException();
            }
            var diff = (int) (this.currentTick - tt.getLastTick());
            currentlyTicking = tt;
            TickRateModulation mod;
            try {
                mod = this.unsafeTickingRequest(tt, diff);
            } finally {
                currentlyTicking = null;
            }

            // 回调中节点可能离网再入网。旧回调不能让新注册休眠，也不能重新入队。
            if (tt.removed) {
                continue;
            }

            tt.setLastTick(this.currentTick);

            var newRate = switch (mod) {
                case URGENT -> tt.getRequest().minTickRate();
                case FASTER -> tt.getCurrentRate() - TICK_RATE_SPEED_UP_FACTOR;
                case IDLE, SLEEP -> tt.getRequest().maxTickRate();
                case SLOWER -> tt.getCurrentRate() + TICK_RATE_SLOW_DOWN_FACTOR;
                case SAME -> tt.getCurrentRate();
            };
            // This will clamp to the min,max range
            tt.setCurrentRate(newRate);

            // poll 已经移除了当前设备，休眠时无需再查队列。
            if (mod == TickRateModulation.SLEEP) {
                tt.sleeping = true;
            } else {
                queue.add(tt);
            }
        }
    }

    @Override
    public void removeNode(IGridNode gridNode) {
        var tt = devices.remove(gridNode);
        if (tt == null) {
            return;
        }
        tt.removed = true;
        if (!tt.sleeping && currentlyTicking != tt) {
            removeFromQueue(gridNode, tt);
        }
    }

    @Override
    public void addNode(IGridNode gridNode, @Nullable CompoundTag savedData) {
        var tickable = gridNode.getService(IGridTickable.class);
        if (tickable != null) {
            var request = Objects.requireNonNull(tickable.getTickingRequest(gridNode));
            var tt = new Device(request, gridNode, tickable, currentTick);
            devices.put(gridNode, tt);
            if (!tt.sleeping) {
                addToQueue(gridNode, tt);
            }
        }
    }

    @Nullable
    private Device getSchedulableDevice(IGridNode node) {
        // 只阻止当前回调重复调度自身。同一节点重新入网后，新注册的设备可以立即唤醒。
        var device = devices.get(Objects.requireNonNull(node));
        return device == currentlyTicking ? null : device;
    }

    @Override
    public boolean alertDevice(IGridNode node) {
        var tt = getSchedulableDevice(node);
        if (tt == null) {
            return false;
        }
        if (!tt.getRequest().canBeAlerted()) {
            throw new IllegalArgumentException("Trying to alert a node that isn't alertable");
        }

        if (!tt.sleeping) {
            // An earlier alert already scheduled this device for the earliest possible tick.
            if (tt.getCurrentRate() == 1) {
                return true;
            }
            removeFromQueue(node, tt);
        }
        tt.setTickOnNextTick();
        tt.sleeping = false;
        addToQueue(node, tt);
        return true;
    }

    @Override
    public boolean sleepDevice(IGridNode node) {
        var tt = getSchedulableDevice(node);
        if (tt == null || tt.sleeping) {
            return false;
        }
        removeFromQueue(node, tt);
        tt.setCurrentRate(tt.getRequest().maxTickRate());
        tt.sleeping = true;
        return true;
    }

    @Override
    public boolean wakeDevice(IGridNode node) {
        var tt = getSchedulableDevice(node);
        if (tt == null || !tt.sleeping) {
            return false;
        }
        tt.sleeping = false;
        addToQueue(node, tt);
        return true;
    }

    /**
     * Reports the average time for a gridnode
     * <p>
     * There is no overflow handling for the internal counter.
     *
     * @return average time spent ticking this node in nanoseconds, or 0 for an unknown node
     */
    public long getAverageTime(IGridNode node) {
        if (!hasRecordedTimes) {
            return 0;
        }
        var tt = devices.get(node);
        return tt == null ? 0 : tt.averageTime();
    }

    /**
     * Gets the overall time spent ticking this grid node in nanoseconds.
     *
     * @return 0 if the node isn't ticking or doesn't belong to this grid.
     */
    public long getOverallTime(IGridNode node) {
        if (!hasRecordedTimes) {
            return 0;
        }
        var tt = devices.get(node);
        return tt == null ? 0 : tt.overallTime();
    }

    /**
     * The maximum time a {@link GridNode} across its existence.
     *
     * @param node
     * @return maximum time or 0 for an unknown node
     */
    public long getMaximumTime(IGridNode node) {
        var tt = devices.get(node);
        return tt == null ? 0 : tt.maximumTime();
    }

    private void addToQueue(IGridNode node, Device tt) {
        this.upcomingTicks.computeIfAbsent(node.getLevel(), (key) -> new PriorityQueue<>()).add(tt);
    }

    private void removeFromQueue(IGridNode node, Device tt) {
        var level = node.getLevel();
        var queue = upcomingTicks.get(level);
        if (queue == null) {
            return;
        }
        queue.remove(tt);

        // Make sure we don't cleanup a queue we are iterating over,
        // as something might be added to it later even if it's empty now.
        if (currentlyTickingQueue != queue && queue.isEmpty()) {
            this.upcomingTicks.remove(level);
        }
    }

    /**
     * Helper method to handle exceptions and report them without polluting the queue loop.
     * <p>
     * Also tracks time statistics.
     */
    private TickRateModulation unsafeTickingRequest(TickTracker tt, int diff) {
        try {
            // Shortcut to immediately return when monitoring is disabled.
            if (!MONITORING_ENABLED) {
                return tt.getGridTickable().tickingRequest(tt.getNode(), diff);
            }

            stopWatch.reset().start();

            var mod = tt.getGridTickable().tickingRequest(tt.getNode(), diff);

            stopWatch.stop();
            var elapsedTime = stopWatch.elapsed(TimeUnit.NANOSECONDS);
            tt.getStatistics().accept(elapsedTime);
            hasRecordedTimes = true;

            return mod;
        } catch (Throwable t) {
            var report = CrashReport.forThrowable(t, "Ticking GridNode");
            var category = report
                    .addCategory(tt.getGridTickable().getClass().getSimpleName() + " being ticked.");
            tt.addEntityCrashInfo(category);
            throw new ReportedException(report);
        }
    }

    /**
     * This method is slow and only for debugging purposes.
     */
    public NodeStatus getStatus(IGridNode node) {
        var tt = devices.get(node);
        var awake = tt != null && !tt.sleeping;
        var queue = upcomingTicks.get(node.getLevel());
        boolean queued = awake && queue != null && queue.contains(tt);
        return new NodeStatus(
                tt != null && tt.getRequest().canBeAlerted(),
                tt != null && tt.sleeping,
                awake,
                queued,
                tt != null ? tt.getCurrentRate() : 0,
                currentTick - (tt != null ? tt.getLastTick() : 0));
    }

    public record NodeStatus(
            boolean alertable,
            boolean sleeping,
            boolean awake,
            boolean queued,
            int currentRate,
            long lastTick) {
    }

}
