package org.soutalab.facet.glcompat.capture;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.soutalab.facet.glcompat.capture.GlFunctionTable;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.Callback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the upcall machinery extracted into {@link GlTrampolines} (refactor/giant-split-3): which signatures may
 * ride the FFM upcall, which upcall shape a signature is read by, the per-signature descriptor cache, and the
 * libffi trampolines' routing into the dispatch entries they were constructed with - the float and double
 * entries converting to raw bits exactly as the stub's nested classes did.
 */
class GlTrampolinesTest {

    private static final class RecordingDispatch implements GlTrampolines.Dispatch {
        private int calls;
        private int functionId;
        private final long[] slots = new long[12];
        private long result = 4242L;

        @Override
        public long invoke(int functionId, long a0, long a1, long a2, long a3, long a4, long a5, long a6,
                long a7, long a8, long a9, long a10, long a11) {
            this.calls++;
            this.functionId = functionId;
            this.slots[0] = a0;
            this.slots[1] = a1;
            this.slots[2] = a2;
            this.slots[3] = a3;
            this.slots[4] = a4;
            this.slots[5] = a5;
            this.slots[6] = a6;
            this.slots[7] = a7;
            this.slots[8] = a8;
            this.slots[9] = a9;
            this.slots[10] = a10;
            this.slots[11] = a11;
            return this.result;
        }
    }

    private static final class RecordingLegacy implements GlTrampolines.LegacyDispatch {
        private int calls;
        private int functionId;
        private long result;
        private long args;

        @Override
        public void invoke(int functionId, long result, long args) {
            this.calls++;
            this.functionId = functionId;
            this.result = result;
            this.args = args;
        }
    }

    @Test
    void ffmCompatibilityExcludesFloatAndDoubleSignatures() {
        assertTrue(GlTrampolines.facet$ffmCompatible(new byte[0]));
        assertTrue(GlTrampolines.facet$ffmCompatible(
                new byte[] {GlFunctionTable.A_INT, GlFunctionTable.A_LONG, GlFunctionTable.A_PTR}));
        assertFalse(GlTrampolines.facet$ffmCompatible(new byte[] {GlFunctionTable.A_FLOAT}));
        assertFalse(GlTrampolines.facet$ffmCompatible(
                new byte[] {GlFunctionTable.A_INT, GlFunctionTable.A_DOUBLE}));
    }

    @Test
    void trampolineTypeFollowsWhereTheArgumentsLand() {
        assertSame(GlTrampolines.GlTrampolineDoubleI.class,
                GlTrampolines.trampolineType(new byte[] {GlFunctionTable.A_DOUBLE}));
        assertSame(GlTrampolines.GlTrampolineDoubleI.class, GlTrampolines.trampolineType(
                new byte[] {GlFunctionTable.A_FLOAT, GlFunctionTable.A_DOUBLE}));
        assertSame(GlTrampolines.GlTrampolineFloatI.class,
                GlTrampolines.trampolineType(new byte[] {GlFunctionTable.A_FLOAT, GlFunctionTable.A_FLOAT}));
        assertSame(GlTrampolines.GlTrampolineIntFloatI.class,
                GlTrampolines.trampolineType(new byte[] {GlFunctionTable.A_INT, GlFunctionTable.A_FLOAT}));
        assertSame(GlTrampolines.GlTrampolineI.class,
                GlTrampolines.trampolineType(new byte[] {GlFunctionTable.A_INT, GlFunctionTable.A_PTR}));
        assertSame(GlTrampolines.GlTrampolineI.class, GlTrampolines.trampolineType(new byte[0]));
    }

    @Test
    void descriptorsAreCachedPerSignatureShape() {
        Callback.Descriptor first = GlTrampolines.descriptorFor(
                new byte[] {GlFunctionTable.A_INT, GlFunctionTable.A_PTR});
        assertSame(first, GlTrampolines.descriptorFor(
                new byte[] {GlFunctionTable.A_INT, GlFunctionTable.A_PTR}));
        assertNotSame(first, GlTrampolines.descriptorFor(new byte[] {GlFunctionTable.A_FLOAT}));
    }

