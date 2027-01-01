/*
 * This file is part of Applied Energistics 2.
 * Copyright (c) 2021, TeamAppliedEnergistics, All rights reserved.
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

package appeng.parts.p2p;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.BlockGetter;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.util.LazyOptional;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.parts.IPartItem;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.KeyCounter;
import appeng.api.stacks.KeyVisitor;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MEStorageHost;
import appeng.api.storage.StorageAccess;
import appeng.capabilities.Capabilities;
import appeng.hooks.ticking.TickHandler;
import appeng.me.helpers.CellTransferSource;
import appeng.me.storage.NetworkStorage;
import appeng.util.Platform;

/**
 * Base class for simple capability-based p2p tunnels. Don't forget to set the 3 handlers in the constructor of the
 * child class!
 */
public abstract class CapabilityP2PTunnelPart<P extends CapabilityP2PTunnelPart<P, A>, A> extends P2PTunnelPart<P> {
    private final Capability<A> capability;
    // Prevents recursive block updates.
    private boolean inBlockUpdate = false;
    // Prevents recursive access to the adjacent capability in case P2P input/output faces touch
    private int accessDepth = 0;
    private final CapabilityGuard capabilityGuard = new CapabilityGuard();
    private final EmptyCapabilityGuard emptyCapabilityGuard = new EmptyCapabilityGuard();
    protected A inputHandler;
    protected A outputHandler;
    protected A emptyHandler;
    protected MEStorage inputStorage = new InputMEStorage();
    protected MEStorage outputStorage = new OutputMEStorage();
    private final LazyOptional<A> inputCapOptional = LazyOptional.of(() -> inputHandler);
    private final LazyOptional<A> outputCapOptional = LazyOptional.of(() -> outputHandler);
    private final LazyOptional<MEStorage> inputStorageOptional = LazyOptional.of(() -> inputStorage);
    private final LazyOptional<MEStorage> outputStorageOptional = LazyOptional.of(() -> outputStorage);

    public CapabilityP2PTunnelPart(IPartItem<?> partItem, Capability<A> capability) {
        super(partItem);
        this.capability = capability;
    }

    @Override
    protected float getPowerDrainPerTick() {
        return 2.0f;
    }

    public final <T> LazyOptional<T> getCapability(Capability<T> capabilityClass) {
        if (capabilityClass == capability) {
            return (isOutput() ? outputCapOptional : inputCapOptional).cast();
        }
        if (capabilityClass == Capabilities.STORAGE && getKeyType() != null) {
            return (isOutput() ? outputStorageOptional : inputStorageOptional).cast();
        }
        return LazyOptional.empty();
    }

    @Nullable
    protected MEStorage wrapHandler(A handler) {
        return null;
    }

    @Nullable
    protected AEKeyType<?> getKeyType() {
        return null;
    }

    private P2PTunnelPart<?>[] inputTunnels() {
        return getInputs();
    }

