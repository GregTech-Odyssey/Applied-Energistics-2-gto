package com.almostreliable.merequester.requester.abstraction;

import javax.annotation.Nullable;

import com.almostreliable.merequester.requester.RequesterBlockEntity;
import com.almostreliable.merequester.requester.Requests;
import com.almostreliable.merequester.requester.Requests.Request;

import net.minecraft.network.chat.Component;

/**
 * Simplified representation of a {@link Request} and its parent {@link RequesterBlockEntity} for synchronization in
 * menus.
 */
public final class RequestTracker {

    private final long id;
    private final long sortBy;
    private final String name;
    private final RequesterBlockEntity requester;
    @Nullable
    private final Component customName;
    // 每个菜单独立记录进度，多个玩家同时查看时互不消费对方的更新。
    long syncedRevision;

    RequestTracker(RequesterBlockEntity requester, long id) {
        this.id = id;
        this.sortBy = requester.getSortValue();
        this.name = requester.getTerminalName().getString();
        this.requester = requester;
        this.customName = requester.getCustomName();
    }

    public long getId() {
        return id;
    }

    long getSortBy() {
        return sortBy;
    }

    public String getName() {
        return name;
    }

    public Requests getServer() {
        return requester.getRequests();
    }

    public RequesterBlockEntity getRequester() {
        return requester;
    }

    public boolean nameChanged() {
        return customName != requester.getCustomName();
    }
}