    @Test
    void floatTrampolineConvertsToRawBitsAndRoutesBothEntries() {
        RecordingDispatch dispatch = new RecordingDispatch();
        RecordingLegacy legacy = new RecordingLegacy();
        GlTrampolines trampolines = new GlTrampolines(dispatch, legacy);
        byte[] args = {GlFunctionTable.A_FLOAT, GlFunctionTable.A_FLOAT, GlFunctionTable.A_FLOAT, GlFunctionTable.A_FLOAT};

        Callback callback = trampolines.libffiTrampoline("glClearColor", 7, args);
        assertSame(callback, trampolines.libffiTrampoline("glClearColor", 7, args));
        assertTrue(callback instanceof GlTrampolines.GlTrampolineFloatI);

        GlTrampolines.GlTrampolineFloatI entry = (GlTrampolines.GlTrampolineFloatI) callback;
        assertEquals(4242L, entry.invoke(0.25f, 0.5f, 0.75f, 1.0f, 0L, 0L, 0L, 0L));
        assertEquals(1, dispatch.calls);
        assertEquals(7, dispatch.functionId);
        assertEquals(Float.floatToRawIntBits(0.25f) & 0xFFFFFFFFL, dispatch.slots[0]);
        assertEquals(Float.floatToRawIntBits(0.5f) & 0xFFFFFFFFL, dispatch.slots[1]);
        assertEquals(Float.floatToRawIntBits(0.75f) & 0xFFFFFFFFL, dispatch.slots[2]);
        assertEquals(Float.floatToRawIntBits(1.0f) & 0xFFFFFFFFL, dispatch.slots[3]);
        assertEquals(0L, dispatch.slots[8]);

        entry.callback(123L, 456L);
        assertEquals(1, legacy.calls);
        assertEquals(7, legacy.functionId);
        assertEquals(123L, legacy.result);
        assertEquals(456L, legacy.args);
    }

    @Test
    void doubleTrampolineConvertsToRawLongBits() {
        RecordingDispatch dispatch = new RecordingDispatch();
        GlTrampolines trampolines = new GlTrampolines(dispatch, new RecordingLegacy());

        Callback callback = trampolines.libffiTrampoline("glClearDepth", 9, new byte[] {GlFunctionTable.A_DOUBLE});
        assertTrue(callback instanceof GlTrampolines.GlTrampolineDoubleI);

        GlTrampolines.GlTrampolineDoubleI entry = (GlTrampolines.GlTrampolineDoubleI) callback;
        entry.invoke(0.5, 11L, 0L, 0L, 0L, 0L, 0L, 0L);
        assertEquals(9, dispatch.functionId);
        assertEquals(Double.doubleToRawLongBits(0.5), dispatch.slots[0]);
        assertEquals(11L, dispatch.slots[1]);
        assertEquals(0L, dispatch.slots[8]);
    }

