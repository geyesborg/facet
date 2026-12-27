package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A root {@code color.properties} is exactly
 * {@code assets/<namespace>/(mcpatcher|optifine)/color.properties}. The
 * namespace segment used to go unchecked, so an empty, {@code .} or
 * {@code ..} segment was accepted as a namespace and the palette loader
 * was handed a directory with no namespace, or one that leaves
 * {@code assets/} entirely, for exact pack-source lookup.
 */
class ColorPropertiesPathsNamespaceContractTest {

    @Test
    void emptyNamespaceIsNotARootColorProperties() {
        assertFalse(ColorPropertiesPaths.isRootColorProperties(
                "assets//optifine/color.properties"));
        assertFalse(ColorPropertiesPaths.isRootColorProperties(
                "assets//mcpatcher/color.properties"));
    }

    @Test
    void dotSegmentsAreNotANamespace() {
        assertFalse(ColorPropertiesPaths.isRootColorProperties(
                "assets/./optifine/color.properties"));
        assertFalse(ColorPropertiesPaths.isRootColorProperties(
                "assets/../optifine/color.properties"));
        assertFalse(ColorPropertiesPaths.isRootColorProperties(
                "assets/../mcpatcher/color.properties"));
    }

    @Test
    void directoryLookupSkipsANamespacelessRoot() {
        assertNull(ColorPropertiesPaths.colorPropertiesDirectory(
                List.of("assets//optifine/color.properties")));
        assertEquals("assets/minecraft/optifine/",
                ColorPropertiesPaths.colorPropertiesDirectory(List.of(
                        "assets/../optifine/color.properties",
                        "assets/minecraft/optifine/color.properties")));
    }

    @Test
    void realNamespacesStillMatchExactlyAsBefore() {
        assertTrue(ColorPropertiesPaths.isRootColorProperties(
                "assets/minecraft/optifine/color.properties"));
        assertTrue(ColorPropertiesPaths.isRootColorProperties(
                "ASSETS/My-Pack.2/MCPATCHER/COLOR.PROPERTIES"));
        assertTrue(ColorPropertiesPaths.isRootColorProperties(
                "assets/..hidden/optifine/color.properties"));
        assertFalse(ColorPropertiesPaths.isRootColorProperties(
                "assets/minecraft/optifine/ctm/color.properties"));
    }
}
