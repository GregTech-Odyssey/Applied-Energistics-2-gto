package appeng.me.helpers;

import appeng.api.networking.security.IActionHost;

/**
 * Identifies storage cell transfers that must skip infinite mounts, including in connected subnets.
 */
public final class CellTransferSource extends MachineSource {
    public CellTransferSource(IActionHost host) {
        super(host);
    }
}
