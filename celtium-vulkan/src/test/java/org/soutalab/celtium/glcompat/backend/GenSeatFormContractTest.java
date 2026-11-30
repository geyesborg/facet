package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.celtium.glcompat.GLSMPrograms;
import org.soutalab.celtium.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.celtium.glcompat.capture.GlFn;
import org.soutalab.celtium.vulkan.GlsmNameLedger;

/**
 * Generate-seat form contracts (id-collision census 2026-11-30, sections A and F):
 * a SEM_GEN seat must match the shape of the GL call it serves.
 * <ul>
 *   <li>{@code glCreateShaderProgramv} returns the program name and takes its
 *   strings array as an INPUT. The seat used to fall into the array form, which
 *   treated the strings pointer as an out[] and wrote the string count's worth of
 *   fresh names over the caller's source pointers, returning 0.</li>
 *   <li>{@code VulkanTextureRegistry.createTexture2d} mints a name itself, so it
 *   owes the name ledger the registration every generate seat performs; without
 *   it the renderer's own textures answered {@code glIsTexture} false while
 *   alive, and {@code forgetTexture} is the retiring door.</li>
 * </ul>
 */
class GenSeatFormContractTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;

    @Test
    void createShaderProgramvReturnsAProgramAndLeavesItsStringsAlone() throws Exception {
        installEntry();
        ByteBuffer strings = MemoryUtil.memAlloc(16);
        try {
            long address = MemoryUtil.memAddress(strings);
            MemoryUtil.memPutLong(address, 0x1111_2222_3333_4444L);
            MemoryUtil.memPutLong(address + 8L, 0x5555_6666_7777_8888L);

            long program = call("glCreateShaderProgramv", GL_VERTEX_SHADER, 2, address);
            GlsmNameLedger ledger = GlsmNameLedger.current();
            try {
                assertNotEquals(0L, program,
                        "glCreateShaderProgramv returns the new program's name, not failure");
                assertTrue(GLSMPrograms.glIsProgram((int) program),
                        "the returned name is a program in the program family's space");
                assertTrue(ledger.isLive((int) program),
                        "the returned name is registered in the name ledger");
                assertEquals(0x1111_2222_3333_4444L, MemoryUtil.memGetLong(address),
                        "the strings array is an input: its first entry must not be overwritten");
                assertEquals(0x5555_6666_7777_8888L, MemoryUtil.memGetLong(address + 8L),
                        "the strings array is an input: its second entry must not be overwritten");
            } finally {
                ledger.removeName((int) program);
            }
        } finally {
            MemoryUtil.memFree(strings);
            uninstallEntry();
        }
    }

    @Test
    void registryMintedTexturesAreRegisteredAndRetired() throws IOException {
        String registry = read("celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/"
                + "VulkanTextureRegistry.java");
        String create = window(registry, "int createTexture2d(int width, int height,"
                + " boolean nearestFilter, java.nio.ByteBuffer rgba,", 1400);
        assertTrue(create.contains("GlsmNameLedger.current().addName(id,"
                        + " GlsmNameLedger.NameKind.TEXTURE)"),
                "createTexture2d registers the name it mints in the name ledger,"
                        + " tagged as a texture for the kind-aware glIs* answers");
        String forget = window(registry, "public void forgetTexture(int glTextureId)", 2600);
        assertTrue(forget.contains("GlsmNameLedger.current().removeName(glTextureId)"),
                "forgetTexture retires the name in the name ledger");
    }

    // ------------------------------------------------------- helpers

    private static String window(String text, String anchor, int length) {
        int at = text.indexOf(anchor);
        assertTrue(at >= 0, "anchor not found: " + anchor);
        return text.substring(at, Math.min(text.length(), at + length));
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    // Same reflection harness as Lane3WiringDrawTest (see SyncNameWindowContractTest).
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
