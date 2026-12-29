package appeng.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

@Isolated
class ReadableNumberConverterTest {
    @Test
    void restoresFractionDigitsAcrossFluidAndItemAmounts() {
        var original = Locale.getDefault(Locale.Category.FORMAT);
        try {
            Locale.setDefault(Locale.Category.FORMAT, Locale.US);
            assertEquals("1.0M", ReadableNumberConverter.format(1_000_000L, 4));
            assertEquals("123", ReadableNumberConverter.format(123.9999999999, 4));
            assertEquals("1.0M", ReadableNumberConverter.format(1_000_000L, 4));
            assertEquals("1.234", ReadableNumberConverter.format(1.2345, 5));
            assertEquals("1.2M", ReadableNumberConverter.format(1_234_567L, 4));
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, original);
        }
    }

    @Test
    void followsFormatLocaleChangesOnTheSameThread() {
        var original = Locale.getDefault(Locale.Category.FORMAT);
        try {
            Locale.setDefault(Locale.Category.FORMAT, Locale.US);
            assertEquals("9.2E", ReadableNumberConverter.format(Long.MAX_VALUE, 4));
            Locale.setDefault(Locale.Category.FORMAT, Locale.GERMANY);
            assertEquals("9,2E", ReadableNumberConverter.format(Long.MAX_VALUE, 4));
            assertEquals("999K", ReadableNumberConverter.format(999_999L, 4));
            assertEquals("1,0M", ReadableNumberConverter.format(1_000_000L, 4));
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, original);
        }
    }
}
