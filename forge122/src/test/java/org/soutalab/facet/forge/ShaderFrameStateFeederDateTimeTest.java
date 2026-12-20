package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
    void leapYearUsesItsOwnLength() {
        ShaderFrameState state = new ShaderFrameState();
        // 2024-01-01 00:00:00: elapsed 0, remaining = 366*86400.
        ShaderFrameStateFeeder.fillDateTimeUniforms(
                state, LocalDateTime.of(2024, 1, 1, 0, 0, 0));
        assertEquals(0, state.currentYearTime.x);
        assertEquals(366 * 86400, state.currentYearTime.y);
    }
}
