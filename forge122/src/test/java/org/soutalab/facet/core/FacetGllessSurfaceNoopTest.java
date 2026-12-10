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
    void rawSamplerAndStateSettersAreRoutedToTheirSeatsNotCountedAsNoops() throws IOException {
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
                {"glDrawBuffer", "(I)V", "GLSMFramebuffer.glDrawBuffer(mode)"},
                {"glReadBuffer", "(I)V", "GLSMFramebuffer.glReadBuffer(mode)"},
                {"glLogicOp", "(I)V", "GLSMBlend.glLogicOp(opcode)"},
                {"glHint", "(II)V", "GLSMRasterizer.glHint(target, mode)"},
                {"glPrimitiveRestartIndex", "(I)V", "GLSMDraws.glPrimitiveRestartIndex(index)"},
                {"glDepthRange", "(DD)V", "GLSMDepthStencilAlpha.glDepthRange(near, far)"},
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
                // e139 (q-1215 remainder): the short/int widths and every buffer spelling.
                {"glSecondaryColor3s", "(SSS)V", "glSecondaryColor3s", "GLSMCurrentAttribs.glSecondaryColor3s(red, green, blue)"},
                {"glSecondaryColor3us", "(SSS)V", "glSecondaryColor3us", "GLSMCurrentAttribs.glSecondaryColor3us(red, green, blue)"},
                {"glSecondaryColor3i", "(III)V", "glSecondaryColor3i", "GLSMCurrentAttribs.glSecondaryColor3i(red, green, blue)"},
                {"glSecondaryColor3ui", "(III)V", "glSecondaryColor3ui", "GLSMCurrentAttribs.glSecondaryColor3ui(red, green, blue)"},
                {"nglSecondaryColor3bv", "(J)V", "glSecondaryColor3bv", "glSecondaryColor3b(org.lwjgl.system.MemoryUtil.memGetByte(address),"},
                {"glSecondaryColor3bv", "(J)V", "glSecondaryColor3bv", "glSecondaryColor3b(org.lwjgl.system.MemoryUtil.memGetByte(address),"},
                {"nglSecondaryColor3sv", "(J)V", "glSecondaryColor3sv", "glSecondaryColor3s(org.lwjgl.system.MemoryUtil.memGetShort(address),"},
                {"glSecondaryColor3sv", "(J)V", "glSecondaryColor3sv", "glSecondaryColor3s(org.lwjgl.system.MemoryUtil.memGetShort(address),"},
                {"nglSecondaryColor3iv", "(J)V", "glSecondaryColor3iv", "glSecondaryColor3i(org.lwjgl.system.MemoryUtil.memGetInt(address),"},
                {"glSecondaryColor3iv", "(J)V", "glSecondaryColor3iv", "glSecondaryColor3i(org.lwjgl.system.MemoryUtil.memGetInt(address),"},
                {"nglSecondaryColor3fv", "(J)V", "glSecondaryColor3fv", "glSecondaryColor3f(org.lwjgl.system.MemoryUtil.memGetFloat(address),"},
                {"glSecondaryColor3fv", "(J)V", "glSecondaryColor3fv", "glSecondaryColor3f(org.lwjgl.system.MemoryUtil.memGetFloat(address),"},
                {"nglSecondaryColor3dv", "(J)V", "glSecondaryColor3dv", "glSecondaryColor3d(org.lwjgl.system.MemoryUtil.memGetDouble(address),"},
                {"glSecondaryColor3dv", "(J)V", "glSecondaryColor3dv", "glSecondaryColor3d(org.lwjgl.system.MemoryUtil.memGetDouble(address),"},
                {"nglSecondaryColor3ubv", "(J)V", "glSecondaryColor3ubv", "glSecondaryColor3ub(org.lwjgl.system.MemoryUtil.memGetByte(address),"},
                {"glSecondaryColor3ubv", "(J)V", "glSecondaryColor3ubv", "glSecondaryColor3ub(org.lwjgl.system.MemoryUtil.memGetByte(address),"},
                {"nglSecondaryColor3usv", "(J)V", "glSecondaryColor3usv", "glSecondaryColor3us(org.lwjgl.system.MemoryUtil.memGetShort(address),"},
                {"glSecondaryColor3usv", "(J)V", "glSecondaryColor3usv", "glSecondaryColor3us(org.lwjgl.system.MemoryUtil.memGetShort(address),"},
                {"nglSecondaryColor3uiv", "(J)V", "glSecondaryColor3uiv", "glSecondaryColor3ui(org.lwjgl.system.MemoryUtil.memGetInt(address),"},
                {"glSecondaryColor3uiv", "(J)V", "glSecondaryColor3uiv", "glSecondaryColor3ui(org.lwjgl.system.MemoryUtil.memGetInt(address),"},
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
     * Raw framebuffer attachment/blit remainder (e174 census): only glFramebufferTexture2D was
     * routed, so layered/1D/3D and renderbuffer attachments plus glBlitFramebuffer are routed to
     * their GLSMFramebuffer seats, not counted as no-ops. Source contract, same classpath reason
     * as the compile route above.
     */
    @Test
    void rawFramebufferAttachmentAndBlitAreRoutedToTheirSeatsNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        String noopSet = transformer.substring(setStart, setEnd);
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        String[][] routes = {
                {"glFramebufferTexture", "(IIII)V",
                        "GLSMFramebuffer.glFramebufferTexture(target, attachment, texture, level)"},
                {"glFramebufferTexture1D", "(IIIII)V",
                        "GLSMFramebuffer.glFramebufferTexture1D(target, attachment, textarget, texture, level)"},
                {"glFramebufferTexture3D", "(IIIIII)V", "GLSMFramebuffer.glFramebufferTexture3D(target, attachment"},
                {"glFramebufferTextureLayer", "(IIIII)V",
                        "GLSMFramebuffer.glFramebufferTextureLayer(target, attachment, texture, level, layer)"},
                {"glFramebufferTextureFace", "(IIIII)V",
                        "GLSMFramebuffer.glFramebufferTextureFace(target, attachment, texture, level, face)"},
                {"glFramebufferRenderbuffer", "(IIII)V",
                        "GLSMFramebuffer.glFramebufferRenderbuffer(target, attachment, renderbuffertarget"},
                {"glBlitFramebuffer", "(IIIIIIIIII)V", "GLSMFramebuffer.glBlitFramebuffer(srcX0, srcY0"},
        };
        for (String[] route : routes) {
            assertTrue(!noopSet.contains("\"" + route[0] + "\""),
                    route[0] + " has a route and must not be listed in the no-op set");
            assertTrue(transformer.contains("\"" + route[0] + "\".equals(name)")
                            && transformer.contains("\"ngl" + route[0].substring(2) + "\".equals(name)")
                            && transformer.contains("\"" + route[1] + "\""),
                    route[0] + " raw route carries the ngl spelling and its descriptor");
            assertTrue(hint.contains(route[2]),
                    "the hint forwards " + route[0] + " to its GLSMFramebuffer seat");
        }
    }

    /**
     * Raw tex-gen / clip-plane queries are routed to their seats, not dropped into the
     * counted fallback: seats existed, no raw route reached them (e190 census). Source
     * contract for the same classpath reason as above.
     */
    @Test
    void texGenAndClipPlaneQueriesAreRoutedToTheirSeats() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        String[][] routes = {
                {"glGetTexGeniv", "(IIJ)V", "glGetTexGenInt"},
                {"nglGetTexGeniv", "(IIJ)V", "glGetTexGenInt"},
                {"glGetTexGenfv", "(IIJ)V", "glGetTexGenFloats"},
                {"nglGetTexGenfv", "(IIJ)V", "glGetTexGenFloats"},
                {"glGetTexGendv", "(IIJ)V", "glGetTexGenDoubles"},
                {"nglGetTexGendv", "(IIJ)V", "glGetTexGenDoubles"},
                {"glGetClipPlane", "(IJ)V", "glGetClipPlanePtr"},
                {"nglGetClipPlane", "(IJ)V", "glGetClipPlanePtr"},
        };
        for (String[] route : routes) {
            assertTrue(transformer.contains(
                            "{\"" + route[0] + "\", \"" + route[1] + "\", \"" + route[2] + "\"}"),
                    route[0] + " must be routed to " + route[2]);
            assertTrue(hint.contains("void " + route[2] + "("),
                    "hint seat " + route[2] + " must exist");
        }
        assertTrue(hint.contains("GLSMTexEnvGen.glGetTexGen(coord, pname,"),
                "tex-gen queries must answer from the GLSMTexEnvGen seat");
        assertTrue(hint.contains("GLSMRasterizer.glGetClipPlane(plane,"),
                "clip-plane query must answer from the GLSMRasterizer seat");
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

    /**
     * Raw KHR_debug / GL43 debug family (e185 census): object labels, debug groups and
     * debug messages are routed to their GLSMDraws seats, not counted as no-ops.
     * Source contract, same classpath reason as the compile route above.
     */
    @Test
    void debugFamilyIsRoutedToItsSeatsNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        String noopSet = transformer.substring(setStart, setEnd);
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        String[][] routes = {
                {"glObjectLabel", "(IILjava/lang/CharSequence;)V", "glObjectLabel",
                        "GLSMDraws.glObjectLabel(identifier, name, label)"},
                {"glObjectLabel", "(IILjava/nio/ByteBuffer;)V", "glObjectLabel",
                        "GLSMDraws.glObjectLabel(identifier, name, label)"},
                {"nglObjectLabel", "(IIIJ)V", "glObjectLabelPtr",
                        "GLSMDraws.glObjectLabel(identifier, name, label)"},
                {"glPushDebugGroup", "(IILjava/lang/CharSequence;)V", "glPushDebugGroup",
                        "GLSMDraws.glPushDebugGroup(source, id, message)"},
                {"nglPushDebugGroup", "(IIIJ)V", "glPushDebugGroupPtr",
                        "GLSMDraws.glPushDebugGroup(source, id, message)"},
                {"glPopDebugGroup", "()V", "glPopDebugGroup",
                        "GLSMDraws.glPopDebugGroup()"},
                {"glDebugMessageInsert", "(IIIILjava/lang/CharSequence;)V", "glDebugMessageInsert",
                        "GLSMDraws.glDebugMessageInsert(source, type, id, severity, buf)"},
                {"nglDebugMessageInsertARB", "(IIIIIJ)V", "glDebugMessageInsertPtr",
                        "GLSMDraws.glDebugMessageInsert(source, type, id, severity, buf)"},
                {"glDebugMessageControl", "(IIILjava/nio/IntBuffer;Z)V", "glDebugMessageControl",
                        "GLSMDraws.glDebugMessageControl("},
                {"glDebugMessageControl", "(III[IZ)V", "glDebugMessageControl",
                        "GLSMDraws.glDebugMessageControl("},
                {"nglDebugMessageControlARB", "(IIIIJZ)V", "glDebugMessageControlPtr",
                        "GLSMDraws.glDebugMessageControl("},
        };
        for (String[] route : routes) {
            assertTrue(!noopSet.contains("\"" + route[0] + "\""),
                    route[0] + " has a route and must not be listed in the no-op set");
            assertTrue(transformer.contains("{\"" + route[0] + "\", \"" + route[1]
                            + "\", \"" + route[2] + "\"}"),
                    route[0] + " is routed in the default-return table");
            assertTrue(hint.contains(route[3]),
                    "the hint forwards " + route[0] + " to its GLSM seat");
        }
    }

    /** Raw glDepthRange/glDepthRangef route to their GLSM seat, not the no-op set (e113). */

    /**
     * e222 (q-1226): the vector and integer spellings of the generic-attribute family route
     * to the GLSMCurrentAttribs seat through the hint's readers; before this they fell into
     * the counted fallback and a constant attribute set through them never landed. Source
     * contract for the same classpath reason as the secondary-colour test above.
     */
    @Test
    void vertexAttribVectorAndIntegerFormsAreRoutedToTheirSeat() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        String[] vectorForms = {
                "glVertexAttrib1sv", "glVertexAttrib1fv", "glVertexAttrib1dv",
                "glVertexAttrib2sv", "glVertexAttrib2fv", "glVertexAttrib2dv",
                "glVertexAttrib3sv", "glVertexAttrib3fv", "glVertexAttrib3dv",
                "glVertexAttrib4sv", "glVertexAttrib4fv", "glVertexAttrib4dv",
                "glVertexAttrib4bv", "glVertexAttrib4iv", "glVertexAttrib4ubv",
                "glVertexAttrib4usv", "glVertexAttrib4uiv",
                "glVertexAttrib4Nbv", "glVertexAttrib4Nsv", "glVertexAttrib4Niv",
                "glVertexAttrib4Nubv", "glVertexAttrib4Nusv", "glVertexAttrib4Nuiv",
                "glVertexAttribI1iv", "glVertexAttribI2iv", "glVertexAttribI3iv", "glVertexAttribI4iv",
                "glVertexAttribI1uiv", "glVertexAttribI2uiv", "glVertexAttribI3uiv", "glVertexAttribI4uiv",
        };
        for (String name : vectorForms) {
            assertTrue(transformer.contains("{\"" + name + "\", \"(IJ)V\", \"" + name + "\"}"),
                    name + " plain pointer spelling is routed");
            assertTrue(transformer.contains("{\"n" + name + "\", \"(IJ)V\", \"" + name + "\"}"),
                    name + " LWJGL ngl spelling is routed");
            assertTrue(hint.contains("public static void " + name + "(int index, long address)"),
                    name + " has a hint reader");
        }
        String[][] integerForms = {
                {"glVertexAttribI1i", "(II)V"}, {"glVertexAttribI2i", "(III)V"},
                {"glVertexAttribI3i", "(IIII)V"}, {"glVertexAttribI4i", "(IIIII)V"},
                {"glVertexAttribI1ui", "(II)V"}, {"glVertexAttribI2ui", "(III)V"},
                {"glVertexAttribI3ui", "(IIII)V"}, {"glVertexAttribI4ui", "(IIIII)V"},
        };
        for (String[] form : integerForms) {
            assertTrue(transformer.contains(
                            "{\"" + form[0] + "\", \"" + form[1] + "\", \"" + form[0] + "\"}"),
                    form[0] + " is routed");
            assertTrue(hint.contains("public static void " + form[0] + "(int index, int v0"),
                    form[0] + " has a hint entry");
        }
        assertTrue(hint.contains("GLSMCurrentAttribs.glVertexAttrib4f(index, v0, v1, v2, v3)"),
                "the fill funnels into the seat's 4f write");
        assertTrue(hint.contains("ATTRIB_NUBYTE"), "normalised spellings keep their scale rule");
    }

    @Test
    void rawDepthRangeIsRoutedToItsSeatNotCountedAsNoop() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        String noopSet = transformer.substring(setStart, setEnd);
        assertTrue(!noopSet.contains("\"glDepthRange\""),
                "glDepthRange has a route and must not be listed in the no-op set");
        assertTrue(transformer.contains("{\"glDepthRange\", \"(DD)V\", \"glDepthRange\"}"),
                "the route table carries glDepthRange");
        assertTrue(transformer.contains("{\"glDepthRangef\", \"(FF)V\", \"glDepthRangef\"}"),
                "the route table carries glDepthRangef");
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        assertTrue(hint.contains("GLSMDepthStencilAlpha.glDepthRange(near, far);"),
                "the hint delegates the depth range to its GLSM seat");
    }

    /**
     * Raw pixel/accumulation remainder and compiled-vertex-array lock are routed to
     * GLSMDraws guard seats, not dropped into the counted fallback: neither seat nor
     * route existed, so these GL11 names vanished silently where glAccum at least
     * warns once. Source contract for the same classpath reason as above.
     */
    @Test
    void pixelAccumRemainderIsRoutedToGuardSeatsNotCountedAsNoops() throws IOException {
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
                {"glClearAccum", "(FFFF)V", "glClearAccum",
                        "GLSMDraws.glClearAccum(red, green, blue, alpha)"},
                {"glPixelZoom", "(FF)V", "glPixelZoom", "GLSMDraws.glPixelZoom(xfactor, yfactor)"},
                {"glPixelMapfv", "(IIJ)V", "glPixelMapfv", "GLSMDraws.glPixelMapfv(map, mapsize, values)"},
                {"nglPixelMapfv", "(IIJ)V", "glPixelMapfv", "GLSMDraws.glPixelMapfv(map, mapsize, values)"},
                {"glPixelMapuiv", "(IIJ)V", "glPixelMapuiv", "GLSMDraws.glPixelMapuiv(map, mapsize, values)"},
                {"nglPixelMapuiv", "(IIJ)V", "glPixelMapuiv", "GLSMDraws.glPixelMapuiv(map, mapsize, values)"},
                {"glPixelMapusv", "(IIJ)V", "glPixelMapusv", "GLSMDraws.glPixelMapusv(map, mapsize, values)"},
                {"nglPixelMapusv", "(IIJ)V", "glPixelMapusv", "GLSMDraws.glPixelMapusv(map, mapsize, values)"},
                {"glCopyPixels", "(IIIII)V", "glCopyPixels",
                        "GLSMDraws.glCopyPixels(x, y, width, height, type)"},
                {"glDrawPixels", "(IIIIJ)V", "glDrawPixels",
                        "GLSMDraws.glDrawPixels(width, height, format, type, pixels)"},
                {"nglDrawPixels", "(IIIIJ)V", "glDrawPixels",
                        "GLSMDraws.glDrawPixels(width, height, format, type, pixels)"},
                {"glBitmap", "(IIFFFFJ)V", "glBitmap",
                        "GLSMDraws.glBitmap(width, height, xorig, yorig, xmove, ymove, bitmap)"},
                {"nglBitmap", "(IIFFFFJ)V", "glBitmap",
                        "GLSMDraws.glBitmap(width, height, xorig, yorig, xmove, ymove, bitmap)"},
                {"glLockArraysEXT", "(II)V", "glLockArraysEXT", "GLSMDraws.glLockArraysEXT(first, count)"},
                {"glUnlockArraysEXT", "()V", "glUnlockArraysEXT", "GLSMDraws.glUnlockArraysEXT()"},
        };
        for (String[] route : routes) {
            assertTrue(!noopSet.contains("\"" + route[0] + "\""),
                    route[0] + " has a route and must not be listed in the no-op set");
            assertTrue(transformer.contains(
                            "{\"" + route[0] + "\", \"" + route[1] + "\", \"" + route[2] + "\"}"),
                    route[0] + " is in the table-driven route set");
            assertTrue(hint.contains(route[3]),
                    "the hint forwards " + route[0] + " to its GLSM seat");
            assertTrue(draws.contains("public static void " + route[2] + "("),
                    "the GLSMDraws guard seat for " + route[0] + " exists");
        }
    }

    @Test
    void indexedArrayVectorFormsRouteToTheIndexedSeats() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        for (String row : new String[] {
                "{\"glViewportIndexedv\", \"(ILjava/nio/FloatBuffer;)V\", \"glViewportIndexedv\"}",
                "{\"nglViewportIndexedv\", \"(IJ)V\", \"glViewportIndexedvPtr\"}",
                "{\"glViewportArrayv\", \"(ILjava/nio/FloatBuffer;)V\", \"glViewportArrayv\"}",
                "{\"nglViewportArrayv\", \"(IIJ)V\", \"glViewportArrayvPtr\"}",
                "{\"glScissorIndexedv\", \"(ILjava/nio/IntBuffer;)V\", \"glScissorIndexedv\"}",
                "{\"nglScissorIndexedv\", \"(IJ)V\", \"glScissorIndexedvPtr\"}",
                "{\"glScissorArrayv\", \"(ILjava/nio/IntBuffer;)V\", \"glScissorArrayv\"}",
                "{\"nglScissorArrayv\", \"(IIJ)V\", \"glScissorArrayvPtr\"}",
                "{\"glDepthRangeArrayv\", \"(ILjava/nio/DoubleBuffer;)V\", \"glDepthRangeArrayv\"}",
                "{\"nglDepthRangeArrayv\", \"(IIJ)V\", \"glDepthRangeArrayvPtr\"}"}) {
            assertTrue(transformer.contains(row), "table route exists: " + row);
        }
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        assertTrue(hint.contains("glViewportIndexedvPtr(first + i, v + 16L * i);"),
                "array viewports forward element-wise to the indexed seat");
        assertTrue(hint.contains("glScissorIndexedvPtr(first + i, v + 16L * i);"),
                "array scissor boxes forward element-wise to the indexed seat");
        assertTrue(hint.contains("glDepthRangeIndexed(first + i,"),
                "array depth ranges forward element-wise to the indexed seat");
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

    /**
     * glIndex-family/glFogCoord-family are routed to their GLSM seats and glRasterPos-family to the guard refusal, not
     * answered by the no-op set (e106): a mod setting the current index or fog coordinate raw had the
     * value dropped, so the matching query kept answering the initial value, and a raw raster position
     * vanished instead of receiving the refusal the mirrored path gives.
     */
    /**
     * glArrayElement is routed to the GLSMDraws seat, which emits the vertex from the enabled
     * client arrays through ImmediateModeRecorder.arrayElement (e200): unrouted, the raw call
     * was a counted fallback and every vertex a mod emitted this way vanished. Source contract
     * for the same classpath reason as the routes above.
     */
    @Test
    void arrayElementIsRoutedToItsSeatNotCountedAsNoop() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        assertTrue(transformer.contains("{\"glArrayElement\", \"(I)V\", \"glArrayElement\"}"),
                "route row exists");
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        assertTrue(hint.contains("org.soutalab.facet.glcompat.GLSMDraws.glArrayElement(index);"),
                "the hint forwards glArrayElement to its GLSM seat");
        String seat = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java"));
        assertTrue(seat.contains("ImmediateModeRecorder.arrayElement(index);"),
                "the seat emits through the recorder's client-array reader");
    }

    @Test
    void indexFogCoordAndRasterPosAreRoutedNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        String noopSet = transformer.substring(setStart, setEnd);
        for (String name : new String[]{"glIndexd", "glIndexf", "glIndexi", "glIndexs", "glFogCoordf",
                "glRasterPos2i", "glRasterPos4f"}) {
            assertTrue(!noopSet.contains("\"" + name + "\""),
                    name + " has a route and must not be listed in the no-op set");
        }
        for (String route : new String[]{"{\"glIndexd\", \"(D)V\", \"glIndexd\"}",
                "{\"glIndexf\", \"(F)V\", \"glIndexf\"}",
                "{\"glIndexi\", \"(I)V\", \"glIndexi\"}",
                "{\"glIndexs\", \"(S)V\", \"glIndexs\"}",
                "{\"glIndexub\", \"(B)V\", \"glIndexub\"}",
                "{\"glFogCoordf\", \"(F)V\", \"glFogCoordf\"}",
                "{\"glFogCoordd\", \"(D)V\", \"glFogCoordd\"}",
                "{\"nglFogCoordfv\", \"(J)V\", \"glFogCoordfv\"}",
                "{\"nglIndexiv\", \"(J)V\", \"glIndexiv\"}",
                "{\"nglIndexubv\", \"(J)V\", \"glIndexubv\"}",
                "{\"glRasterPos2i\", \"(II)V\", \"glRasterPos2i\"}",
                "{\"glRasterPos4f\", \"(FFFF)V\", \"glRasterPos4f\"}"}) {
            assertTrue(transformer.contains(route), "route row exists: " + route);
        }
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        assertTrue(hint.contains("org.soutalab.facet.glcompat.GLSMCurrentAttribs.glIndexf(index);"),
                "the hint delegates the index setters to the GLSM seat");
        assertTrue(hint.contains("org.soutalab.facet.glcompat.GLSMCurrentAttribs.glFogCoordf(coord);"),
                "the hint delegates the fog-coordinate setters to the GLSM seat");
        assertTrue(hint.contains("org.soutalab.facet.glcompat.GLSMDraws.glRasterPos2i(x, y);"),
                "the hint delegates raster positions to the guard seat");
    }

    /**
     * Transform-feedback / program-pipeline verbs are routed to their guard seats, not
     * counted away (e205): gen/create/delete/is had generic routes, but the verbs that
     * use the objects had no seat, so a raw capture or pipeline draw vanished silently.
     */
    @Test
    void transformFeedbackAndPipelineVerbsAreRoutedNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        for (String route : new String[]{"{\"glBindTransformFeedback\", \"(II)V\", \"glBindTransformFeedback\"}",
                "{\"glBeginTransformFeedback\", \"(I)V\", \"glBeginTransformFeedback\"}",
                "{\"glEndTransformFeedback\", \"()V\", \"glEndTransformFeedback\"}",
                "{\"glPauseTransformFeedback\", \"()V\", \"glPauseTransformFeedback\"}",
                "{\"glResumeTransformFeedback\", \"()V\", \"glResumeTransformFeedback\"}",
                "{\"glDrawTransformFeedback\", \"(II)V\", \"glDrawTransformFeedback\"}",
                "{\"glDrawTransformFeedbackStream\", \"(III)V\", \"glDrawTransformFeedbackStream\"}",
                "{\"glDrawTransformFeedbackInstanced\", \"(III)V\", \"glDrawTransformFeedbackInstanced\"}",
                "{\"glDrawTransformFeedbackStreamInstanced\", \"(IIII)V\", \"glDrawTransformFeedbackStreamInstanced\"}",
                "{\"glBindProgramPipeline\", \"(I)V\", \"glBindProgramPipeline\"}",
                "{\"glUseProgramStages\", \"(III)V\", \"glUseProgramStages\"}",
                "{\"glActiveShaderProgram\", \"(II)V\", \"glActiveShaderProgram\"}",
                "{\"glValidateProgramPipeline\", \"(I)V\", \"glValidateProgramPipeline\"}"}) {
            assertTrue(transformer.contains(route), "route row exists: " + route);
        }
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        assertTrue(hint.contains("org.soutalab.facet.glcompat.GLSMDraws.glBeginTransformFeedback(primitiveMode);"),
                "the hint delegates transform-feedback capture to the guard seat");
        assertTrue(hint.contains("org.soutalab.facet.glcompat.GLSMDraws.glUseProgramStages(pipeline, stages, program);"),
                "the hint delegates program-pipeline stages to the guard seat");
    }

    /**
     * The raw lighting scalar setters and glShadeModel (e99) are routed to their GLSM
     * seats, not counted as no-ops: each seat and capture route already existed, only
     * the transformer's raw route was missing. Source contract for the same classpath
     * reason as the compile route above.
     */
    @Test
    void rawLightingScalarsAreRoutedToTheirSeatsNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        String noopSet = transformer.substring(setStart, setEnd);
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        String[][] routes = {
                {"glLightf", "(IIF)V", "GLSMLighting.glLightf(light, pname, param)"},
                {"glLighti", "(III)V", "GLSMLighting.glLighti(light, pname, param)"},
                {"glLightModelf", "(IF)V", "GLSMLighting.glLightModelf(pname, param)"},
                {"glLightModeli", "(II)V", "GLSMLighting.glLightModeli(pname, param)"},
                {"glColorMaterial", "(II)V", "GLSMLighting.glColorMaterial(face, mode)"},
                {"glMaterialf", "(IIF)V", "GLSMLighting.glMaterialf(face, pname, param)"},
                {"glMateriali", "(III)V", "GLSMLighting.glMateriali(face, pname, param)"},
                {"glShadeModel", "(I)V", "GLSMRasterizer.glShadeModel(mode)"},
                {"glLineStipple", "(IS)V", "GLSMRasterizer.glLineStipple(factor, pattern)"},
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
        assertTrue(!noopSet.contains("\"glAlphaFunc\""),
                "glAlphaFunc has an explicit route and must not be listed in the no-op set");
    }

    /**
     * DSA program-addressed uniforms are routed to the named program's seat,
     * not counted away (e231): scalar, vector, matrix (incl. non-square) and
     * the glGetProgramUniform readback all reach GLSMPrograms, which writes
     * the named program's block whether or not it is bound.
     */
    @Test
    void programUniformFamilyIsRoutedToItsSeatNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        for (String route : new String[]{
                "MOD_PROGRAM_UNIFORM_SCALAR",
                "MOD_PROGRAM_UNIFORM_VECTOR",
                "MOD_PROGRAM_UNIFORM_MATRIX",
                "\"glProgramUniform\" + n",
                "name.endsWith(\"glGetProgramUniformfv\")",
                "name.endsWith(\"glGetProgramUniformiv\")"}) {
            assertTrue(transformer.contains(route), "route exists: " + route);
        }
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        for (String forward : new String[]{
                "GLSMPrograms.glProgramUniform1f(program, location, x);",
                "GLSMPrograms.glProgramUniform4i(program, location, x, y, z, w);",
                "GLSMPrograms.glProgramUniformMatrix(",
                "GLSMPrograms.glGetProgramUniformfv(",
                "GLSMPrograms.glGetProgramUniformiv("}) {
            assertTrue(hint.contains(forward), "the hint forwards: " + forward);
        }
        String store = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java"));
        assertTrue(store.contains("public void programUniform1f(int program, int location, float v0)"),
                "the store seats program-addressed writes on the named program");
        assertTrue(store.contains("putSamplerOrInts(this.programs.get(program), location, new int[] {v0});"),
                "a program-addressed 1i seats sampler units on the named program");
    }
    /**
     * Raw program-lifecycle remainder (e170 census): deleteShader/detach/validate/
     * programParameteri and attrib/frag-data location bindings are routed to their
     * GLSMPrograms seats, not counted as no-ops. Source contract, same classpath
     * reason as the compile route above.
     */
    @Test
    void programLifecycleRemainderIsRoutedToItsSeatsNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        String noopSet = transformer.substring(setStart, setEnd);
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        String[][] routes = {
                {"glDeleteShader", "(I)V", "glDeleteShader", "GLSMPrograms.glDeleteShader(shader)"},
                {"glDetachShader", "(II)V", "glDetachShader", "GLSMPrograms.glDetachShader(program, shader)"},
                {"glValidateProgram", "(I)V", "glValidateProgram", "GLSMPrograms.glValidateProgram(program)"},
                {"glProgramParameteri", "(III)V", "glProgramParameteri",
                        "GLSMPrograms.glProgramParameteri(program, pname, value)"},
                {"glBindAttribLocation", "(IILjava/lang/CharSequence;)V", "glBindAttribLocation",
                        "GLSMPrograms.glBindAttribLocation(program, index, name)"},
                {"nglBindAttribLocation", "(IIJ)V", "glBindAttribLocationPtr",
                        "GLSMPrograms.glBindAttribLocation(program, index,"},
                {"glBindAttribLocationARB", "(IILjava/lang/CharSequence;)V", "glBindAttribLocation",
                        "GLSMPrograms.glBindAttribLocation(program, index, name)"},
                {"nglBindAttribLocationARB", "(IIJ)V", "glBindAttribLocationPtr",
                        "GLSMPrograms.glBindAttribLocation(program, index,"},
                {"glBindFragDataLocation", "(IILjava/lang/CharSequence;)V", "glBindFragDataLocation",
                        "GLSMPrograms.glBindFragDataLocation(program, colorNumber, name)"},
                {"nglBindFragDataLocation", "(IIJ)V", "glBindFragDataLocationPtr",
                        "GLSMPrograms.glBindFragDataLocation(program, colorNumber,"},
        };
        for (String[] route : routes) {
            assertTrue(!noopSet.contains("\"" + route[0] + "\""),
                    route[0] + " has a route and must not be listed in the no-op set");
            assertTrue(transformer.contains("name.equals(\"" + route[0] + "\")")
                            && transformer.contains("\"" + route[1] + "\"")
                            && transformer.contains("\"" + route[2] + "\""),
                    route[0] + " is routed in the program route");
            assertTrue(hint.contains(route[3]),
                    "the hint forwards " + route[0] + " to its GLSMPrograms seat");
        }
    }

    /**
     * Raw blit/sync/flush/compressed-sub remainder (e175 census): glBlitFramebuffer,
     * glWaitSync, glFlushMappedBufferRange and the compressed sub-image updates are
     * routed to their GLSM seats, not counted as no-ops. Source contract, same
     * classpath reason as the compile route above.
     */
    @Test
    void blitSyncFlushCompressedSubRemainderIsRoutedToItsSeatsNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        String noopSet = transformer.substring(setStart, setEnd);
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        String[][] routes = {
                {"glBlitFramebuffer", "(IIIIIIIIII)V", "glBlitFramebuffer",
                        "GLSMFramebuffer.glBlitFramebuffer("},
                {"glWaitSync", "(JIJ)V", "glWaitSync", "GLSMBuffers.glWaitSync(sync, flags, timeout)"},
                {"nglWaitSync", "(JIJ)V", "glWaitSync", "GLSMBuffers.glWaitSync(sync, flags, timeout)"},
                {"glFlushMappedBufferRange", "(IJJ)V", "glFlushMappedBufferRange",
                        "GLSMBuffers.glFlushMappedBufferRange(target, offset, length)"},
                {"glCompressedTexSubImage2D", "(IIIIIIIIJ)V", "glCompressedTexSubImage2DPtr",
                        "GLStateManager.glCompressedTexSubImage2D("},
                {"nglCompressedTexSubImage2D", "(IIIIIIIIJ)V", "glCompressedTexSubImage2DPtr",
                        "GLStateManager.glCompressedTexSubImage2D("},
                {"glCompressedTexSubImage3D", "(IIIIIIIIIIJ)V", "glCompressedTexSubImage3DPtr",
                        "GLStateManager.glCompressedTexSubImage3D("},
                {"nglCompressedTexSubImage3D", "(IIIIIIIIIIJ)V", "glCompressedTexSubImage3DPtr",
                        "GLStateManager.glCompressedTexSubImage3D("},
        };
        for (String[] route : routes) {
            assertTrue(!noopSet.contains("\"" + route[0] + "\""),
                    route[0] + " has a route and must not be listed in the no-op set");
            assertTrue(transformer.contains("{\"" + route[0] + "\", \"" + route[1]
                            + "\", \"" + route[2] + "\"}"),
                    route[0] + " is routed in the default-return table");
            assertTrue(hint.contains(route[3]),
                    "the hint forwards " + route[0] + " to its GLSM seat");
        }
    }

    /**
     * Raw multi-bind and copy-tex remainder is routed to its GLSMTextures seats, not dropped
     * into the counted fallback: every seat already existed, only the transformer's raw route
     * was missing. Source contract for the same classpath reason as above.
     */
    @Test
    void multiBindCopyTexRemainderIsRoutedToItsSeatsNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        String noopSet = transformer.substring(setStart, setEnd);
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        String[][] routes = {
                {"glBindSamplers", "(IIJ)V", "glBindSamplers", "GLSMTextures.glBindSamplers(first, count,"},
                {"nglBindSamplers", "(IIJ)V", "glBindSamplers", "GLSMTextures.glBindSamplers(first, count,"},
                {"glBindTextures", "(IIJ)V", "glBindTextures", "GLSMTextures.glBindTextures(first, count,"},
                {"nglBindTextures", "(IIJ)V", "glBindTextures", "GLSMTextures.glBindTextures(first, count,"},
                {"glBindImageTextures", "(IIJ)V", "glBindImageTextures",
                        "GLSMTextures.glBindImageTextures(first, count,"},
                {"nglBindImageTextures", "(IIJ)V", "glBindImageTextures",
                        "GLSMTextures.glBindImageTextures(first, count,"},
                {"glCopyTexImage1D", "(IIIIIII)V", "glCopyTexImage1D", "GLSMTextures.glCopyTexImage1D(target,"},
                {"nglCopyTexImage1D", "(IIIIIII)V", "glCopyTexImage1D", "GLSMTextures.glCopyTexImage1D(target,"},
                {"glCopyTexSubImage1D", "(IIIIII)V", "glCopyTexSubImage1D",
                        "GLSMTextures.glCopyTexSubImage1D(target,"},
                {"nglCopyTexSubImage1D", "(IIIIII)V", "glCopyTexSubImage1D",
                        "GLSMTextures.glCopyTexSubImage1D(target,"},
                {"glCopyTexSubImage3D", "(IIIIIIIII)V", "glCopyTexSubImage3D",
                        "GLSMTextures.glCopyTexSubImage3D(target,"},
                {"nglCopyTexSubImage3D", "(IIIIIIIII)V", "glCopyTexSubImage3D",
                        "GLSMTextures.glCopyTexSubImage3D(target,"},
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
    }

    /**
     * Raw base-vertex draw remainder is routed to its GLSMDraws seats, not dropped into the
     * counted fallback: seats and capture cases already existed, only the raw route was missing.
     */
    @Test
    void baseVertexDrawRemainderIsRoutedToItsSeatsNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        String noopSet = transformer.substring(setStart, setEnd);
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        String[][] routes = {
                {"glDrawRangeElementsBaseVertex", "(IIIILjava/nio/ByteBuffer;I)V",
                        "glDrawRangeElementsBaseVertex", "drawRangeElementsBaseVertexRoute(mode, start,"},
                {"nglDrawRangeElementsBaseVertex", "(IIIIIJI)V",
                        "glDrawRangeElementsBaseVertex", "drawRangeElementsBaseVertexRoute(mode, start,"},
                {"glMultiDrawElementsBaseVertex",
                        "(ILjava/nio/IntBuffer;ILorg/lwjgl/PointerBuffer;Ljava/nio/IntBuffer;)V",
                        "glMultiDrawElementsBaseVertex", "multiDrawElementsBaseVertexRoute(mode, counts,"},
                {"nglMultiDrawElementsBaseVertex", "(IJIJIJ)V",
                        "glMultiDrawElementsBaseVertex", "multiDrawElementsBaseVertexRoute(mode, counts,"},
        };
        for (String[] route : routes) {
            assertTrue(!noopSet.contains("\"" + route[0] + "\""),
                    route[0] + " has a route and must not be listed in the no-op set");
            assertTrue(transformer.contains(
                            "{\"" + route[0] + "\", \"" + route[1] + "\", \"" + route[2] + "\"}"),
                    route[0] + " is in the table-driven route set");
            assertTrue(hint.contains(route[3]),
                    "the hint forwards " + route[0] + " to its capture route");
        }
    }

    @Test
    void indexedArrayVectorFormsRouteToTheIndexedSeats() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        for (String row : new String[] {
                "{\"glViewportIndexedv\", \"(ILjava/nio/FloatBuffer;)V\", \"glViewportIndexedv\"}",
                "{\"nglViewportIndexedv\", \"(IJ)V\", \"glViewportIndexedvPtr\"}",
                "{\"glViewportArrayv\", \"(ILjava/nio/FloatBuffer;)V\", \"glViewportArrayv\"}",
                "{\"nglViewportArrayv\", \"(IIJ)V\", \"glViewportArrayvPtr\"}",
                "{\"glScissorIndexedv\", \"(ILjava/nio/IntBuffer;)V\", \"glScissorIndexedv\"}",
                "{\"nglScissorIndexedv\", \"(IJ)V\", \"glScissorIndexedvPtr\"}",
                "{\"glScissorArrayv\", \"(ILjava/nio/IntBuffer;)V\", \"glScissorArrayv\"}",
                "{\"nglScissorArrayv\", \"(IIJ)V\", \"glScissorArrayvPtr\"}",
                "{\"glDepthRangeArrayv\", \"(ILjava/nio/DoubleBuffer;)V\", \"glDepthRangeArrayv\"}",
                "{\"nglDepthRangeArrayv\", \"(IIJ)V\", \"glDepthRangeArrayvPtr\"}"}) {
            assertTrue(transformer.contains(row), "table route exists: " + row);
        }
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        assertTrue(hint.contains("glViewportIndexedvPtr(first + i, v + 16L * i);"),
                "array viewports forward element-wise to the indexed seat");
        assertTrue(hint.contains("glScissorIndexedvPtr(first + i, v + 16L * i);"),
                "array scissor boxes forward element-wise to the indexed seat");
        assertTrue(hint.contains("glDepthRangeIndexed(first + i,"),
                "array depth ranges forward element-wise to the indexed seat");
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

    /**
     * glIndex-family/glFogCoord-family are routed to their GLSM seats and glRasterPos-family to the guard refusal, not
     * answered by the no-op set (e106): a mod setting the current index or fog coordinate raw had the
     * value dropped, so the matching query kept answering the initial value, and a raw raster position
     * vanished instead of receiving the refusal the mirrored path gives.
     */
    /**
     * glArrayElement is routed to the GLSMDraws seat, which emits the vertex from the enabled
     * client arrays through ImmediateModeRecorder.arrayElement (e200): unrouted, the raw call
     * was a counted fallback and every vertex a mod emitted this way vanished. Source contract
     * for the same classpath reason as the routes above.
     */
    @Test
    void arrayElementIsRoutedToItsSeatNotCountedAsNoop() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        assertTrue(transformer.contains("{\"glArrayElement\", \"(I)V\", \"glArrayElement\"}"),
                "route row exists");
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        assertTrue(hint.contains("org.soutalab.facet.glcompat.GLSMDraws.glArrayElement(index);"),
                "the hint forwards glArrayElement to its GLSM seat");
        String seat = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java"));
        assertTrue(seat.contains("ImmediateModeRecorder.arrayElement(index);"),
                "the seat emits through the recorder's client-array reader");
    }

    @Test
    void indexFogCoordAndRasterPosAreRoutedNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        String noopSet = transformer.substring(setStart, setEnd);
        for (String name : new String[]{"glIndexd", "glIndexf", "glIndexi", "glIndexs", "glFogCoordf",
                "glRasterPos2i", "glRasterPos4f"}) {
            assertTrue(!noopSet.contains("\"" + name + "\""),
                    name + " has a route and must not be listed in the no-op set");
        }
        for (String route : new String[]{"{\"glIndexd\", \"(D)V\", \"glIndexd\"}",
                "{\"glIndexf\", \"(F)V\", \"glIndexf\"}",
                "{\"glIndexi\", \"(I)V\", \"glIndexi\"}",
                "{\"glIndexs\", \"(S)V\", \"glIndexs\"}",
                "{\"glIndexub\", \"(B)V\", \"glIndexub\"}",
                "{\"glFogCoordf\", \"(F)V\", \"glFogCoordf\"}",
                "{\"glFogCoordd\", \"(D)V\", \"glFogCoordd\"}",
                "{\"nglFogCoordfv\", \"(J)V\", \"glFogCoordfv\"}",
                "{\"nglIndexiv\", \"(J)V\", \"glIndexiv\"}",
                "{\"nglIndexubv\", \"(J)V\", \"glIndexubv\"}",
                "{\"glRasterPos2i\", \"(II)V\", \"glRasterPos2i\"}",
                "{\"glRasterPos4f\", \"(FFFF)V\", \"glRasterPos4f\"}"}) {
            assertTrue(transformer.contains(route), "route row exists: " + route);
        }
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        assertTrue(hint.contains("org.soutalab.facet.glcompat.GLSMCurrentAttribs.glIndexf(index);"),
                "the hint delegates the index setters to the GLSM seat");
        assertTrue(hint.contains("org.soutalab.facet.glcompat.GLSMCurrentAttribs.glFogCoordf(coord);"),
                "the hint delegates the fog-coordinate setters to the GLSM seat");
        assertTrue(hint.contains("org.soutalab.facet.glcompat.GLSMDraws.glRasterPos2i(x, y);"),
                "the hint delegates raster positions to the guard seat");
    }

    /**
     * The raw lighting scalar setters and glShadeModel (e99) are routed to their GLSM
     * seats, not counted as no-ops: each seat and capture route already existed, only
     * the transformer's raw route was missing. Source contract for the same classpath
     * reason as the compile route above.
     */
    @Test
    void rawLightingScalarsAreRoutedToTheirSeatsNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        int setStart = transformer.indexOf("VOID_NOOPS = new java.util.HashSet<>");
        int setEnd = transformer.indexOf("));", setStart);
        assertTrue(setStart >= 0 && setEnd > setStart, "the no-op set definition exists");
        String noopSet = transformer.substring(setStart, setEnd);
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        String[][] routes = {
                {"glLightf", "(IIF)V", "GLSMLighting.glLightf(light, pname, param)"},
                {"glLighti", "(III)V", "GLSMLighting.glLighti(light, pname, param)"},
                {"glLightModelf", "(IF)V", "GLSMLighting.glLightModelf(pname, param)"},
                {"glLightModeli", "(II)V", "GLSMLighting.glLightModeli(pname, param)"},
                {"glColorMaterial", "(II)V", "GLSMLighting.glColorMaterial(face, mode)"},
                {"glMaterialf", "(IIF)V", "GLSMLighting.glMaterialf(face, pname, param)"},
                {"glMateriali", "(III)V", "GLSMLighting.glMateriali(face, pname, param)"},
                {"glShadeModel", "(I)V", "GLSMRasterizer.glShadeModel(mode)"},
                {"glLineStipple", "(IS)V", "GLSMRasterizer.glLineStipple(factor, pattern)"},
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
        assertTrue(!noopSet.contains("\"glAlphaFunc\""),
                "glAlphaFunc has an explicit route and must not be listed in the no-op set");
    }

    /**
     * DSA program-addressed uniforms are routed to the named program's seat,
     * not counted away (e231): scalar, vector, matrix (incl. non-square) and
     * the glGetProgramUniform readback all reach GLSMPrograms, which writes
     * the named program's block whether or not it is bound.
     */
    @Test
    void programUniformFamilyIsRoutedToItsSeatNotCountedAsNoops() throws IOException {
        String transformer = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java"));
        for (String route : new String[]{
                "MOD_PROGRAM_UNIFORM_SCALAR",
                "MOD_PROGRAM_UNIFORM_VECTOR",
                "MOD_PROGRAM_UNIFORM_MATRIX",
                "\"glProgramUniform\" + n",
                "name.endsWith(\"glGetProgramUniformfv\")",
                "name.endsWith(\"glGetProgramUniformiv\")"}) {
            assertTrue(transformer.contains(route), "route exists: " + route);
        }
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        for (String forward : new String[]{
                "GLSMPrograms.glProgramUniform1f(program, location, x);",
                "GLSMPrograms.glProgramUniform4i(program, location, x, y, z, w);",
                "GLSMPrograms.glProgramUniformMatrix(",
                "GLSMPrograms.glGetProgramUniformfv(",
                "GLSMPrograms.glGetProgramUniformiv("}) {
            assertTrue(hint.contains(forward), "the hint forwards: " + forward);
        }
        String store = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java"));
        assertTrue(store.contains("public void programUniform1f(int program, int location, float v0)"),
                "the store seats program-addressed writes on the named program");
        assertTrue(store.contains("putSamplerOrInts(this.programs.get(program), location, new int[] {v0});"),
                "a program-addressed 1i seats sampler units on the named program");
    }
}
