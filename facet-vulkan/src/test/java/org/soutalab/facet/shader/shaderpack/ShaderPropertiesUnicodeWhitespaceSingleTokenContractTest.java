package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * Single-token and integer directives stripped their value with
 * {@code String.strip}, which also removes Unicode whitespace, so
 * {@code clouds=<em space>off}, {@code sun=<ideographic space>true}
 * and {@code fallbackTex=<line separator>1} landed as the canonical
 * values even though properties whitespace is ASCII. Only ASCII
 * whitespace is stripped now; Unicode padding warns and keeps the
 * default like garbage, and canonical/case-folded/trailing-space
 * forms are unchanged.
 */
class ShaderPropertiesUnicodeWhitespaceSingleTokenContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void unicodePaddedTokensKeepDefault(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "clouds=\u2003off\n"
                        + "sun=\u3000true\u2028\n"
                        + "moon=false\u2003\n"
                        + "shadow.culling=\u2029false\n"
                        + "dhClouds=\u001coff\n");
        assertEquals(CloudSetting.DEFAULT, p.getCloudSetting(),
                "em-space padded clouds keeps the default");
        assertEquals(OptionalBoolean.DEFAULT, p.getSun(),
                "ideographic/line-separator padded sun keeps the default");
        assertEquals(OptionalBoolean.DEFAULT, p.getMoon(),
                "em-space trailing moon keeps the default");
        assertFalse(p.isShadowSafeZoneRequested(),
                "paragraph-separator padded shadow.culling keeps the default");
        assertEquals(CloudSetting.DEFAULT, p.getDhCloudSetting(),
                "FS padded dhClouds keeps the default");
    }

    @Test
    void unicodePaddedIntegersStoreNothing(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "fallbackTex=\u20031\n"
                        + "screen.columns=\u30002\n"
                        + "screen.Sub.columns=3\u2028\n"
                        + "screen.Other.columns=\u001d2\n");
        assertEquals(0, p.getFallbackTex(), "em-space padded fallbackTex keeps the default");
        assertEquals(Optional.empty(), p.getMainScreenColumnCount(),
                "ideographic padded column count stores nothing");
        assertFalse(p.getSubScreenColumnCount().containsKey("Sub"),
                "line-separator trailing column count stores nothing");
        assertFalse(p.getSubScreenColumnCount().containsKey("Other"),
                "GS padded column count stores nothing");
    }

    @Test
    void canonicalFormsUnchanged(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "clouds=OFF \n"
                        + "sun=TRUE\t\n"
                        + "moon=false\u000b\n"
                        + "fallbackTex=2 \n"
                        + "screen.columns=3\t\n"
                        + "screen.Sub.columns=2\n");
        assertEquals(CloudSetting.OFF, p.getCloudSetting());
        assertEquals(OptionalBoolean.TRUE, p.getSun());
        assertEquals(OptionalBoolean.FALSE, p.getMoon(), "VT padding still strips");
        assertEquals(2, p.getFallbackTex());
        assertEquals(Optional.of(3), p.getMainScreenColumnCount());
        assertEquals(2, p.getSubScreenColumnCount().get("Sub"));
        assertEquals(List.of(), p.getUnknownKeys(), "claimed keys must not warn as unknown");
    }
}
