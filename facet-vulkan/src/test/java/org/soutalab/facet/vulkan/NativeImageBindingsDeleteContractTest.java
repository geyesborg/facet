package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A texture deletion is one state change, however many image units name the texture: the
 * boundary flush that prepares already-accepted groups against the old tuple runs once,
 * before any unit clears, exactly as {@code NativeTextureBindings.delete} settles its table.
 */
class NativeImageBindingsDeleteContractTest {

    /** Fresh ledger + boundary, recording the bound names each flush observes. */
    private static final class Fixture {
        final NativeRasterState boundaries = new NativeRasterState();
        final NativeImageBindings bindings = new NativeImageBindings(this.boundaries);
        final List<String> flushes = new ArrayList<>();

        Fixture() {
            this.boundaries.beforeChange(() -> this.flushes.add(
                    this.bindings.texture(1) + "," + this.bindings.texture(5) + "," + this.bindings.texture(9)));
        }
    }

    @Test
    void deletingANameBoundOnSeveralUnitsFlushesOnceAgainstTheOldTuple() {
        Fixture f = new Fixture();
        f.bindings.bind(1, 91, 3, true, 4, 0x88BA, 0x881A);
        f.bindings.bind(5, 91, 0, false, 0, 0x88B8, 0x881B);
        f.bindings.bind(9, 91, 1, true, 2, 0x88BA, 0x881A);
        f.bindings.bind(3, 77, 2, false, 0, 0x88B8, 0x881B);
        f.flushes.clear();

        f.bindings.delete(91);

        assertEquals(List.of("91,91,91"), f.flushes,
                "one flush, and it must see every unit still naming the deleted texture");
        for (int unit : new int[] {1, 5, 9}) {
            assertEquals(0, f.bindings.texture(unit), "unit " + unit);
            assertEquals(0, f.bindings.level(unit), "unit " + unit);
            assertFalse(f.bindings.layered(unit), "unit " + unit);
            assertEquals(0, f.bindings.layer(unit), "unit " + unit);
            assertEquals(0, f.bindings.access(unit), "unit " + unit);
            assertEquals(0, f.bindings.format(unit), "unit " + unit);
        }
        assertEquals(77, f.bindings.texture(3), "another name's unit is untouched");
        assertEquals(2, f.bindings.level(3));
    }

    @Test
    void deletingAnUnboundOrInvalidNameFlushesNothingAndMovesNothing() {
        Fixture f = new Fixture();
        f.bindings.bind(1, 91, 3, true, 4, 0x88BA, 0x881A);
        f.flushes.clear();

        f.bindings.delete(12345);
        f.bindings.delete(0);
        f.bindings.delete(-7);

        assertEquals(List.of(), f.flushes);
        assertEquals(91, f.bindings.texture(1));
        assertEquals(3, f.bindings.level(1));
    }

    @Test
    void deletingASingleUnitNameFlushesOnceAndARepeatDeleteFlushesNothing() {
        Fixture f = new Fixture();
        f.bindings.bind(5, 91, 0, false, 0, 0x88B8, 0x881B);
        f.flushes.clear();

        f.bindings.delete(91);
        assertEquals(1, f.flushes.size());
        assertEquals(0, f.bindings.texture(5));

        f.bindings.delete(91);
        assertEquals(1, f.flushes.size(), "the name is already settled; nothing changes again");
    }
}
