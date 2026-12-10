package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DP-08: the transformer's no-op set and the hint's instanced drops are counted by name, by default.
 * <p>
 * The no-op set answered with a plain return and no counter; the instanced entry points dropped any count
 * other than one in silence. Both losses were invisible in exactly the way this audit keeps finding - a
 * reader could not distinguish "never called" from "called and swallowed". These tests pin the counting
 * doors (the hint's per-id and per-name counters) and, as source contracts, the wiring that feeds them:
 * the rewrite branch that emits the count before its return, and the surface report's two lines.
 */
class FacetGllessSurfaceNoopTest {

    @Test
    void noteSurfaceNoopCountsPerId() {
        int before = FacetGllessHint.surfaceNoopCounts()[7];
        FacetGllessHint.noteSurfaceNoop(7);
        FacetGllessHint.noteSurfaceNoop(7);
        assertEquals(before + 2, FacetGllessHint.surfaceNoopCounts()[7],
                "each answered call moves its id's count");
    }

    @Test
    void noteSurfaceNoopIgnoresOutOfRangeIds() {
        int[] before = FacetGllessHint.surfaceNoopCounts().clone();
        FacetGllessHint.noteSurfaceNoop(-1);
        FacetGllessHint.noteSurfaceNoop(4096);
        for (int i = 0; i < before.length; i++) {
            assertEquals(before[i], FacetGllessHint.surfaceNoopCounts()[i],
                    "an untracked id must not land in another name's count");
        }
    }

    /**
     * An instanced draw is served by the converter route, not dropped and counted: the E4-b2 decoder
     * ruling routes the instanced forms to the same-name GLSMDraws methods, and only a non-zero base
     * instance keeps the narrowing count (pinned by the test below). Pinned on the hint's source for
     * the same reason as that test: the route lands in the converter's decoder, whose classes this
     * module's test classpath cannot load.
     */
    @Test
    void anInstancedDrawIsServedByTheConverterRouteNotCounted() throws IOException {
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        assertTrue(hint.contains("DirectGlCaptureEntry.drawArraysInstancedRoute(mode, first, count, instanceCount)"),
                "the arrays form forwards to the capture entry's instanced route");
        assertTrue(hint.contains("DirectGlCaptureEntry.drawElementsInstancedRoute(mode, count, type, indices, instanceCount)"),
                "the elements form forwards to the capture entry's instanced route");
        assertTrue(!hint.contains("noteUnsupportedInstanced(\"glDrawArraysInstanced\", \"count\")"),
                "a served instanced draw is no longer counted as a dropped one");
    }

    @Test
    void anEmptyInstancedDrawIsNotCounted() {
        String before = FacetGllessHint.unsupportedInstancedSummary();
        FacetGllessHint.glDrawArraysInstanced(4, 0, 3, 0);
        FacetGllessHint.glDrawElementsInstanced(4, 3, 0x1403, 0L, 0);
        assertEquals(before, FacetGllessHint.unsupportedInstancedSummary(),
                "instanceCount 0 is GL's empty draw: nothing was asked for, so nothing is a loss");
    }

    /**
     * A non-zero base instance on a forwarded (instanceCount 1) draw is counted as a narrowing under its
     * own kind. Pinned on the hint's source rather than by calling the entry point: the forward lands in
     * the stub's decoder, whose classes this module's test classpath cannot load - the same reason the
     * transformer contract below is a source contract.
     */
    @Test
    void aBaseInstanceOnAForwardedDrawIsCountedAsANarrowing() throws IOException {
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        assertTrue(hint.contains("noteUnsupportedInstanced(\"glDrawArraysInstancedBaseInstance\", \"baseInstance\")"),
                "the arrays form counts an ignored base instance as a narrowing");
        assertTrue(hint.contains(
                        "noteUnsupportedInstanced(\"glDrawElementsInstancedBaseVertexBaseInstance\", \"baseInstance\")"),
                "the elements form counts an ignored base instance as a narrowing");
        FacetGllessHint.noteUnsupportedInstanced("glDrawArraysInstancedBaseInstance", "baseInstance");
        assertTrue(FacetGllessHint.unsupportedInstancedSummary()
                        .contains("glDrawArraysInstancedBaseInstance/baseInstance="),
                "and the kind lands in the aggregate the surface report prints");
    }

    /** The rewrite branch counts before it returns, and the surface report carries both new lines. */
    @Test
    void theTransformerCountsTheNoopSetAndReportsIt() throws IOException {
        String source = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int branch = source.indexOf("if (VOID_NOOPS.contains(name) && descriptor.endsWith(\")V\"))");
        assertTrue(branch >= 0, "the no-op branch exists");
        int counted = source.indexOf("\"noteSurfaceNoop\"", branch);
        int returned = source.indexOf("method.visitInsn(Opcodes.RETURN);", branch);
        assertTrue(counted > branch && returned > counted,
                "the count is emitted before the branch's return, so every answered call is counted");
        assertTrue(source.contains("FACET_GL_SURFACE_NOOP"),
                "the surface report names the no-op set's calls on their own line");
        assertTrue(source.contains("FACET_UNSUPPORTED_INSTANCED"),
                "the surface report aggregates the hint's instanced drops");
    }

    /**
     * Compilation is routed to the converter's program machine, not counted as a no-op: the shader
     * record's compiled flag is what the status query reads, so a compile answered by the no-op set
     * left every mod shader reporting GL_FALSE with an empty log. Pinned as a source contract for the
     * same reason as the instanced routes above - the route lands in GLSMPrograms, whose classes this
     * module's test classpath cannot load.
     */
    @Test
    void compileIsRoutedToTheProgramMachineNotCountedAsANoop() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        assertTrue(!transformer.substring(setStart, setEnd).contains("\"glCompileShader\""),
                "a name with a route must not be listed in the no-op set");
        assertTrue(transformer.contains("name.equals(\"glCompileShader\")")
                        && transformer.contains("name.equals(\"glCompileShaderARB\")"),
                "the program route carries the compile branch in both spellings");
        assertTrue(transformer.contains(
                        "method.visitMethodInsn(Opcodes.INVOKESTATIC, hint, \"glCompileShader\", \"(I)V\", false)"),
                "the compile branch forwards the shader to the hint");
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        assertTrue(hint.contains("public static void glCompileShader(int shader)"),
                "the hint carries the compile entry point");
        assertTrue(hint.contains("org.soutalab.facet.glcompat.GLSMPrograms.glCompileShader(shader);"),
                "the hint delegates compilation to the converter's program machine");
    }

    /**
     * The raw sampler/texture-unit setters of the e94 census are routed to their GLSM seats,
     * not dropped into the counted fallback: each seat and capture route already existed, only
     * the transformer's raw route was missing, so a mod binding a sampler, setting sampler
     * parameters, generating mipmaps, binding a texture unit or assigning a uniform-block
     * binding straight through GL33/GL45 kept the last mirrored value. Source contract for
     * the same classpath reason as the compile route above.
     */
    @Test
    void rawSamplerSettersAreRoutedToTheirSeatsNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        String noopSet = transformer.substring(setStart, setEnd);
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        String[][] routes = {
                {"glBindSampler", "(II)V", "GLSMTextures.glBindSampler(unit, sampler)"},
                {"glSamplerParameteri", "(III)V", "GLSMTextures.glSamplerParameteri(sampler, pname, param)"},
                {"glSamplerParameterf", "(IIF)V", "GLSMTextures.glSamplerParameterf(sampler, pname, param)"},
                {"glGenerateMipmap", "(I)V", "GLSMTextures.glGenerateMipmap(target)"},
                {"glBindTextureUnit", "(II)V", "GLSMTextures.glBindTextureUnit(unit, texture)"},
                {"glUniformBlockBinding", "(III)V", "GLSMPrograms.glUniformBlockBinding(program, blockIndex, binding)"},
        };
        for (String[] route : routes) {
            assertTrue(!noopSet.contains("\"" + route[0] + "\""),
                    route[0] + " has a route and must not be listed in the no-op set");
            assertTrue(transformer.contains(
                            "{\"" + route[0] + "\", \"" + route[1] + "\", \"" + route[0] + "\"}"),
                    route[0] + " is in the table-driven route set");
            assertTrue(hint.contains(route[2]),
                    "the hint forwards " + route[0] + " to its GLSM seat");
        }
    }


    /**
     * Raw glDrawBuffers and glSecondaryColor3* are routed to their GLSM seats, not counted as
     * no-ops: both seats and capture routes already existed, only the transformer's raw route was
     * missing, so a mod setting MRT draw buffers or the secondary colour straight through
     * GL20/GL14 kept the last mirrored value. glAlphaFunc already had an explicit route yet stayed
     * listed in the no-op set, contrary to the set's own rule. Source contract for the same
     * classpath reason as the compile route above.
     */
    @Test
    void drawBuffersAndSecondaryColorAreRoutedToTheirSeatsNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        String noopSet = transformer.substring(setStart, setEnd);
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        String[][] routes = {
                {"nglDrawBuffers", "(IJ)V", "glDrawBuffersPtr", "GLSMFramebuffer.glDrawBuffers("},
                {"glDrawBuffers", "(IJ)V", "glDrawBuffersPtr", "GLSMFramebuffer.glDrawBuffers("},
                // Sampler vector pointer forms (e163): seats+capture existed, raw route was missing.
                {"glSamplerParameteriv", "(IIJ)V", "glSamplerParameterivPtr", "GLSMTextures.glSamplerParameteriv(sampler, pname, values)"},
                {"nglSamplerParameteriv", "(IIJ)V", "glSamplerParameterivPtr", "GLSMTextures.glSamplerParameteriv(sampler, pname, values)"},
                {"glSamplerParameterIiv", "(IIJ)V", "glSamplerParameterivPtr", "GLSMTextures.glSamplerParameteriv(sampler, pname, values)"},
                {"nglSamplerParameterIiv", "(IIJ)V", "glSamplerParameterivPtr", "GLSMTextures.glSamplerParameteriv(sampler, pname, values)"},
                {"glSamplerParameterIuiv", "(IIJ)V", "glSamplerParameterivPtr", "GLSMTextures.glSamplerParameteriv(sampler, pname, values)"},
                {"nglSamplerParameterIuiv", "(IIJ)V", "glSamplerParameterivPtr", "GLSMTextures.glSamplerParameteriv(sampler, pname, values)"},
                {"glSamplerParameterfv", "(IIJ)V", "glSamplerParameterfvPtr", "GLSMTextures.glSamplerParameterfv(sampler, pname, values)"},
                {"nglSamplerParameterfv", "(IIJ)V", "glSamplerParameterfvPtr", "GLSMTextures.glSamplerParameterfv(sampler, pname, values)"},
                {"glSecondaryColor3f", "(FFF)V", "glSecondaryColor3f", "GLSMCurrentAttribs.glSecondaryColor3f(red, green, blue)"},
                {"glSecondaryColor3d", "(DDD)V", "glSecondaryColor3d", "GLSMCurrentAttribs.glSecondaryColor3d(red, green, blue)"},
                {"glSecondaryColor3b", "(BBB)V", "glSecondaryColor3b", "GLSMCurrentAttribs.glSecondaryColor3b(red, green, blue)"},
                {"glSecondaryColor3ub", "(BBB)V", "glSecondaryColor3ub", "GLSMCurrentAttribs.glSecondaryColor3ub(red, green, blue)"},
        };
        for (String[] route : routes) {
            assertTrue(!noopSet.contains("\"" + route[0] + "\""),
                    route[0] + " has a route and must not be listed in the no-op set");
            assertTrue(transformer.contains(
                            "{\"" + route[0] + "\", \"" + route[1] + "\", \"" + route[2] + "\"}"),
                    route[0] + " is in the table-driven route set");
            assertTrue(hint.contains(route[3]),
                    "the hint forwards " + route[0] + " to its GLSM seat");
        }
        assertTrue(!noopSet.contains("\"glAlphaFunc\""),
                "glAlphaFunc has an explicit route and must not be listed in the no-op set");
    }

    /**
     * Raw evaluator + texture-residency family is routed to explicit seats, not
     * dropped into the counted fallback: neither seat nor route existed.
     * Evaluators guard (geometry must not vanish silently); prioritisation is
     * advisory and residency is always true. Source contract as above.
     */
    @Test
    void evaluatorAndResidencyFamilyIsRoutedToExplicitSeats() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        String noopSet = transformer.substring(setStart, setEnd);
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        String draws = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java"));
        String[][] routes = {
                {"glMap1d", "(IDDIILjava/nio/DoubleBuffer;)V", "glMap1d", "GLSMDraws.glMap1d(target"},
                {"nglMap1d", "(IDDIIJ)V", "glMap1dPtr", "GLSMDraws.glMap1d(target"},
                {"glMap1f", "(IFFIILjava/nio/FloatBuffer;)V", "glMap1f", "GLSMDraws.glMap1f(target"},
                {"nglMap1f", "(IFFIIJ)V", "glMap1fPtr", "GLSMDraws.glMap1f(target"},
                {"glMap2d", "(IDDIIDDIILjava/nio/DoubleBuffer;)V", "glMap2d", "GLSMDraws.glMap2d(target"},
                {"nglMap2d", "(IDDIIDDIIJ)V", "glMap2dPtr", "GLSMDraws.glMap2d(target"},
                {"glMap2f", "(IFFIIFFIILjava/nio/FloatBuffer;)V", "glMap2f", "GLSMDraws.glMap2f(target"},
                {"nglMap2f", "(IFFIIFFIIJ)V", "glMap2fPtr", "GLSMDraws.glMap2f(target"},
                {"glMapGrid1d", "(IDD)V", "glMapGrid1d", "GLSMDraws.glMapGrid1d(un"},
                {"glMapGrid1f", "(IFF)V", "glMapGrid1f", "GLSMDraws.glMapGrid1f(un"},
                {"glMapGrid2d", "(IDDIDD)V", "glMapGrid2d", "GLSMDraws.glMapGrid2d(un"},
                {"glMapGrid2f", "(IFFIFF)V", "glMapGrid2f", "GLSMDraws.glMapGrid2f(un"},
                {"glEvalCoord1d", "(D)V", "glEvalCoord1d", "GLSMDraws.glEvalCoord1d(u)"},
                {"glEvalCoord1f", "(F)V", "glEvalCoord1f", "GLSMDraws.glEvalCoord1f(u)"},
                {"glEvalCoord1dv", "(Ljava/nio/DoubleBuffer;)V", "glEvalCoord1dv", "GLSMDraws.glEvalCoord1d(u =="},
                {"nglEvalCoord1dv", "(J)V", "glEvalCoord1dvPtr", "GLSMDraws.glEvalCoord1d(0.0)"},
                {"glEvalCoord1fv", "(Ljava/nio/FloatBuffer;)V", "glEvalCoord1fv", "GLSMDraws.glEvalCoord1f(u =="},
                {"nglEvalCoord1fv", "(J)V", "glEvalCoord1fvPtr", "GLSMDraws.glEvalCoord1f(0.0f)"},
                {"glEvalCoord2d", "(DD)V", "glEvalCoord2d", "GLSMDraws.glEvalCoord2d(u, v)"},
                {"glEvalCoord2f", "(FF)V", "glEvalCoord2f", "GLSMDraws.glEvalCoord2f(u, v)"},
                {"glEvalCoord2dv", "(Ljava/nio/DoubleBuffer;)V", "glEvalCoord2dv", "GLSMDraws.glEvalCoord2d(0.0, 0.0)"},
                {"nglEvalCoord2dv", "(J)V", "glEvalCoord2dvPtr", "GLSMDraws.glEvalCoord2d(0.0, 0.0)"},
                {"glEvalCoord2fv", "(Ljava/nio/FloatBuffer;)V", "glEvalCoord2fv", "GLSMDraws.glEvalCoord2f(0.0f, 0.0f)"},
                {"nglEvalCoord2fv", "(J)V", "glEvalCoord2fvPtr", "GLSMDraws.glEvalCoord2f(0.0f, 0.0f)"},
                {"glEvalMesh1", "(III)V", "glEvalMesh1", "GLSMDraws.glEvalMesh1(mode"},
                {"glEvalMesh2", "(IIIII)V", "glEvalMesh2", "GLSMDraws.glEvalMesh2(mode"},
                {"glEvalPoint1", "(I)V", "glEvalPoint1", "GLSMDraws.glEvalPoint1(i)"},
                {"glEvalPoint2", "(II)V", "glEvalPoint2", "GLSMDraws.glEvalPoint2(i, j)"},
                {"glPrioritizeTextures", "(Ljava/nio/IntBuffer;Ljava/nio/FloatBuffer;)V",
                        "glPrioritizeTextures", "GLSMDraws.glPrioritizeTextures(textures"},
                {"nglPrioritizeTextures", "(IJJ)V", "glPrioritizeTexturesPtr",
                        "GLSMDraws.glPrioritizeTextures(null, null)"},
                {"glAreTexturesResident", "(Ljava/nio/IntBuffer;Ljava/nio/ByteBuffer;)Z",
                        "glAreTexturesResident", "GLSMDraws.glAreTexturesResident(textures"},
                {"nglAreTexturesResident", "(IJJ)Z", "glAreTexturesResidentPtr", "memPutByte(residences"},
        };
        for (String[] route : routes) {
            assertTrue(!noopSet.contains("\"" + route[0] + "\""),
                    route[0] + " has a route and must not be listed in the no-op set");
            assertTrue(transformer.contains(
                            "{\"" + route[0] + "\", \"" + route[1] + "\", \"" + route[2] + "\"}"),
                    route[0] + " is in the table-driven route set");
            assertTrue(hint.contains(route[3]),
                    "the hint forwards " + route[0] + " to its GLSM seat");
        }
        assertTrue(draws.contains("guardUnsupportedFFP(\"glEvalMesh1\", EVALUATOR_MSG)"),
                "the evaluator seat guards instead of silently dropping geometry");
        assertTrue(draws.contains("public static boolean glAreTexturesResident"),
                "the residency seat exists and answers true");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        Path fromForgeModule = Paths.get(repoRelative.substring("forge122/".length()));
        if (Files.exists(fromForgeModule)) {
            return fromForgeModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
