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

package appeng.client.gui.style;

public enum PaletteColor {
    DEFAULT_TEXT_COLOR,
    MUTED_TEXT_COLOR,
    SELECTION_COLOR,
    TEXTFIELD_PLACEHOLDER,
    TEXTFIELD_SELECTION,
    TEXTFIELD_ERROR,
    TEXTFIELD_TEXT,
    ERROR,
    BUTTON_TEXT(true),
    BUTTON_TEXT_HOVER(true),
    BUTTON_TEXT_DISABLED(true),
    UPGRADES_BORDER(true),
    UPGRADES_OUTER_BORDER(true),
    UPGRADES_BODY(true),
    UPGRADES_SHADOW(true),
    UPGRADES_SLOT_TOP(true),
    UPGRADES_SLOT_BG(true);

    private final boolean optional;

    PaletteColor() {
        this(false);
    }

    PaletteColor(boolean optional) {
        this.optional = optional;
    }

    public boolean isOptional() {
        return optional;
    }
}
