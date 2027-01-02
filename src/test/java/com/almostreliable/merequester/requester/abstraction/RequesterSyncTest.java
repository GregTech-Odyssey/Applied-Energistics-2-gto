package com.almostreliable.merequester.requester.abstraction;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.almostreliable.merequester.network.RequesterSyncPacket;
import com.almostreliable.merequester.platform.Platform;
import com.almostreliable.merequester.requester.RequesterBlockEntity;
import com.almostreliable.merequester.requester.Requests;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.netty.buffer.Unpooled;

import net.minecraft.SharedConstants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;

class RequesterSyncTest {
    @Test
    void unchangedBroadcastSendsNothingAndBothViewersReceiveHighSlot() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        try (var platform = mockStatic(Platform.class)) {
            platform.when(Platform::getRequestLimit).thenReturn(64);
            var requests = new Requests();
            var host = mock(RequesterBlockEntity.class);
            when(host.getRequests()).thenReturn(requests);
            when(host.getTerminalName()).thenReturn(Component.literal("ME"));
            var menu = mock(AbstractRequesterMenu.class, CALLS_REAL_METHODS);
            doReturn(null).when(menu).getPlayer();
            var first = new RequestTracker(host, 1);
            var second = new RequestTracker(host, 2);
            menu.syncRequestTrackerFull(first);
            menu.syncRequestTrackerFull(second);
            platform.clearInvocations();
            menu.syncRequestTrackerPartial(first);
            menu.syncRequestTrackerPartial(second);
            platform.verifyNoInteractions();
            requests.get(63).updateState(false);
            menu.syncRequestTrackerPartial(first);
            menu.syncRequestTrackerPartial(first);
            menu.syncRequestTrackerPartial(second);
            var packets = ArgumentCaptor.forClass(RequesterSyncPacket.class);
            platform.verify(() -> Platform.sendInventoryData(isNull(), packets.capture()), times(2));
            long id = 1;
            for (var packet : packets.getAllValues()) {
                var data = new FriendlyByteBuf(Unpooled.buffer());
                try {
                    packet.encode(packet, data);
                    assertEquals(1, data.readUnsignedByte());
                    assertEquals(id++, data.readLong());
                    assertEquals("ME", data.readUtf());
                    assertEquals(0, data.readLong());
                    assertEquals(63, data.readUnsignedByte());
                    assertFalse(data.readBoolean());
                    data.readerIndex(0);
                    packet.decode(data);
                    assertFalse(data.isReadable());
                } finally {
                    data.release();
                }
            }
        }
    }
}
