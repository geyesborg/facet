package org.soutalab.facet.glcompat.capture;

import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.GLSMPrograms;

/**
 * The {@code glGetProgram*} / {@code glGetShader*} status query answers split
 * out of {@link DirectGlCaptureEntry} (issue #449).
 *
 * <p>Pure structural split, no behaviour change: a known program or shader
 * still answers from the executor's recorded state through
 * {@link GLSMPrograms}, an id with no record keeps the entry's historical
 * defaults, and the owning entry keeps thin delegating wrappers with the
 * original public signatures.
 */
final class DirectGlCaptureShaderProgramQuery {

    /**
     * The answer for a shader/program status query. LINK_STATUS and VALIDATE_STATUS answer
     * the executor's recorded link truth for a program it knows; an id with no recorded link
     * keeps the default true, and COMPILE_STATUS is always true: compilation here happens at
     * link, per program, so no per-shader result exists when a caller asks.
     */
    static int shaderProgramQueryAnswer(int object, int pname) {
        if (GLSMPrograms.glIsProgram(object)) {
            return GLSMPrograms.glGetProgrami(object, pname);
        }
        if (GLSMPrograms.glIsShader(object)) {
            return GLSMPrograms.glGetShaderi(object, pname);
        }
        if (pname == 0x8B82 || pname == 0x8B83) { // GL_LINK_STATUS / GL_VALIDATE_STATUS
            return 1;
        }
        if (pname == 0x8B84) { // GL_INFO_LOG_LENGTH
            return 0;
        }
        return pname == 0x8B81 ? 1 : 0; // GL_COMPILE_STATUS
    }

    /** {@code glShaderObjectParameter*} from the transformer's route. */
    static void shaderObjectParameter(int object, int pname, long out) {
        if (out == 0L) {
            return;
        }
        MemoryUtil.memPutInt(out, shaderProgramQueryAnswer(object, pname));
    }

}
