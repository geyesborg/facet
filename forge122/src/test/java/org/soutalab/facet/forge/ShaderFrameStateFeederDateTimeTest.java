package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Iris-exclusive wall-clock uniforms ({@code currentDate},
 * {@code currentTime}, {@code currentYearTime}) are composed from
 * LocalDateTime by {@code fillDateTimeUniforms} with the exact component
 * math Iris' IrisTimeUniforms uses: date = (year, month, day-of-month),
 * time = (hour, minute, second), yearTime = (seconds elapsed in the year,
 * seconds remaining in the year). The pure step executes here; the per-frame
 * call seat inside {@code fill} needs a live world and is covered by the
 * call's placement next to the other world feeds.
 */
class ShaderFrameStateFeederDateTimeTest {

    @Test
    void fixedTimestampMapsToTheIrisComponents() {
        ShaderFrameState state = new ShaderFrameState();
        // 2026-12-19 20:04:31 is day-of-year 353; elapsed = 352*86400 +
        // 20*3600 + 4*60 + 31 = 30485071; 2026 has 365 days so remaining =
        // 365*86400 - 30485071 = 1050929.
        ShaderFrameStateFeeder.fillDateTimeUniforms(
                state, LocalDateTime.of(2026, 12, 19, 20, 4, 31));
        assertEquals(2026, state.currentDate.x);
        assertEquals(12, state.currentDate.y);
        assertEquals(19, state.currentDate.z);
        assertEquals(20, state.currentTime.x);
        assertEquals(4, state.currentTime.y);
        assertEquals(31, state.currentTime.z);
        assertEquals(30_485_071, state.currentYearTime.x);
        assertEquals(1_050_929, state.currentYearTime.y);
    }

    @Test
    void secondGateFillsOncePerEpochSecond() {
        ShaderFrameState state = new ShaderFrameState();
        // A fixed epoch second far from any other test's: 1893456000 is
        // 2030-01-01T00:00:00Z; the composed local components depend on the
        // device zone, so the gate contract is judged by the fill flag and
        // by state stability, not by zone-specific values.
        long epochSecond = 1_893_456_000L;
        assertTrue(ShaderFrameStateFeeder.fillDateTimeUniformsIfSecondChanged(state, epochSecond));
        state.currentTime.z = -777;
        assertFalse(ShaderFrameStateFeeder.fillDateTimeUniformsIfSecondChanged(state, epochSecond));
        assertEquals(-777, state.currentTime.z);
        assertTrue(ShaderFrameStateFeeder.fillDateTimeUniformsIfSecondChanged(state, epochSecond + 1));
        assertTrue(state.currentTime.z != -777);
        assertTrue(state.currentTime.z >= 0 && state.currentTime.z < 60);
    }

    @Test
    void leapYearUsesItsOwnLength() {
        ShaderFrameState state = new ShaderFrameState();
        // 2024-01-01 00:00:00: elapsed 0, remaining = 366*86400.
        ShaderFrameStateFeeder.fillDateTimeUniforms(
                state, LocalDateTime.of(2024, 1, 1, 0, 0, 0));
        assertEquals(0, state.currentYearTime.x);
        assertEquals(366 * 86400, state.currentYearTime.y);
    }

    @Test
    void secondGateFillsAFreshStateInTheSameSecond() {
        // The gate is keyed by epoch second alone: after a pack switch the
        // new compiled pack's fresh frame state, fed inside the same
        // wall-clock second as the old pack's last frame, kept the zero
        // defaults for currentDate/currentTime/currentYearTime until the
        // second rolled over.
        long epochSecond = 1_924_992_000L;
        ShaderFrameState first = new ShaderFrameState();
        assertTrue(ShaderFrameStateFeeder.fillDateTimeUniformsIfSecondChanged(first, epochSecond));
        ShaderFrameState fresh = new ShaderFrameState();
        assertTrue(ShaderFrameStateFeeder.fillDateTimeUniformsIfSecondChanged(fresh, epochSecond),
                "a fresh state must fill even inside the gated second");
        assertEquals(first.currentDate.x, fresh.currentDate.x);
        assertEquals(first.currentDate.y, fresh.currentDate.y);
        assertEquals(first.currentDate.z, fresh.currentDate.z);
        assertEquals(first.currentTime.x, fresh.currentTime.x);
        assertEquals(first.currentTime.y, fresh.currentTime.y);
        assertEquals(first.currentTime.z, fresh.currentTime.z);
        assertEquals(first.currentYearTime.x, fresh.currentYearTime.x);
        assertEquals(first.currentYearTime.y, fresh.currentYearTime.y);
        // The same state inside the same second still gates.
        fresh.currentTime.z = -777;
        assertFalse(ShaderFrameStateFeeder.fillDateTimeUniformsIfSecondChanged(fresh, epochSecond));
        assertEquals(-777, fresh.currentTime.z);
    }

}
