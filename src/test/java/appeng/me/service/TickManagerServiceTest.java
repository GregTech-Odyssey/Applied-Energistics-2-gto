package appeng.me.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;

import appeng.api.networking.IGridNode;
import appeng.api.networking.ticking.IGridTickable;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.networking.ticking.TickingRequest;

class TickManagerServiceTest {
    private final TickManagerService service = new TickManagerService();
    private final IGridNode node = mock(IGridNode.class);
    private final IGridTickable tickable = mock(IGridTickable.class);

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private void add(TickingRequest request) {
        when(node.getService(IGridTickable.class)).thenReturn(tickable);
        when(tickable.getTickingRequest(node)).thenReturn(request);
        service.addNode(node, null);
    }

    private void tick() {
        service.onServerStartTick();
        service.onServerEndTick(null);
    }

    @ParameterizedTest
    @EnumSource(TickRateModulation.class)
    void oldCallbackCannotRescheduleOrSleepAReplacement(TickRateModulation result) {
        add(new TickingRequest(1, 1, false, true));
        when(tickable.tickingRequest(node, 1)).thenAnswer(invocation -> {
            service.removeNode(node);
            service.addNode(node, null);
            return result;
        }).thenReturn(TickRateModulation.SAME);

        tick();
        var status = service.getStatus(node);
        assertTrue(status.awake());
        assertTrue(status.queued());
        tick();
        verify(tickable, times(2)).tickingRequest(eq(node), anyInt());

        service.removeNode(node);
        tick();
        verify(tickable, times(2)).tickingRequest(eq(node), anyInt());
    }

    @Test
    void wakingKeepsRateAndAlertingRunsOnceEvenWhenRepeated() {
        add(new TickingRequest(2, 5, true, true, 3));
        when(tickable.tickingRequest(eq(node), anyInt())).thenReturn(TickRateModulation.SLEEP);

        assertTrue(service.wakeDevice(node));
        assertFalse(service.wakeDevice(node));
        tick();
        tick();
        verify(tickable, never()).tickingRequest(eq(node), anyInt());
        tick();
        verify(tickable).tickingRequest(node, 3);
        assertEquals(new TickManagerService.NodeStatus(true, true, false, false, 5, 0), service.getStatus(node));

        assertTrue(service.alertDevice(node));
        assertTrue(service.alertDevice(node));
        tick();
        tick();
        verify(tickable).tickingRequest(node, 1);
        verify(tickable, times(2)).tickingRequest(eq(node), anyInt());
        assertTrue(service.getStatus(node).sleeping());
    }

    @Test
    void repeatedPeerAlertsRunOnceInTheCurrentTickWithoutRequeuing() {
        add(new TickingRequest(1, 1, false, true));
        var peer = mock(IGridNode.class);
        when(peer.getService(IGridTickable.class)).thenReturn(tickable);
        when(tickable.getTickingRequest(peer)).thenReturn(new TickingRequest(5, 10, false, true));
        service.addNode(peer, null);
        when(tickable.tickingRequest(node, 1)).thenAnswer(invocation -> {
            assertTrue(service.alertDevice(peer));
            clearInvocations(peer);
            assertTrue(service.alertDevice(peer));
            verify(peer, never()).getLevel();
            return TickRateModulation.SLEEP;
        });
        when(tickable.tickingRequest(peer, 1)).thenReturn(TickRateModulation.SLEEP);

        tick();
        verify(tickable).tickingRequest(peer, 1);
        assertTrue(service.getStatus(peer).sleeping());
        assertFalse(service.getStatus(peer).queued());
    }

    @Test
    void callbackCanRemoveItselfButCannotOverrideItsOwnResult() {
        add(new TickingRequest(1, 1, false, true));
        when(tickable.tickingRequest(node, 1)).thenAnswer(invocation -> {
            assertFalse(service.sleepDevice(node));
            assertFalse(service.wakeDevice(node));
            assertFalse(service.alertDevice(node));
            service.removeNode(node);
            return TickRateModulation.SAME;
        });
        tick();
        tick();
        verify(tickable).tickingRequest(eq(node), anyInt());
        assertFalse(service.wakeDevice(node));
        assertFalse(service.sleepDevice(node));
        assertFalse(service.alertDevice(node));
        assertFalse(service.getStatus(node).queued());
    }

