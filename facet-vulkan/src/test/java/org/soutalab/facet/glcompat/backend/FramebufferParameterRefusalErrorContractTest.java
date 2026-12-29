package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * The glFramebufferParameteri / glNamedFramebufferParameteri refusal
 * contract: exactly five pnames are defined (the
 * ARB_framebuffer_no_attachments default width/height/layers/samples
 * and fixed-sample-locations). An undefined pname is GL_INVALID_ENUM,
 * a negative size/count is GL_INVALID_VALUE, an undefined target is
 * GL_INVALID_ENUM, and a defined pname with a valid value on the
 * default framebuffer (bound form) or an unknown name (named form)
 * is GL_INVALID_OPERATION; a refused call moves no ledger entry.
 * Fixed-sample-locations is a boolean: any nonzero param is GL_TRUE.
 * Pname/value validation runs before the existence check, so those
 * refusals record even on the default framebuffer / an unknown name.
 */
class FramebufferParameterRefusalErrorContractTest {

    private static final int GL_FRAMEBUFFER = 0x8D40;
    private static final int GL_DRAW_FRAMEBUFFER = 0x8CA9;
    private static final int GL_READ_FRAMEBUFFER = 0x8CA8;
    private static final int GL_FRAMEBUFFER_DEFAULT_WIDTH = 0x9310;
    private static final int GL_FRAMEBUFFER_DEFAULT_HEIGHT = 0x9311;
    private static final int GL_FRAMEBUFFER_DEFAULT_LAYERS = 0x9312;
    private static final int GL_FRAMEBUFFER_DEFAULT_SAMPLES = 0x9313;
    private static final int GL_FRAMEBUFFER_DEFAULT_FIXED_SAMPLE_LOCATIONS = 0x9314;
    private static final int GL_NO_ERROR = 0;
    private static final int GL_INVALID_ENUM = 0x0500;
    private static final int GL_INVALID_VALUE = 0x0501;
    private static final int GL_INVALID_OPERATION = 0x0502;

    private static final int[] SIZE_PNAMES = {
            GL_FRAMEBUFFER_DEFAULT_WIDTH, GL_FRAMEBUFFER_DEFAULT_HEIGHT,
            GL_FRAMEBUFFER_DEFAULT_LAYERS, GL_FRAMEBUFFER_DEFAULT_SAMPLES
    };

