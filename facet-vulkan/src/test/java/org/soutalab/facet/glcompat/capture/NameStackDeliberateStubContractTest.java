package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLSMDraws;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * The name stack four (glInitNames / glPushName / glPopName / glLoadName) are a
 * deliberate stub, accepted as such by ruling (2026-12-02, F7-F12-CONNECT): the
 * stack only has meaning in GL_SELECT render mode, selection is not emulated
 * anywhere in the converter, and there is no Facet-side counterpart a name could
 * be recorded into. Unlike the eight names F12ConnectionContractTest connects,
 * these must NOT be routed to invented state - this test pins them staying
 * unrouted no-ops, so a future "connection" of the name stack has to overturn
 * the ruling explicitly instead of slipping in as a wiring fix.
 */
class NameStackDeliberateStubContractTest {

    private static final String[] NAME_STACK = {"glInitNames", "glPushName", "glPopName", "glLoadName"};

    private final DirectGlCaptureEntry stub;
    private final Method dispatch;
    private final Map<String, Integer> ids;

    NameStackDeliberateStubContractTest() throws Exception {
        var constructor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        this.stub = constructor.newInstance();
        this.dispatch = DirectGlCaptureEntry.class.getDeclaredMethod("dispatchArgs", GlFn.class, long[].class);
        this.dispatch.setAccessible(true);
        this.ids = DirectGlCaptureEntry.ids();
    }

    private static long dispatchFailuresFor(String name) throws Exception {
        var f = DirectGlCaptureCensus.class.getDeclaredField("DISPATCH_FAILURES_BY_NAME");
        f.setAccessible(true);
        Map<?, ?> byName = (Map<?, ?>) f.get(null);
        Object counter = byName.get(name);
        return counter == null ? 0L : ((AtomicLong) counter).get();
    }

    @Test
    void nameStackRowsStaySemNoop() {
        for (String name : NAME_STACK) {
            Integer id = this.ids.get(name);
            assertNotNull(id, name + " is registered");
            assertEquals(DirectGlCaptureEntry.SEM_NOOP, DirectGlCaptureEntry.row(id.intValue()).semantics,
                    name + " stays on the no-op row");
        }
    }

    @Test
    void nameStackDispatchesAnswerSilenceWithoutFailure() throws Exception {
        for (String name : NAME_STACK) {
            long before = dispatchFailuresFor(name);
            long[] slots = new long[16];
            slots[0] = 7;
            Object result = this.dispatch.invoke(this.stub, DirectGlCaptureEntry.row(this.ids.get(name)), slots);
            assertEquals(0L, result, name + " answers zero, as the stub always has");
            assertEquals(before, dispatchFailuresFor(name), name + " notes no dispatch failure");
        }
    }

    @Test
    void nameStackDoorsAreNoOps() {
        // The GLSM doors themselves are the accepted stub bodies: callable in any
        // order, holding nothing, changing nothing.
        GLSMDraws.glInitNames();
        GLSMDraws.glPushName(3);
        GLSMDraws.glLoadName(4);
        GLSMDraws.glPopName();
        GLSMDraws.glPopName();
    }
}
