package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.ui.OptionEntry.ConfigTarget;
import org.soutalab.facet.forge.ui.OptionEntry.SliderOption;

import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A slider whose span exceeds {@code Integer.MAX_VALUE} used to overflow
 * every span difference in int arithmetic: the middle of a full-range
 * slider reported a fraction in the billions, dragging to the middle of
 * the track landed on the minimum, and the step snap answered on the
 * wrong side of zero. The span arithmetic is widened to long/double;
 * narrower ranges answer exactly as before.
 */
class SliderOptionExtremeSpanContractTest {

    private static SliderOption fullRange(AtomicInteger backing, int step) {
        return new SliderOption(
                "test.extreme", "test.tooltip", ConfigTarget.FACET,
                EnumSet.noneOf(OptionFlag.class),
                Integer.MIN_VALUE, Integer.MAX_VALUE, step,
                Integer::toString, backing::get, backing::set);
    }

    @Test
    void middleOfAFullRangeSliderIsHalfTheTrack() {
        SliderOption slider = fullRange(new AtomicInteger(0), 1);
        assertEquals(0, slider.getValue().intValue());
        assertEquals(0.5f, slider.getFraction(), 0.000001f);
    }

    @Test
    void draggingToTheMiddleOfAFullRangeSliderLandsNearZero() {
        SliderOption slider = fullRange(new AtomicInteger(Integer.MIN_VALUE), 1);
        slider.setFromFraction(0.5f);
        // min + half the span is -0.5, which rounds to 0.
        assertEquals(0, slider.getValue().intValue());
        slider.setFromFraction(1.0f);
        assertEquals(Integer.MAX_VALUE, slider.getValue().intValue());
        slider.setFromFraction(0.0f);
        assertEquals(Integer.MIN_VALUE, slider.getValue().intValue());
    }

    @Test
    void stepSnapAtTheMiddleOfAFullRangeSliderStaysOnTheRightSideOfZero() {
        // Offset of 0 from Integer.MIN_VALUE is 2147483648; snapped to a
        // step of 3 that is 2147483649, i.e. the value 1.
        SliderOption slider = fullRange(new AtomicInteger(0), 3);
        assertEquals(1, slider.getValue().intValue());
    }

    @Test
    void ordinaryRangeAnswersExactlyAsBefore() {
        AtomicInteger backing = new AtomicInteger(30);
        SliderOption slider = new SliderOption(
                "test.slider", "test.tooltip", ConfigTarget.FACET,
                EnumSet.noneOf(OptionFlag.class),
                10, 260, 10, Integer::toString, backing::get, backing::set);
        assertEquals(30, slider.getValue().intValue());
        assertEquals(20.0f / 250.0f, slider.getFraction(), 0.0f);
        slider.setFromFraction(0.5f);
        assertEquals(140, slider.getValue().intValue());
    }
}
