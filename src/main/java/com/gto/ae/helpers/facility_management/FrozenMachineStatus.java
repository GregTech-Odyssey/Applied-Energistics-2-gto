package com.gto.ae.helpers.facility_management;

import java.util.Objects;
import java.util.function.Consumer;

import com.google.common.collect.ImmutableSet;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import net.minecraft.world.entity.player.Player;

import it.unimi.dsi.fastutil.objects.Reference2LongMap;

import appeng.api.implementations.blockentities.PatternContainerGroup;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.stacks.AEKey;

import com.gto.ae.api.util.DirectionalGlobalPos;

/// A snapshot of a machine's status at the time of packet creation.
/// This is immutable and can be safely shared across threads and used as a key in maps. It can be created from a live machine status
public final class FrozenMachineStatus implements IStatusTracked {
    private WorkingStatus status;
    private int relatedJobsCount;
    private ThroughputCounter throughputCounter;
    private long lastRefreshTime;
    private PatternContainerGroup terminalGroup;
    private final int facilityUid;
    @NotNull
    private final DirectionalGlobalPos directionalGlobalPos;
    private Reference2LongMap<AEKey> machineConfiguration;

    @Nullable
    private Consumer<Player> openGuiAction;

    public FrozenMachineStatus(@NotNull DirectionalGlobalPos directionalGlobalPos, WorkingStatus value, int jobCount,
            ThroughputCounter entries,
            PatternContainerGroup group, int facilityUid, Reference2LongMap<AEKey> machineConfiguration) {
        this.status = value;
        this.relatedJobsCount = jobCount;
        this.throughputCounter = entries;
        this.lastRefreshTime = entries.getLastRefreshTime();
        this.facilityUid = facilityUid;
        this.terminalGroup = group;
        this.directionalGlobalPos = directionalGlobalPos;
        if (machineConfiguration == null || machineConfiguration.isEmpty()) {
            this.machineConfiguration = appeng.api.stacks.AEKeyLongMap.EMPTY;
        } else if (machineConfiguration instanceof appeng.api.stacks.AEKeyLongMap<?> aeMap) {
            this.machineConfiguration = ((appeng.api.stacks.AEKeyLongMap<AEKey>) aeMap).clone();
        } else {
            var copy = new appeng.api.stacks.AEKeyLongMap<AEKey>(machineConfiguration.size());
            copy.putAll(machineConfiguration);
            this.machineConfiguration = copy;
        }
    }

    /// used by client to update the status of an existing machine.
    /// Returns true if the terminal group has changed, which requires refreshing the search name and re-sorting the
    /// machine in the gui
    public boolean clientUpdate(FrozenMachineStatus other) {
        this.status = other.status;
        this.relatedJobsCount = other.relatedJobsCount;
        this.throughputCounter = other.throughputCounter;
        this.lastRefreshTime = other.lastRefreshTime;
        this.machineConfiguration = other.machineConfiguration;
        if (!Objects.equals(this.terminalGroup, other.terminalGroup)) {
            this.terminalGroup = other.terminalGroup;
            return true;
        }
        return false;
    }

    @Override
    public Reference2LongMap<AEKey> getConfiguredSetting() {
        return machineConfiguration;
    }

    public boolean serverEquals(IStatusTracked other) {
        if (this.status != other.getStatus()
                || this.relatedJobsCount != other.getRequestedJobs().size()
                || other.getThroughputCounter().getLastRefreshTime() != this.lastRefreshTime
                || !Objects.equals(this.terminalGroup, other.getTerminalGroup())) {
            return false;
        }
        var otherConfig = other.getConfiguredSetting();
        var thisConfig = this.getConfiguredSetting();
        if (otherConfig.size() != thisConfig.size()) {
            return false;
        }
        for (var entry : thisConfig.reference2LongEntrySet()) {
            var key = entry.getKey();
            if (!otherConfig.containsKey(key) || otherConfig.getLong(key) != entry.getLongValue()) {
                return false;
            }
        }
        return true;
    }

    @Override
    public ImmutableSet<ICraftingLink> getRequestedJobs() {
        return ImmutableSet.of();
    }

    @Override
    public @NotNull WorkingStatus getStatus() {
        return status;
    }

    @Override
    public void openGui(Player player) {
        if (openGuiAction != null) {
            openGuiAction.accept(player);
        }
    }

    @Override
    public @NotNull ThroughputCounter getThroughputCounter() {
        return throughputCounter;
    }

    @Override
    public PatternContainerGroup getTerminalGroup() {
        return terminalGroup;
    }

    public String getSearchName() {
        return terminalGroup.name().getString();
    }

    @Override
    public int getFacilityUid() {
        return facilityUid;
    }

    @Override
    @NotNull
    public DirectionalGlobalPos getFacilityPosition() {
        return directionalGlobalPos;
    }

    public int getJobCount() {
        return relatedJobsCount;
    }

    public void setOpenGuiAction(@Nullable Consumer<Player> openGuiAction) {
        this.openGuiAction = openGuiAction;
    }
}