    @Test
    void mixedIntFloatTrampolineMarshalsEnumInSlotZeroAndReferenceBitsInSlotOne() throws Exception {
        byte[] args = {GlFunctionTable.A_INT, GlFunctionTable.A_FLOAT};
        assertFalse(GlTrampolines.facet$ffmCompatible(args),
                "an int/float row stays on the callback path, whose CIF carries the SSE float");

        Class<?> type = GlTrampolines.trampolineType(args);
        assertSame(GlTrampolines.GlTrampolineIntFloatI.class, type);
        Method invoke = null;
        for (Method candidate : type.getDeclaredMethods()) {
            if (candidate.getName().equals("invoke")) {
                invoke = candidate;
                break;
            }
        }
        assertTrue(invoke != null, "the mixed SAM declares invoke");
        Class<?>[] parameters = invoke.getParameterTypes();
        assertEquals(GlTrampolines.SLOTS, parameters.length,
                "the mixed upcall carries the uniform slot count, like the other shapes");
        assertEquals(int.class, parameters[0], "the GL enum arrives in the first GP slot as an int");
        assertEquals(float.class, parameters[1], "the reference arrives in the first SSE slot as a float");
        for (int slot = 2; slot < parameters.length; slot++) {
            assertEquals(long.class, parameters[slot], "remaining slots are the uniform long shape");
        }

        Callback.Descriptor descriptor = GlTrampolines.descriptorFor(args);
        Field descriptorType = Callback.Descriptor.class.getDeclaredField("type");
        descriptorType.setAccessible(true);
        assertSame(GlTrampolines.GlTrampolineIntFloatI.class, descriptorType.get(descriptor),
                "the descriptor names the int-then-float SAM, not the all-float one");
        assertSame(descriptor, GlTrampolines.descriptorFor(args.clone()));

        RecordingDispatch dispatch = new RecordingDispatch();
        RecordingLegacy legacy = new RecordingLegacy();
        GlTrampolines trampolines = new GlTrampolines(dispatch, legacy);
        long glGreater = 0x0204L;
        float reference = 0.5f;
        Callback callback = trampolines.libffiTrampoline("glAlphaFunc", 13, args);
        assertTrue(callback instanceof GlTrampolines.GlTrampolineIntFloatI);
        GlTrampolines.GlTrampolineIntFloatI entry = (GlTrampolines.GlTrampolineIntFloatI) callback;
        assertEquals(4242L, entry.invoke((int) glGreater, reference,
                7L, 8L, 9L, 10L, 11L, 12L, 13L, 14L, 15L, 16L));
        assertEquals(1, dispatch.calls);
        assertEquals(13, dispatch.functionId);
        assertEquals(glGreater, dispatch.slots[0], "func stays in slot 0, not converted as a float");
        assertEquals(Float.floatToRawIntBits(reference) & 0xFFFFFFFFL, dispatch.slots[1],
                "the reference float carries as raw IEEE-754 bits in slot 1");
        assertEquals(7L, dispatch.slots[2]);
        assertEquals(16L, dispatch.slots[11]);

        entry.callback(999L, 1000L);
        assertEquals(1, legacy.calls);
        assertEquals(13, legacy.functionId);
        assertEquals(999L, legacy.result);
        assertEquals(1000L, legacy.args);
    }

    @Test
    void genericTrampolinePassesEverySlotThrough() {
        RecordingDispatch dispatch = new RecordingDispatch();
        RecordingLegacy legacy = new RecordingLegacy();
        GlTrampolines trampolines = new GlTrampolines(dispatch, legacy);

        Callback callback = trampolines.libffiTrampoline("glTexImage2D", 5,
                new byte[] {GlFunctionTable.A_INT, GlFunctionTable.A_PTR});
        assertTrue(callback instanceof GlTrampolines.GlTrampolineI);

        GlTrampolines.GlTrampolineI entry = (GlTrampolines.GlTrampolineI) callback;
        entry.invoke(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L);
        assertEquals(5, dispatch.functionId);
        for (int slot = 0; slot < 12; slot++) {
            assertEquals(slot + 1L, dispatch.slots[slot]);
        }

        entry.callback(77L, 88L);
        assertEquals(1, legacy.calls);
        assertEquals(5, legacy.functionId);
    }

    @Test
    void addressForReturnsAStableNonZeroAddressPerName() {
        GlTrampolines trampolines = new GlTrampolines(new RecordingDispatch(), new RecordingLegacy());
        byte[] floatArgs = {GlFunctionTable.A_FLOAT, GlFunctionTable.A_FLOAT, GlFunctionTable.A_FLOAT,
                GlFunctionTable.A_FLOAT};
        long first = trampolines.addressFor("glClearColor", 7, floatArgs);
        assertTrue(first != 0L);
        assertEquals(first, trampolines.addressFor("glClearColor", 7, floatArgs));

        byte[] intArgs = {GlFunctionTable.A_INT};
        long resolved = trampolines.addressFor("glSomeIntegerCall", 3, intArgs);
        assertTrue(resolved != 0L);
        assertEquals(resolved, trampolines.addressFor("glSomeIntegerCall", 3, intArgs));
    }
}
