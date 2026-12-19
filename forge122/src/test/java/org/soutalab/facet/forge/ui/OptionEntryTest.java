package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.ui.OptionEntry.ConfigTarget;
import org.soutalab.facet.forge.ui.OptionEntry.CycleOption;
import org.soutalab.facet.forge.ui.OptionEntry.SliderOption;
import org.soutalab.facet.forge.ui.OptionEntry.ToggleOption;

import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the three native option controls: Slider, Toggle, and Cycle,
 * including pending-change tracking, Undo (reset), Apply, and side-effect flags.
 */
class OptionEntryTest {

    @Test
    void sliderSnapsClampsAndSupportsUndoApply() {
        AtomicInteger backing = new AtomicInteger(30);
        SliderOption slider = new SliderOption(
                "test.slider", "test.tooltip", ConfigTarget.FACET,
                EnumSet.of(OptionFlag.REQUIRES_RENDERER_RELOAD),
                10, 260, 10, v -> v + " FPS",
                backing::get, backing::set);

        assertFalse(slider.hasChanged());
        assertEquals(30, slider.getValue());
        assertEquals("30 FPS", slider.getDisplayValue());

        slider.setFromFraction(0.5f); // 10 + 125 = 135 -> snaps to 140
        assertTrue(slider.hasChanged());
        assertEquals(140, slider.getValue());
        assertEquals(30, backing.get(), "backing storage must not change before apply");

        slider.reset();
        assertFalse(slider.hasChanged());
        assertEquals(30, slider.getValue());

        slider.setFromFraction(1.5f); // clamped to 260
        assertEquals(260, slider.getValue());
        slider.apply();
        assertFalse(slider.hasChanged());
        assertEquals(260, backing.get());
        assertTrue(slider.getFlags().contains(OptionFlag.REQUIRES_RENDERER_RELOAD));
    }

    @Test
    void untouchedSliderDoesNotRewriteOffStepOrOutOfRangeStoredValue() {
        // #2170: the constructor snaps the displayed value; that normalization
        // alone must not report a change or be persisted on apply.
        AtomicInteger offStep = new AtomicInteger(45);
        SliderOption fps = new SliderOption(
                "test.fps", "test.tooltip", ConfigTarget.VANILLA,
                EnumSet.noneOf(OptionFlag.class),
                10, 260, 10, v -> v + " FPS",
                offStep::get, offStep::set);
        assertEquals(50, fps.getValue(), "display value is snapped to the step");
        assertFalse(fps.hasChanged(), "an untouched slider is not a change");
        fps.apply();
        assertEquals(45, offStep.get(), "apply must not rewrite an untouched value");

        AtomicInteger outOfRange = new AtomicInteger(512);
        SliderOption logLimit = new SliderOption(
                "test.log", "test.tooltip", ConfigTarget.FACET,
                EnumSet.noneOf(OptionFlag.class),
                0, 256, 1, v -> Integer.toString(v),
                outOfRange::get, outOfRange::set);
        assertEquals(256, logLimit.getValue(), "display value is clamped to the range");
        assertFalse(logLimit.hasChanged());
        logLimit.apply();
        assertEquals(512, outOfRange.get(), "apply must not cap an untouched value");

        // Actually moving the slider is a change, and Undo returns to the
        // displayed (snapped) value without touching storage.
        fps.setFromFraction(0.5f);
        assertTrue(fps.hasChanged());
        fps.reset();
        assertFalse(fps.hasChanged());
        assertEquals(50, fps.getValue());
        assertEquals(45, offStep.get());
    }

    @Test
    void toggleTracksPendingStateAndApplies() {
        AtomicBoolean backing = new AtomicBoolean(true);
        ToggleOption toggle = new ToggleOption(
                "test.toggle", "test.tooltip", ConfigTarget.FACET,
                EnumSet.of(OptionFlag.REQUIRES_RENDERER_UPDATE),
                backing::get, backing::set);

        assertFalse(toggle.hasChanged());
        toggle.toggle();
        assertTrue(toggle.hasChanged());
        assertFalse(toggle.getValue());
        assertTrue(backing.get());

        toggle.reset();
        assertFalse(toggle.hasChanged());
        assertTrue(toggle.getValue());

        toggle.toggle();
        toggle.apply();
        assertFalse(toggle.hasChanged());
        assertFalse(backing.get());
    }

    @Test
    void enabledWhenGatesOnLiveState() {
        AtomicBoolean parent = new AtomicBoolean(false);
        AtomicBoolean backing = new AtomicBoolean(true);
        ToggleOption child = new ToggleOption(
                "test.child", "test.tooltip", ConfigTarget.FACET,
                EnumSet.noneOf(OptionFlag.class),
                backing::get, backing::set);
        child.enabledWhen(parent::get);

        assertFalse(child.isEnabled(), "child is disabled while the parent switch is off");
        parent.set(true);
        assertTrue(child.isEnabled(), "child follows the parent switch live");
        parent.set(false);
        assertFalse(child.isEnabled());
    }

    @Test
    void cycleWrapsBothDirectionsAndApplies() {
        AtomicReference<FacetConfig.LeafCullingMode> backing =
                new AtomicReference<>(FacetConfig.LeafCullingMode.SOLID);
        CycleOption<FacetConfig.LeafCullingMode> cycle = new CycleOption<>(
                "test.cycle", "test.tooltip", ConfigTarget.FACET,
                EnumSet.of(OptionFlag.REQUIRES_RENDERER_RELOAD),
                List.of(FacetConfig.LeafCullingMode.values()),
                Enum::name,
                backing::get, backing::set);

        assertFalse(cycle.hasChanged());
        cycle.cycle(1); // SOLID -> wraps to NONE
        assertEquals(FacetConfig.LeafCullingMode.NONE, cycle.getValue());
        assertTrue(cycle.hasChanged());

        cycle.cycle(-1); // NONE -> wraps back to SOLID
        assertEquals(FacetConfig.LeafCullingMode.SOLID, cycle.getValue());
        assertFalse(cycle.hasChanged());

        cycle.cycle(-1); // SOLID -> SOLID_AGGRESSIVE
        cycle.apply();
        assertEquals(FacetConfig.LeafCullingMode.SOLID_AGGRESSIVE, backing.get());
        assertFalse(cycle.hasChanged());
    }
}
