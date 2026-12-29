package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the size-hybrid splice in
 * {@link ShaderTransformer#replaceVersionDirective}: the substring-concat
 * shape used for typical shader sizes and the presized-builder shape kept
 * for very small and very large sources must both insert the same literal
 * directive and copy everything outside the match verbatim. The oracle is
 * the builder shape written out independently here.
 */
class ShaderTransformerVersionHoistConcatSpliceContractTest {

    private static String oracle(String source, int matchStart, int matchEnd, int required) {
        return new StringBuilder(source.length() + 16)
                .append(source, 0, matchStart)
                .append("#version ").append(required).append(" core")
                .append(source, matchEnd, source.length())
                .toString();
    }

    private static void check(String source, int matchStart, int matchEnd, int required) {
        assertEquals(oracle(source, matchStart, matchEnd, required),
                ShaderTransformer.replaceVersionDirective(source, matchStart, matchEnd, required));
    }

    @Test
    void everySizeBandMatchesBuilderOracle() {
        String line = "void main(){ vec4 c = texture(tex, uv); }\n";
        // Below, at, and above both size thresholds, match at the top,
        // after a header, and at the very end.
        for (int bodyLines : new int[] {0, 3, 23, 24, 25, 100, 1500, 1600, 3000}) {
            String body = line.repeat(bodyLines);
            check("#version 120\n" + body, 0, 12, 430);
            check("// header\n#version 120 core\n" + body, 10, 27, 450);
            check(body + "#version 120", body.length(), body.length() + 12, 330);
        }
        // Non-ASCII text (UTF-16 storage) in the concat band, group
        // reference and escape spellings copied verbatim.
        check("#version 120\n// $1 \\ ééé\n" + line.repeat(100), 0, 12, 430);
        check("", 0, 0, 430);
        check("#version 120", 0, 12, 430);
    }

    @Test
    void fuzzedBoundsMatchBuilderOracle() {
        Random random = new Random(498);
        String alphabet = "abcXYZ_0123 \n\t#versioncore\u212A\u0130\u0131\u017F\u00E9\u00DF{}();";
        for (int trial = 0; trial < 20000; trial++) {
            int length = random.nextInt(3000);
            StringBuilder source = new StringBuilder();
            for (int i = 0; i < length; i++) {
                source.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            int matchStart = length == 0 ? 0 : random.nextInt(length + 1);
            int matchEnd = matchStart
                    + (length - matchStart == 0 ? 0 : random.nextInt(length - matchStart + 1));
            int required = new int[] {120, 330, 430, 450, 0}[random.nextInt(5)];
            check(source.toString(), matchStart, matchEnd, required);
        }
    }
}