    private boolean forEachAdjacentKey(P2PTunnelPart<?>[] tunnels, KeyVisitor visitor) {
        var type = getKeyType();
        KeyVisitor typed = (key, amount) -> key.getType() == type && visitor.visit(key, amount);
        for (var tunnel : tunnels) {
            try (var capabilityGuard = ((P) tunnel).getAdjacentCapability()) {
                var storage = capabilityGuard.getStorage(StorageAccess.EXTRACT);
                if (storage != null && storage.forEachKey(typed)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void addAdjacentStacks(P2PTunnelPart<?>[] tunnels, KeyCounter out) {
        forEachAdjacentKey(tunnels, (key, amount) -> {
            out.add(key, amount);
            return false;
        });
    }

    /**
     * Return the capability connected to this side of this P2P connection. If this method is called again on this
     * tunnel while the returned object has not been closed, further calls to {@link CapabilityGuard#get()} will return
     * a dummy capability.
     */
    protected final CapabilityGuard getAdjacentCapability() {
        accessDepth++;
        return capabilityGuard;
    }

    /**
     * Returns the capability attached to the input side of this tunnel's P2P connection. If this method is called again
     * on this tunnel while the returned object has not been closed, further calls to {@link CapabilityGuard#get()} will
     * return a dummy capability.
     */
    protected final CapabilityGuard getInputCapability() {
        P input = getInput();
        return input == null ? emptyCapabilityGuard : input.getAdjacentCapability();
    }

    protected class CapabilityGuard implements AutoCloseable {
        /**
         * Get the capability, or a null handler if not available. Use within the scope of the enclosing AdjCapability.
         */
        public A get() {
            if (accessDepth == 0) {
                throw new IllegalStateException("get was called after closing the wrapper");
            } else if (accessDepth == 1) {
                if (isActive()) {
                    var self = getBlockEntity();
                    var level = self != null ? self.getLevel() : null;
                    var facingPos = getFacingPos();
                    if (level != null && Platform.areBlockEntitiesTicking(level, facingPos)) {
                        var te = level.getBlockEntity(facingPos);
                        if (te != null) {
                            return te.getCapability(capability, getSide().getOpposite())
                                    .orElse(emptyHandler);
                        }
                    }
                }

                return emptyHandler;
            } else {
                // This capability is already in use (as the nesting is > 1), so we return an empty handler to prevent
                // infinite recursion.
                return emptyHandler;
            }
        }

        @Nullable
        public MEStorage getStorage() {
            return getStorage(StorageAccess.FULL);
        }

        @Nullable
        public MEStorage getStorage(StorageAccess access) {
            if (accessDepth == 0) {
                throw new IllegalStateException("get was called after closing the wrapper");
            } else if (accessDepth == 1) {
                if (isActive()) {
                    var self = getBlockEntity();
                    var level = self != null ? self.getLevel() : null;
                    var facingPos = getFacingPos();
                    if (level != null && Platform.areBlockEntitiesTicking(level, facingPos)) {
                        var te = level.getBlockEntity(facingPos);
                        if (te != null) {
                            var side = getSide().getOpposite();
                            if (te instanceof MEStorageHost host) {
                                var storage = host.getMEStorage(side, access);
                                if (storage != null
                                        && !(access == StorageAccess.EXTRACT && storage instanceof NetworkStorage)) {
                                    return storage;
                                }
                            }
                            var storage = te.getCapability(Capabilities.STORAGE, side).orElse(null);
                            if (storage != null
                                    && !(access == StorageAccess.EXTRACT && storage instanceof NetworkStorage)) {
                                return storage;
                            }
                            var handler = te.getCapability(capability, side).orElse(null);
                            return handler == null ? null : wrapHandler(handler);
                        }
                    }
                }

                return null;
            } else {
                // This capability is already in use (as the nesting is > 1), so we return an empty handler to prevent
                // infinite recursion.
                return null;
            }
        }

        @Override
        public void close() {
            if (--accessDepth < 0) {
                throw new IllegalStateException("Close has been called multiple times");
            }
        }
    }

    /**
     * The position right in front of this P2P tunnel.
     */
    private BlockPos getFacingPos() {
        return getHost().getLocation().getPos().relative(getSide());
    }

    /**
     * This specialization is used when the tunnel is not connected.
     */
    protected class EmptyCapabilityGuard extends CapabilityGuard implements AutoCloseable {
        @Override
        public void close() {
        }

        @Override
        public A get() {
            return emptyHandler;
        }
    }

    // Send a block update on p2p status change, or any update on another endpoint.
    protected void sendBlockUpdate() {
        // Prevent recursive block updates.
        if (!inBlockUpdate) {
            inBlockUpdate = true;

            try {
                // getHost().notifyNeighbors() would queue a callback, but we want to do an update synchronously!
                // (otherwise we can't detect infinite recursion, it would just queue updates endlessly)
                getHost().notifyNeighborNow(getSide());
            } finally {
                inBlockUpdate = false;
            }
        }
    }

    @Override
    public void onTunnelNetworkChange() {
        // This might be invoked while the network is being unloaded and we don't want to send a block update then, so
        // we delay it until the next tick.
        TickHandler.INSTANCE.addCallable(getLevel(), () -> {
            if (getMainNode().isReady()) { // Check that the p2p tunnel is still there.
                sendBlockUpdate();
            }
        });
    }

    /**
     * Forward block updates from the attached tile's position to the other end of the tunnel. Required for TE's on the
     * other end to know that the available caps may have changed.
     */
    @Override
    public void onNeighborChanged(BlockGetter level, BlockPos pos, BlockPos neighbor) {
        // We only care about block updates on the side this tunnel is facing
        if (!getFacingPos().equals(neighbor)) {
            return;
        }

        // Prevent recursive block updates.
        if (!inBlockUpdate) {
            inBlockUpdate = true;

            try {
                if (isOutput()) {
                    P input = getInput();

                    if (input != null) {
                        input.sendBlockUpdate();
                    }
                } else {
                    for (P output : getOutputs()) {
                        output.sendBlockUpdate();
                    }
                }
            } finally {
                inBlockUpdate = false;
            }
        }
    }

    private class InputMEStorage implements CellTransferSource.ForwardingStorage {

        private int nextOutput;

        @Override
        public boolean isInfinite() {
            for (var target : CapabilityP2PTunnelPart.this.getOutputs()) {
                try (var capabilityGuard = target.getAdjacentCapability()) {
                    var storage = capabilityGuard.getStorage(StorageAccess.INSERT);
                    if (storage != null && storage.isInfinite())
                        return true;
                }
            }
            return false;
        }

        @Override
        public int operationTime() {
            var opt = 0;
            for (var target : CapabilityP2PTunnelPart.this.getOutputs()) {
                try (var capabilityGuard = target.getAdjacentCapability()) {
                    final var input = capabilityGuard.getStorage(StorageAccess.INSERT);
                    if (input == null)
                        continue;
                    opt += input.operationTime();
                }
            }
            return opt;
        }

        @Override
        public boolean supportsKeyType(AEKeyType<?> type) {
            return type == getKeyType();
        }

        @Override
        public long insert(AEKey what, long amount, Actionable mode, IActionSource source) {
            if (isOutput()) {
                return 0;
            }
            long total = 0;
            var outputs = CapabilityP2PTunnelPart.this.getOutputs();
            final int outputTunnels = outputs.size();
            if (outputTunnels == 0 || amount == 0 || what.getType() != getKeyType()) {
                return 0;
            }
            final long amountPerOutput = amount / outputTunnels;
            final int extraAmount = (int) (amount % outputTunnels);
            final int startingOutput = nextOutput % outputTunnels;
            long overflow = 0;
            for (int i = 0; i < outputTunnels; i++) {
                var target = outputs.get((startingOutput + i) % outputTunnels);
                final long toSend = amountPerOutput + (i < extraAmount ? 1 : 0) + overflow;
                if (toSend == 0) {
                    break;
                }
                try (CapabilityGuard capabilityGuard = target.getAdjacentCapability()) {
                    final var output = capabilityGuard.getStorage(StorageAccess.INSERT);
                    if (output == null || NetworkStorage.skipInfinite(output, source)) {
                        overflow = toSend;
                        continue;
                    }
                    final long received = output.insert(what, toSend, mode, source);
                    overflow = toSend - received;
                    total += received;
                }
            }
            if (mode == Actionable.MODULATE) {
                nextOutput = (startingOutput + extraAmount) % outputTunnels;
                if (total > 0) {
                    deductTransportCost(total, getKeyType());
                }
            }
            return total;
        }

        @Override
        public Component getDescription() {
            return getPartItem().asItem().getDescription();
        }
    }

    private class OutputMEStorage implements CellTransferSource.ForwardingStorage {

        @org.jetbrains.annotations.Nullable
        private AvailableStacksCache cache;

        @Override
        public boolean isInfinite() {
            for (var tunnel : inputTunnels()) {
                var target = (P) tunnel;
                try (var capabilityGuard = target.getAdjacentCapability()) {
                    var storage = capabilityGuard.getStorage(StorageAccess.EXTRACT);
                    if (storage != null && storage.isInfinite())
                        return true;
                }
            }
            return false;
        }

        @Override
        public int operationTime() {
            var opt = 0;
            for (var tunnel : inputTunnels()) {
                var target = (P) tunnel;
                try (var capabilityGuard = target.getAdjacentCapability()) {
                    final var input = capabilityGuard.getStorage();
                    if (input == null)
                        continue;
                    opt += input.operationTime();
                }
            }
            return opt;
        }

        @Override
        public boolean supportsKeyType(AEKeyType<?> type) {
            return type == getKeyType();
        }

        @Override
        public long extract(AEKey what, long amount, Actionable mode, IActionSource source) {
            if (!isOutput()) {
                return 0;
            }
            long total = 0;
            var inputs = inputTunnels();
            final int inputTunnels = inputs.length;
            if (inputTunnels == 0 || amount == 0 || what.getType() != getKeyType()) {
                return 0;
            }
            final long amountPerOutput = amount / inputTunnels;
            long overflow = amount - amountPerOutput * inputTunnels;
            for (var tunnel : inputs) {
                var target = (P) tunnel;
                try (CapabilityGuard capabilityGuard = target.getAdjacentCapability()) {
                    final var input = capabilityGuard.getStorage(StorageAccess.EXTRACT);
                    if (input == null || NetworkStorage.skipInfinite(input, source)) {
                        overflow += amountPerOutput;
                        continue;
                    }
                    final long toSend = amountPerOutput + overflow;
                    final long received = input.extract(what, toSend, mode, source);
                    overflow = toSend - received;
                    total += received;
                }
            }
            if (mode == Actionable.MODULATE && total > 0) {
                deductTransportCost(total, getKeyType());
                if (this.cache != null) {
                    this.cache.invalidateCache();
                }
            }
            return total;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            if (isOutput()) {
                addAdjacentStacks(inputTunnels(), out);
            }
        }

        @Override
        public boolean forEachKey(KeyVisitor visitor) {
            return isOutput() && forEachAdjacentKey(inputTunnels(), visitor);
        }

        @Override
        public KeyCounter getAvailableStacks() {
            var cache = this.cache;
            if (cache == null) {
                this.cache = cache = new AvailableStacksCache(this::getAvailableStacks);
            }
            return cache.getAvailableStacksCache();
        }

        @Override
        public Component getDescription() {
            return getPartItem().asItem().getDescription();
        }
    }
}