    @Test
    void tracksLevelUntilItsLastDeviceSleepsOrLeaves() {
        var level = mock(ServerLevel.class);
        when(node.getLevel()).thenReturn(level);
        add(new TickingRequest(1, 1, false, false));
        when(tickable.tickingRequest(node, 1)).thenReturn(TickRateModulation.SLEEP);
        assertTrue(service.hasLevelEndTick());
        assertThrows(IllegalArgumentException.class, () -> service.alertDevice(node));
        assertTrue(service.sleepDevice(node));
        assertFalse(service.sleepDevice(node));
        assertFalse(service.hasLevelEndTick());
        assertThrows(IllegalArgumentException.class, () -> service.alertDevice(node));
        assertTrue(service.wakeDevice(node));
        tick();
        verify(tickable, never()).tickingRequest(eq(node), anyInt());
        service.onLevelEndTick(level);
        assertFalse(service.hasLevelEndTick());
        assertTrue(service.wakeDevice(node));
        service.removeNode(node);
        assertFalse(service.hasLevelEndTick());
        assertFalse(service.alertDevice(node));
        assertFalse(service.getStatus(node).awake());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void sleepingReplacementCanBeScheduledBeforeOldCallbackReturns(boolean alert) {
        add(new TickingRequest(1, 1, false, true));
        when(tickable.getTickingRequest(node)).thenReturn(new TickingRequest(1, 1, true, true));
        when(tickable.tickingRequest(node, 1)).thenAnswer(invocation -> {
            service.removeNode(node);
            service.addNode(node, null);
            assertTrue(alert ? service.alertDevice(node) : service.wakeDevice(node));
            assertFalse(service.wakeDevice(node));
            return TickRateModulation.SLEEP;
        }).thenReturn(TickRateModulation.SLEEP);

        tick();
        assertTrue(service.getStatus(node).queued());
        tick();
        tick();
        verify(tickable, times(2)).tickingRequest(eq(node), anyInt());
        assertFalse(service.getStatus(node).queued());
    }

    @Test
    void callbackCanCancelItsReplacementBeforeTheNextTick() {
        add(new TickingRequest(1, 1, false, true));
        when(tickable.tickingRequest(node, 1)).thenAnswer(invocation -> {
            service.removeNode(node);
            service.addNode(node, null);
            assertTrue(service.alertDevice(node));
            service.removeNode(node);
            return TickRateModulation.URGENT;
        });
        tick();
        tick();
        verify(tickable).tickingRequest(eq(node), anyInt());
        assertFalse(service.getStatus(node).awake());
    }

    @Test
    void alertDuringAnotherCallbackCannotTickAnAlreadyProcessedNodeTwice() {
        var peer = mock(IGridNode.class);
        var peerTickable = mock(IGridTickable.class);
        add(new TickingRequest(1, 5, false, true, 1));
        when(tickable.tickingRequest(eq(node), anyInt())).thenReturn(TickRateModulation.IDLE);
        when(peer.getService(IGridTickable.class)).thenReturn(peerTickable);
        when(peerTickable.getTickingRequest(peer)).thenReturn(new TickingRequest(1, 1, false, true));
        when(peerTickable.tickingRequest(peer, 1)).thenAnswer(invocation -> {
            assertTrue(service.alertDevice(node));
            return TickRateModulation.SLEEP;
        });
        service.addNode(peer, null);

        tick();
        verify(tickable).tickingRequest(node, 1);
        verify(peerTickable).tickingRequest(peer, 1);
        tick();
        verify(tickable, times(2)).tickingRequest(node, 1);
        assertTrue(service.getStatus(peer).sleeping());
    }

    @Test
    void unsampledGridDistinguishesRegisteredNodesFromUnknownNodes() {
        add(new TickingRequest(1, 1, true, true));
        var unknown = mock(IGridNode.class);
        assertEquals(0, service.getAverageTime(unknown));
        assertEquals(0, service.getOverallTime(unknown));
        assertEquals(0, service.getMaximumTime(unknown));
        assertEquals(0, service.getAverageTime(node));
        assertEquals(0, service.getOverallTime(node));
        assertEquals(Long.MIN_VALUE, service.getMaximumTime(node));
    }

    @Test
    void monitoringRetainsSamplesThroughSleepAndResetsOnRemoval() {
        var enabled = TickManagerService.MONITORING_ENABLED;
        try {
            TickManagerService.MONITORING_ENABLED = false;
            add(new TickingRequest(1, 1, false, true));
            when(tickable.tickingRequest(node, 1)).thenReturn(TickRateModulation.SAME, TickRateModulation.SLEEP,
                    TickRateModulation.SAME);
            tick();
            assertEquals(0, service.getOverallTime(node));
            assertEquals(0, service.getAverageTime(node));
            assertEquals(Long.MIN_VALUE, service.getMaximumTime(node));

            TickManagerService.MONITORING_ENABLED = true;
            tick();
            assertTrue(service.getStatus(node).sleeping());
            long first = service.getOverallTime(node);
            assertTrue(first >= 0);
            assertEquals(first, service.getAverageTime(node));
            assertEquals(first, service.getMaximumTime(node));

            TickManagerService.MONITORING_ENABLED = false;
            assertTrue(service.wakeDevice(node));
            tick();
            assertEquals(first, service.getOverallTime(node));
            TickManagerService.MONITORING_ENABLED = true;
            tick();
            long total = service.getOverallTime(node);
            assertEquals(total / 2, service.getAverageTime(node));
            assertEquals(Math.max(first, total - first), service.getMaximumTime(node));

            service.removeNode(node);
            assertEquals(0, service.getOverallTime(node));
            assertEquals(0, service.getAverageTime(node));
            assertEquals(0, service.getMaximumTime(node));
            service.addNode(node, null);
            assertEquals(Long.MIN_VALUE, service.getMaximumTime(node));
        } finally {
            TickManagerService.MONITORING_ENABLED = enabled;
        }
    }
}
