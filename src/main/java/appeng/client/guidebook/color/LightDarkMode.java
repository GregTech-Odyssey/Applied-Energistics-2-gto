package appeng.client.guidebook.color;

import appeng.core.AEConfig;

public enum LightDarkMode {
    LIGHT_MODE,
    DARK_MODE;

    public static LightDarkMode current() {
        var config = AEConfig.instance();
        return config != null && config.isDarkMode() ? DARK_MODE : LIGHT_MODE;
    }
}
