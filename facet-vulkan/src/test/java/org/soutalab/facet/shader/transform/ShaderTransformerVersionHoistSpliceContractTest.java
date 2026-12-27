package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the bounds splice in {@link ShaderTransformer}: hoisting
 * the first {@code #version} directive at the bounds the caller already
 * found must keep the old {@code Matcher.replaceFirst} rulings exactly -
 * the consumed profile word is replaced with the directive, everything
 * outside the match (group-reference and escape spellings included) is
 * copied verbatim, and only the first match is touched.
 */
class ShaderTransformerVersionHoistSpliceContractTest {

    private static final Pattern VERSION_PATTERN =
            Pattern.compile("#version\\s+(\\d+)(?:\\s+(\\w+))?");

    private static String hoist(String source, int required) {
        Matcher version = VERSION_PATTERN.matcher(source);
        if (!version.find()) {
            throw new IllegalArgumentException("no version directive in " + source);
        }
        return ShaderTransformer.replaceVersionDirective(
                source, version.start(), version.end(), required);
    }

    @Test
    void directiveHoistedInPlace() {
        assertEquals("#version 450 core\n// body",
                hoist("#version 130\n// body", 450));
        assertEquals("#version 450 core\n// body",
                hoist("#version 450 compatibility\n// body", 450));
        // The profile group reaches across the newline: a bare word on
        // the next line is consumed as the profile, exactly as the old
        // replaceFirst consumed it.
        assertEquals("#version 450 core main(){}",
                hoist("#version 130\nvoid main(){}", 450));
        // The profile word is consumed whole, digits and underscore too.
        assertEquals("#version 330 core rest",
                hoist("#version 130 core2_x rest", 330));
        // Tab/newline spellings the pattern accepted collapse to the
        // same single-spaced directive replaceFirst inserted.
        assertEquals("#version 450 core\nbody",
                hoist("#version\t130\ncore\nbody", 450));
        assertEquals("#version 450 core",
                hoist("#version 130", 450));
    }

    @Test
    void textOutsideMatchCopiedVerbatim() {
        // $ and \ outside the match are literal text, never group
        // references or escapes, exactly as replaceFirst left them.
        assertEquals("// $1 \\\n#version 450 core\n// $ \\",
                hoist("// $1 \\\n#version 130\n// $ \\", 450));
        // A failed first spelling does not hide a later real directive,
        // and only that first real match is replaced.
        assertEquals("#version abc\n#version 450 core\n#version 330 core",
                hoist("#version abc\n#version 130\n#version 330 core", 450));
        // Whitespace with no word after it is not part of the match, so
        // it survives after the hoisted directive.
        assertEquals("#version 450 core \n// body",
                hoist("#version 130 \n// body", 450));
        // A non-ASCII space cannot open the profile group, so the
        // profile spelling survives as ordinary text.
        assertEquals("#version 450 core\u00A0core",
                hoist("#version 130\u00A0core", 450));
    }
}
