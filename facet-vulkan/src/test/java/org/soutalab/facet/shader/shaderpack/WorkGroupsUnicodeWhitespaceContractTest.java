package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

/**
 * GLSL whitespace is ASCII, but {@code ComputeDirectiveParser}
 * trimmed the constructor tail and each argument with
 * {@code String.trim}, which also strips the FS-GS-RS-US controls
 * (and every control at or below space), and
 * {@code Float.parseFloat} trims controls itself. So
 * {@code ivec3<FS>(2, 2, 2)}, {@code ivec3(<GS>2, 2, 2)} and
 * {@code vec2(<GS>0.5, 0.5)} landed as the genuine dispatch even
 * though no pack can mean them, silently overwriting an earlier
 * valid declaration. Both trims now require ASCII whitespace
 * (space/tab/CR/LF/VT/FF) and a scalar still padded after that
 * trim refuses whole; canonical, splat and nested forms are
 * unchanged, and em/ideographic forms keep refusing.
 */
class WorkGroupsUnicodeWhitespaceContractTest {

    private static ComputeSource parseAbsolute(String value) {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroups(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.IVEC3, "workGroups", value));
        return source;
    }

    private static ComputeSource parseRelative(String value) {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroupsRelative(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.VEC2, "workGroupsRender", value));
        return source;
    }

    @Test
    void controlPaddedAbsoluteFormsAreRefused() {
        assertNull(parseAbsolute("ivec3\u001c(2, 2, 2)").getWorkGroups());
        assertNull(parseAbsolute("ivec3(\u001d2, 2, 2)").getWorkGroups());
        assertNull(parseAbsolute("ivec3(2,\u001e2, 2)").getWorkGroups());
        assertNull(parseAbsolute("ivec3(2, 2, 2\u001f)").getWorkGroups());
        assertNull(parseAbsolute("ivec3(ivec2\u001c(8, 4), 2)").getWorkGroups());
    }

    @Test
    void controlPaddedRelativeFormsAreRefused() {
        assertNull(parseRelative("vec2\u001c(0.5, 0.5)").getWorkGroupRelative());
        assertNull(parseRelative("vec2(\u001d0.5, 0.5)").getWorkGroupRelative());
        assertNull(parseRelative("vec2(0.5, 0.5\u001f)").getWorkGroupRelative());
    }

    @Test
    void unicodeSpaceFormsKeepRefusing() {
        assertNull(parseAbsolute("ivec3(\u20032, 2, 2)").getWorkGroups());
        assertNull(parseAbsolute("ivec3\u3000(2, 2, 2)").getWorkGroups());
        assertNull(parseRelative("vec2(\u20030.5, 0.5)").getWorkGroupRelative());
    }

    @Test
    void canonicalSplatAndNestedFormsStillParse() {
        assertEquals(new Vector3i(2, 2, 2), parseAbsolute("ivec3(2, 2, 2)").getWorkGroups());
        assertEquals(new Vector3i(2, 2, 2), parseAbsolute("ivec3\t(2,\t2, 2)").getWorkGroups());
        assertEquals(new Vector3i(2, 2, 2), parseAbsolute("ivec3\u000b(2,\f2, 2)").getWorkGroups());
        assertEquals(new Vector3i(4, 4, 4), parseAbsolute("ivec3(4)").getWorkGroups());
        assertEquals(new Vector3i(8, 4, 2), parseAbsolute("ivec3(ivec2(8, 4), 2)").getWorkGroups());
        assertEquals(new Vector2f(0.5f, 0.25f), parseRelative("vec2(0.5, 0.25)").getWorkGroupRelative());
        assertEquals(new Vector2f(0.5f, 0.5f), parseRelative("vec2(0.5)").getWorkGroupRelative());
    }
}
