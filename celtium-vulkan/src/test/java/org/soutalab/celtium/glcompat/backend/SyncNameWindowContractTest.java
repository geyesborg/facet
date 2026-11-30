package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.celtium.glcompat.capture.GlFn;
import org.soutalab.celtium.vulkan.GlsmNameLedger;

/**
 * The sync-name window contract (id-collision census 2026-11-30, section B): every
 * GLsync handle in the converter comes out of ONE window - the name ledger's 64-bit
 * sync set - whatever path issues it. Three private windows all starting at 1 (the
 * ledger's, this tracker's, and the GL-less hint's) used to hand the same number to
 * different objects while the existence answers consulted only the ledger's set, so
 * a fence's {@code glIsSync} answer depended on another path's traffic and another
 * path's {@code glDeleteSync} could retire it. These tests pin the single window at
 * its two vulkan-side issuers: the capture entry's SEM_GEN seat and the executor's
 * state tracker. The hint-side issuer is pinned in forge122
 * (CeltiumGllessHintSyncWindowTest).
 */
class SyncNameWindowContractTest {

    private static final int GL_SYNC_GPU_COMMANDS_COMPLETE = 0x9117;

    @Test
    void captureEntryFencesLiveInTheSyncSetOnly() throws Exception {
        installEntry();
        try {
            GlsmNameLedger ledger = GlsmNameLedger.current();
            long first = call("glFenceSync", GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            long second = call("glFenceSync", GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            try {
                assertNotEquals(0L, first, "a fence handle is never the null object");
                assertNotEquals(first, second, "each fence gets its own number");
                assertTrue(ledger.isLiveSync(first),
                        "a fence the entry issued is a live sync in the shared window");
                assertTrue(ledger.isLiveSync(second),
                        "a fence the entry issued is a live sync in the shared window");
                assertFalse(ledger.isLive((int) first),
                        "a sync must not be registered as an int object name: the type-specific"
                                + " glIs* answers read that set, and the entry was never removed on delete");
                assertFalse(ledger.isLive((int) second),
                        "a sync must not be registered as an int object name");
            } finally {
                ledger.removeSync(first);
                ledger.removeSync(second);
            }
        } finally {
            uninstallEntry();
        }
    }

    @Test
    void trackerFencesShareTheLedgerWindow() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        DirectGlStateTracker one = new DirectGlStateTracker(null);
        DirectGlStateTracker two = new DirectGlStateTracker(null);
        Set<Long> issued = new HashSet<>();
        long fromLedger = ledger.newSync();
        long fromOne = one.fenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        long fromTwo = two.fenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        try {
            issued.add(fromLedger);
            issued.add(fromOne);
            issued.add(fromTwo);
            assertEquals(3, issued.size(),
                    "the ledger and two tracker instances draw from one window: no number repeats");
            assertTrue(ledger.isLiveSync(fromOne),
                    "a tracker fence is a live sync in the shared window");
            assertTrue(ledger.isLiveSync(fromTwo),
                    "a tracker fence is a live sync in the shared window");

            one.deleteSync(fromOne);
            assertFalse(ledger.isLiveSync(fromOne), "a tracker's delete retires its own fence");
            assertTrue(ledger.isLiveSync(fromTwo),
                    "deleting one path's fence leaves another path's fence live");
            assertTrue(ledger.isLiveSync(fromLedger),
                    "deleting a tracker fence leaves a ledger sync live");
        } finally {
            ledger.removeSync(fromLedger);
            ledger.removeSync(fromOne);
            ledger.removeSync(fromTwo);
        }
    }

    // ------------------------------------------------------- entry driving
    // Same reflection harness as Lane3WiringDrawTest: the capture entry is a
    // singleton the transformer installs, and dispatchArgs is its private seam.

    private static void installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        DirectGlCaptureEntry stub = ctor.newInstance();
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, stub);
    }

    private static void uninstallEntry() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, null);
    }

    private static long call(String name, long... callArgs) throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        Object result = dispatch.invoke(DirectGlCaptureEntry.installed(),
                DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
        return (Long) result;
    }
}
