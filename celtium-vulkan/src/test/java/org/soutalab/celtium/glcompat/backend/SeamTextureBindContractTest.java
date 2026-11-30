package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.state.LightStateRegister;
import org.soutalab.celtium.core.state.RenderStateKey;
import org.soutalab.celtium.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.celtium.glcompat.capture.GlFn;
import org.soutalab.celtium.vulkan.lane2.Lane2StateMirror;

/**
 * The texture-bind seam contract (GL11/Forge seam census 2026-11-30, candidate C-3):
 * one ledger for texture bindings, read by both skins. Two seats used to break it.
 * <p>
 * (1) The capture entry forwarded glBindTexture / glActiveTexture to the converter
 * only while a guest program was selected, so a fixed-function caller's binds never
 * reached the binding map the converter's draws resolve samplers from - the converter
 * kept drawing against the excursion seed. (2) syncFromRegister seeded that map
 * additively: a register value of 0 ("nothing bound") left an earlier excursion's
 * entry in place, and syncToRegister published the leftover back at the end of the
 * excursion, resurrecting a binding Lane 2 had already dropped.
 * <p>
 * These tests pin both halves: capture binds land in the converter with no program
 * selected (observed through the register the excursion publishes back), and an
 * unbind on Lane 2's side survives an excursion round trip while binds made inside
 * the excursion still publish.
 */
class SeamTextureBindContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE0 = 0x84C0;

    // ------------------------------------------------------------ seat 2: the seed

    @Test
    void registerUnbindIsNotResurrectedByTheNextExcursion() {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(new DirectGlExecutorTest.FakeSink());
        try (LightStateRegister register = new LightStateRegister()) {
            register.setBoundTextureId(77);
            executor.syncFromRegister(register);
            executor.syncToRegister(register);
            assertEquals(77, register.boundTextureId(), "the seeded binding publishes back");

            // Lane 2 drops the binding; the mirror publishes exactly this 0.
            register.setBoundTextureId(0);
            executor.syncFromRegister(register);
            executor.syncToRegister(register);
            assertEquals(0, register.boundTextureId(),
                    "an unbind must survive the round trip: the previous excursion's"
                            + " entry must not be re-issued over it");
        }
    }

    @Test
    void excursionBindsStillPublishToTheRegister() {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(new DirectGlExecutorTest.FakeSink());
        try (LightStateRegister register = new LightStateRegister()) {
            executor.syncFromRegister(register);
            executor.bindTexture(GL_TEXTURE_2D, 55);
            executor.syncToRegister(register);
            assertEquals(55, register.boundTextureId(),
                    "a bind made inside the excursion publishes at its end");

            executor.activeTexture(GL_TEXTURE0 + 1);
            executor.bindTexture(GL_TEXTURE_2D, 56);
            executor.syncToRegister(register);
            assertEquals(1, register.key().activeTextureUnit(),
                    "the excursion's active unit publishes with the key");
            assertEquals(56, register.boundTextureId(),
                    "the binding of the excursion's final active unit publishes");
        }
    }

    // ------------------------------------------- seat 1: the capture entry's gate

    @BeforeEach
    void connectProductionSinkAndEntry() throws Exception {
        DirectGlExecutor.EXECUTOR.setSink(new DirectGlExecutorTest.FakeSink());
        installEntry();
    }

    @AfterEach
    void disconnect() throws Exception {
        uninstallEntry();
        DirectGlExecutor.EXECUTOR.setSink(null);
        LightStateRegister register = Lane2StateMirror.current().register();
        register.setBoundTextureId(0);
        register.setActiveProgramId(0);
        register.setKey(RenderStateKey.builder().activeTextureUnit(0).build());
    }

    @Test
    void captureBindReachesTheConverterWithoutAProgram() throws Exception {
        LightStateRegister register = Lane2StateMirror.current().register();
        register.setActiveProgramId(0);
        register.setBoundTextureId(0);
        DirectGlExecutor.EXECUTOR.syncFromRegister(register);
        call("glBindTexture", GL_TEXTURE_2D, 7654321);
        DirectGlExecutor.EXECUTOR.syncToRegister(register);
        assertEquals(7654321, register.boundTextureId(),
                "with no program selected, a bind through the capture entry still lands"
                        + " in the converter's binding ledger (read back via the register)");
    }

    @Test
    void captureActiveTextureReachesTheConverterWithoutAProgram() throws Exception {
        LightStateRegister register = Lane2StateMirror.current().register();
        register.setActiveProgramId(0);
        register.setBoundTextureId(0);
        DirectGlExecutor.EXECUTOR.syncFromRegister(register);
        call("glActiveTexture", GL_TEXTURE0 + 3);
        call("glBindTexture", GL_TEXTURE_2D, 7654322);
        DirectGlExecutor.EXECUTOR.syncToRegister(register);
        assertEquals(3, register.key().activeTextureUnit(),
                "with no program selected, the active-unit selection reaches the converter");
        assertEquals(7654322, register.boundTextureId(),
                "the bind on that unit reaches the converter's binding ledger");
    }

    // ------------------------------------------------------- entry driving
    // Same reflection harness as SyncNameWindowContractTest: the capture entry is a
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
