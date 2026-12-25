package appeng.api.config;

import appeng.api.stacks.AEKeyType;

/**
 * Implemented by terminals, import buses, and menus that persist or synchronize a multi-select
 * {@link KeyTypeSelection}.
 */
public interface IKeyTypeSelectionHost {
    KeyTypeSelection getKeyTypeSelection();

    void setKeyTypeSelection(KeyTypeSelection selection);

    default boolean canConfigureKeyTypeSelection() {
        return true;
    }

    default boolean supportsKeyTypeForFilter(AEKeyType<?> type) {
        return type.isStorageType();
    }
}
