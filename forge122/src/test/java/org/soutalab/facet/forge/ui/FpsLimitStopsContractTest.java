package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.ui.OptionEntry.ConfigTarget;
import org.soutalab.facet.forge.ui.OptionEntry.SliderOption;

import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for #6455: the frame-limit sliders must offer the common limits as
 * deliberate, reachable choices. Before the fix the framerate limit slider ran
 * 10..260 with a step of 1 over a track of at most about 118 px, so each value
 * had under half a pixel and the tester could only land in a 142-145 band.
 * These tests drive the production stops path of {@link SliderOption} and the
 * production {@link FacetVideoSettingsPages#FPS_LIMIT_STOPS} table the three
 * frame-limit sliders are built from.
 */
class FpsLimitStopsContractTest {

    private static SliderOption fpsSlider(AtomicInteger backing) {
        return new SliderOption(
                "options.framerateLimit", "facet.options.fps_limit.tooltip", ConfigTarget.VANILLA,
                EnumSet.noneOf(OptionFlag.class),
                10, 260, FacetVideoSettingsPages.FPS_LIMIT_STOPS, v -> v + " FPS",
                backing::get, backing::set);
    }

    @Test
    void tableNamesTheCommonLimits() {
        int[] stops = FacetVideoSettingsPages.FPS_LIMIT_STOPS;
        assertEquals(10, stops[0], "the table starts at the slider min");
        assertEquals(260, stops[stops.length - 1], "the table ends at the 260 Max sentinel");
        for (int i = 1; i < stops.length; i++) {
            assertTrue(stops[i] > stops[i - 1], "the table strictly increases");
        }
        for (int common : new int[]{60, 100, 120, 144, 165, 200, 240}) {
            boolean present = false;
            for (int stop : stops) {
                present |= stop == common;
            }
            assertTrue(present, "the table names the common limit " + common);
        }
    }

    @Test
    void everyStopIsReachableAndRoundTrips() {
        int[] stops = FacetVideoSettingsPages.FPS_LIMIT_STOPS;
        AtomicInteger backing = new AtomicInteger(60);
        SliderOption slider = fpsSlider(backing);
        assertArrayEquals(stops, slider.getStops());
        for (int i = 0; i < stops.length; i++) {
            float fraction = (float) i / (float) (stops.length - 1);
            slider.setFromFraction(fraction);
            assertEquals(stops[i], slider.getValue(),
                    "fraction " + fraction + " selects stop " + stops[i]);
            assertEquals(fraction, slider.getFraction(), 0.0001f,
                    "the thumb sits on the stop it selected");
        }
        slider.setFromFraction(-0.5f);
        assertEquals(stops[0], slider.getValue(), "below the track clamps to the first stop");
        slider.setFromFraction(1.5f);
        assertEquals(stops[stops.length - 1], slider.getValue(),
                "past the track clamps to the Max stop");
    }

    @Test
    void aDragSweepOnlyEverLandsOnStops() {
        int[] stops = FacetVideoSettingsPages.FPS_LIMIT_STOPS;
        AtomicInteger backing = new AtomicInteger(10);
        SliderOption slider = fpsSlider(backing);
        int previous = Integer.MIN_VALUE;
        for (int i = 0; i <= 1000; i++) {
            slider.setFromFraction(i / 1000.0f);
            int value = slider.getValue();
            boolean onTable = false;
            for (int stop : stops) {
                onTable |= stop == value;
            }
            assertTrue(onTable, "a drag only ever selects a stop, got " + value);
            assertTrue(value >= previous, "a rightward drag never moves the value down");
            previous = value;
        }
        assertEquals(260, previous, "the sweep ends at Max");
    }

    @Test
    void storedOffTableValueSnapsForDisplayWithoutCountingAsChange() {
        // The #2170 contract on the stops path: the constructor's normalization
        // is display-only until the player actually moves the slider.
        AtomicInteger near144 = new AtomicInteger(143);
        SliderOption slider = fpsSlider(near144);
        assertEquals(144, slider.getValue(), "143 displays as its nearest stop");
        assertFalse(slider.hasChanged(), "an untouched slider is not a change");
        slider.apply();
        assertEquals(143, near144.get(), "apply must not rewrite an untouched value");

        AtomicInteger tie = new AtomicInteger(132);
        SliderOption tieSlider = fpsSlider(tie);
        assertEquals(120, tieSlider.getValue(), "a tie snaps to the lower stop");
        assertFalse(tieSlider.hasChanged());
    }

    @Test
    void applyWritesTheChosenStop() {
        int[] stops = FacetVideoSettingsPages.FPS_LIMIT_STOPS;
        AtomicInteger backing = new AtomicInteger(60);
        SliderOption slider = fpsSlider(backing);
        int index120 = -1;
        for (int i = 0; i < stops.length; i++) {
            if (stops[i] == 120) {
                index120 = i;
            }
        }
        assertTrue(index120 >= 0, "120 is one of the stops");
        slider.setFromFraction((float) index120 / (float) (stops.length - 1));
        assertEquals(120, slider.getValue());
        assertTrue(slider.hasChanged());
        slider.apply();
        assertEquals(120, backing.get());
        assertFalse(slider.hasChanged());
    }

    @Test
    void invalidStopTablesAreRefused() {
        AtomicInteger backing = new AtomicInteger(60);
        assertThrows(NullPointerException.class, () -> new SliderOption(
                "test", "test", ConfigTarget.FACET, EnumSet.noneOf(OptionFlag.class),
                10, 260, (int[]) null, v -> Integer.toString(v), backing::get, backing::set));
        assertThrows(IllegalArgumentException.class, () -> new SliderOption(
                "test", "test", ConfigTarget.FACET, EnumSet.noneOf(OptionFlag.class),
                10, 260, new int[]{10}, v -> Integer.toString(v), backing::get, backing::set),
                "a table needs at least the min and the max");
        assertThrows(IllegalArgumentException.class, () -> new SliderOption(
                "test", "test", ConfigTarget.FACET, EnumSet.noneOf(OptionFlag.class),
                10, 260, new int[]{20, 260}, v -> Integer.toString(v), backing::get, backing::set),
                "a table must start at the min");
        assertThrows(IllegalArgumentException.class, () -> new SliderOption(
                "test", "test", ConfigTarget.FACET, EnumSet.noneOf(OptionFlag.class),
                10, 260, new int[]{10, 240}, v -> Integer.toString(v), backing::get, backing::set),
                "a table must end at the max");
        assertThrows(IllegalArgumentException.class, () -> new SliderOption(
                "test", "test", ConfigTarget.FACET, EnumSet.noneOf(OptionFlag.class),
                10, 260, new int[]{10, 120, 120, 260}, v -> Integer.toString(v),
                backing::get, backing::set),
                "a table must strictly increase");
    }
}