    @Test
    void undefinedPnameRecordsInvalidEnumAndMovesNoLedger() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlFramebufferController controller = runtime.framebufferController;
        int fbo = controller.genFramebuffers();
        controller.bindFramebuffer(GL_FRAMEBUFFER, fbo);
        controller.framebufferParameteri(GL_FRAMEBUFFER, GL_FRAMEBUFFER_DEFAULT_WIDTH, 320);
        assertEquals(GL_NO_ERROR, runtime.stateTracker.getError(),
                "a defined pname records no error");
        for (int pname : new int[] {0, 0x1234, -1, GL_FRAMEBUFFER_DEFAULT_WIDTH + 0x100}) {
            controller.framebufferParameteri(GL_FRAMEBUFFER, pname, 64);
            assertEquals(GL_INVALID_ENUM, runtime.stateTracker.getError(),
                    "undefined pname 0x" + Integer.toHexString(pname)
                            + " records GL_INVALID_ENUM (bound form)");
            controller.namedFramebufferParameteri(fbo, pname, -1);
            assertEquals(GL_INVALID_ENUM, runtime.stateTracker.getError(),
                    "undefined pname 0x" + Integer.toHexString(pname)
                            + " records GL_INVALID_ENUM before the value check (named form)");
        }
        assertEquals(320, controller.getNamedFramebufferParameteri(
                fbo, GL_FRAMEBUFFER_DEFAULT_WIDTH), "refusals move no ledger entry");
    }

    @Test
    void negativeSizeRecordsInvalidValueAndMovesNoLedger() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlFramebufferController controller = runtime.framebufferController;
        int fbo = controller.genFramebuffers();
        controller.bindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);
        for (int pname : SIZE_PNAMES) {
            controller.framebufferParameteri(GL_DRAW_FRAMEBUFFER, pname, 8);
            assertEquals(GL_NO_ERROR, runtime.stateTracker.getError(),
                    "a positive value records no error");
            for (int param : new int[] {-1, Integer.MIN_VALUE}) {
                controller.framebufferParameteri(GL_DRAW_FRAMEBUFFER, pname, param);
                assertEquals(GL_INVALID_VALUE, runtime.stateTracker.getError(),
                        "negative param for pname 0x" + Integer.toHexString(pname)
                                + " records GL_INVALID_VALUE (bound form)");
                controller.namedFramebufferParameteri(fbo, pname, param);
                assertEquals(GL_INVALID_VALUE, runtime.stateTracker.getError(),
                        "negative param for pname 0x" + Integer.toHexString(pname)
                                + " records GL_INVALID_VALUE (named form)");
            }
            assertEquals(8, controller.getNamedFramebufferParameteri(fbo, pname),
                    "refusals keep the stored value for pname 0x"
                            + Integer.toHexString(pname));
            controller.namedFramebufferParameteri(fbo, pname, 0);
            assertEquals(GL_NO_ERROR, runtime.stateTracker.getError(),
                    "zero is a valid value for pname 0x" + Integer.toHexString(pname));
            assertEquals(0, controller.getNamedFramebufferParameteri(fbo, pname));
        }
    }

    @Test
    void fixedSampleLocationsIsBooleanAnyNonzeroIsTrue() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlFramebufferController controller = runtime.framebufferController;
        int fbo = controller.genFramebuffers();
        assertEquals(1, controller.getNamedFramebufferParameteri(
                fbo, GL_FRAMEBUFFER_DEFAULT_FIXED_SAMPLE_LOCATIONS),
                "fixed-sample-locations defaults to GL_TRUE");
        for (int param : new int[] {2, -1, Integer.MAX_VALUE}) {
            controller.namedFramebufferParameteri(
                    fbo, GL_FRAMEBUFFER_DEFAULT_FIXED_SAMPLE_LOCATIONS, 0);
            assertEquals(GL_NO_ERROR, runtime.stateTracker.getError(),
                    "GL_FALSE records no error");
            controller.namedFramebufferParameteri(
                    fbo, GL_FRAMEBUFFER_DEFAULT_FIXED_SAMPLE_LOCATIONS, param);
            assertEquals(GL_NO_ERROR, runtime.stateTracker.getError(),
                    "nonzero param " + param + " is GL_TRUE, not an error");
            assertEquals(1, controller.getNamedFramebufferParameteri(
                    fbo, GL_FRAMEBUFFER_DEFAULT_FIXED_SAMPLE_LOCATIONS),
                    "a nonzero param reads back as GL_TRUE");
        }
        controller.namedFramebufferParameteri(
                fbo, GL_FRAMEBUFFER_DEFAULT_FIXED_SAMPLE_LOCATIONS, 0);
        assertEquals(GL_NO_ERROR, runtime.stateTracker.getError(),
                "GL_FALSE records no error");
        assertEquals(0, controller.getNamedFramebufferParameteri(
                fbo, GL_FRAMEBUFFER_DEFAULT_FIXED_SAMPLE_LOCATIONS));
        controller.namedFramebufferParameteri(
                fbo, GL_FRAMEBUFFER_DEFAULT_FIXED_SAMPLE_LOCATIONS, 1);
        assertEquals(GL_NO_ERROR, runtime.stateTracker.getError(),
                "GL_TRUE records no error");
        assertEquals(1, controller.getNamedFramebufferParameteri(
                fbo, GL_FRAMEBUFFER_DEFAULT_FIXED_SAMPLE_LOCATIONS));
    }

    @Test
    void undefinedTargetRecordsInvalidEnumAndValidTargetsStillLand() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlFramebufferController controller = runtime.framebufferController;
        int fbo = controller.genFramebuffers();
        controller.bindFramebuffer(GL_FRAMEBUFFER, fbo);
        for (int target : new int[] {0, 0x1234, -1}) {
            controller.framebufferParameteri(target, GL_FRAMEBUFFER_DEFAULT_WIDTH, 64);
            assertEquals(GL_INVALID_ENUM, runtime.stateTracker.getError(),
                    "undefined target 0x" + Integer.toHexString(target)
                            + " records GL_INVALID_ENUM");
        }
        assertEquals(0, controller.getNamedFramebufferParameteri(
                fbo, GL_FRAMEBUFFER_DEFAULT_WIDTH), "refusals move no ledger entry");
        for (int target : new int[] {
                GL_FRAMEBUFFER, GL_DRAW_FRAMEBUFFER, GL_READ_FRAMEBUFFER}) {
            controller.framebufferParameteri(target, GL_FRAMEBUFFER_DEFAULT_HEIGHT, 240);
            assertEquals(GL_NO_ERROR, runtime.stateTracker.getError(),
                    "defined target 0x" + Integer.toHexString(target)
                            + " records no error");
            assertEquals(240, controller.getFramebufferParameteri(
                    target, GL_FRAMEBUFFER_DEFAULT_HEIGHT),
                    "the valid call lands in the ledger");
        }
    }

    @Test
    void refusalRecordsEvenWithNoInternalRecord() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlFramebufferController controller = runtime.framebufferController;
        // Default framebuffer bound, and a named framebuffer with no record.
        controller.framebufferParameteri(GL_FRAMEBUFFER, 0x1234, 64);
        assertEquals(GL_INVALID_ENUM, runtime.stateTracker.getError(),
                "undefined pname records on the default framebuffer");
        controller.framebufferParameteri(
                GL_FRAMEBUFFER, GL_FRAMEBUFFER_DEFAULT_WIDTH, -1);
        assertEquals(GL_INVALID_VALUE, runtime.stateTracker.getError(),
                "negative size records on the default framebuffer");
        controller.namedFramebufferParameteri(999999, 0x1234, 64);
        assertEquals(GL_INVALID_ENUM, runtime.stateTracker.getError(),
                "undefined pname records for an unknown named framebuffer");
        controller.namedFramebufferParameteri(
                999999, GL_FRAMEBUFFER_DEFAULT_WIDTH, -1);
        assertEquals(GL_INVALID_VALUE, runtime.stateTracker.getError(),
                "negative size records for an unknown named framebuffer");
        // A defined pname with a valid value reaches the existence
        // check: the default framebuffer and an unknown (or zero)
        // named framebuffer are GL_INVALID_OPERATION, on every target.
        for (int target : new int[] {
                GL_FRAMEBUFFER, GL_DRAW_FRAMEBUFFER, GL_READ_FRAMEBUFFER}) {
            controller.framebufferParameteri(target, GL_FRAMEBUFFER_DEFAULT_WIDTH, 320);
            assertEquals(GL_INVALID_OPERATION, runtime.stateTracker.getError(),
                    "a valid call on the default framebuffer records"
                            + " GL_INVALID_OPERATION (target 0x"
                            + Integer.toHexString(target) + ")");
        }
        controller.framebufferParameteri(
                GL_FRAMEBUFFER, GL_FRAMEBUFFER_DEFAULT_FIXED_SAMPLE_LOCATIONS, 2);
        assertEquals(GL_INVALID_OPERATION, runtime.stateTracker.getError(),
                "a boolean fixed-sample-locations value is valid, so the"
                        + " default framebuffer records GL_INVALID_OPERATION");
        for (int name : new int[] {0, 999999}) {
            controller.namedFramebufferParameteri(
                    name, GL_FRAMEBUFFER_DEFAULT_WIDTH, 320);
            assertEquals(GL_INVALID_OPERATION, runtime.stateTracker.getError(),
                    "a valid call on unknown named framebuffer " + name
                            + " records GL_INVALID_OPERATION");
        }
        // A bound external name has no internal record but is not the
        // default framebuffer, so it keeps the silent no-op.
        controller.bindFramebuffer(GL_FRAMEBUFFER, 424242);
        controller.framebufferParameteri(GL_FRAMEBUFFER, GL_FRAMEBUFFER_DEFAULT_WIDTH, 320);
        assertEquals(GL_NO_ERROR, runtime.stateTracker.getError(),
                "a valid call on a bound external name stays a silent no-op");
        controller.bindFramebuffer(GL_FRAMEBUFFER, 0);
    }
}
