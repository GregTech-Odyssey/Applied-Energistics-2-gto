package appeng.api.config;

public enum InscriberInputCapacity {
    ONE(1),
    FOUR(4),
    MAX(64);

    private final int stackSize;

    InscriberInputCapacity(int stackSize) {
        this.stackSize = stackSize;
    }

    public int getStackSize() {
        return stackSize;
    }

    public static InscriberInputCapacity fromLegacyYesNo(YesNo value) {
        return value == YesNo.YES ? MAX : FOUR;
    }
}
