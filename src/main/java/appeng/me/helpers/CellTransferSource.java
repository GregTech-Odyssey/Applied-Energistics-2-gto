package appeng.me.helpers;

import appeng.api.networking.security.IActionHost;
import appeng.api.storage.MEStorage;

/**
 * Identifies storage cell transfers that must skip infinite mounts, including in connected subnets.
 */
public final class CellTransferSource extends MachineSource {
    /** Forwards the original source and filters infinite endpoints individually. */
    public interface ForwardingStorage extends MEStorage {
    }

    public CellTransferSource(IActionHost host) {
        super(host);
    }
}
