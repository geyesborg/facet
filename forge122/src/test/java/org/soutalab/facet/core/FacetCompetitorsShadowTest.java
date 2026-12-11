package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.URL;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The pure parts of the plugin-shadowing detection ({@code FacetCompetitors.checkPluginShadowing}):
 * the CodeSource comparison and the jar name extraction. The live half - resolving the plugin class
 * through the launch class loader and comparing it against the {@code @Mod} class - only means
 * anything inside a real launch, so it is covered by the coexistence acceptance leg instead of here.
 */
class FacetCompetitorsShadowTest {

    private static URL url(String form) throws Exception {
        return URI.create(form).toURL();
    }

    @Test
    void sameArtifactDoesNotDiffer() throws Exception {
        URL jar = url("file:/instance/mods/facet.jar");
        assertFalse(FacetCompetitors.sourcesDiffer(jar, jar));
        assertFalse(FacetCompetitors.sourcesDiffer(jar, url("file:/instance/mods/facet.jar")));
    }

    @Test
    void differentArtifactsDiffer() throws Exception {
        assertTrue(FacetCompetitors.sourcesDiffer(
                url("file:/instance/mods/othermod.jar"), url("file:/instance/mods/facet.jar")));
    }

    @Test
    void sameJarDifferentClassEntriesDoNotDiffer() throws Exception {
        // The shape a launch class loader actually reports: the full resource URL of each class,
        // same jar, different entries. This is Facet running alone and must not read as shadowing.
        URL plugin = url("jar:file:/instance/mods/facet-forge-mc1.12.2-0.2.2.jar"
                + "!/org/soutalab/facet/core/FacetLoadingPlugin.class");
        URL mod = url("jar:file:/instance/mods/facet-forge-mc1.12.2-0.2.2.jar"
                + "!/org/soutalab/facet/FacetMod.class");
        assertFalse(FacetCompetitors.sourcesDiffer(plugin, mod));
    }

    @Test
    void jarWrapperAndPlainFileFormsOfOneJarDoNotDiffer() throws Exception {
        assertFalse(FacetCompetitors.sourcesDiffer(
                url("jar:file:/instance/mods/facet.jar!/org/soutalab/facet/core/FacetLoadingPlugin.class"),
                url("file:/instance/mods/facet.jar")));
    }

    @Test
    void differentJarsInEntryFormDiffer() throws Exception {
        assertTrue(FacetCompetitors.sourcesDiffer(
                url("jar:file:/instance/mods/othermod.jar!/org/soutalab/facet/core/FacetLoadingPlugin.class"),
                url("jar:file:/instance/mods/facet.jar!/org/soutalab/facet/FacetMod.class")));
    }

    @Test
    void unknownLocationNeverDiffers() throws Exception {
        URL jar = url("file:/instance/mods/facet.jar");
        assertFalse(FacetCompetitors.sourcesDiffer(null, jar));
        assertFalse(FacetCompetitors.sourcesDiffer(jar, null));
        assertFalse(FacetCompetitors.sourcesDiffer(null, null));
    }

    @Test
    void jarFileNameExtraction() throws Exception {
        assertEquals("othermod.jar", FacetCompetitors.jarFileName(url("file:/instance/mods/othermod.jar")));
        assertEquals("othermod.jar", FacetCompetitors.jarFileName(
                url("jar:file:/instance/mods/othermod.jar!/com/example/othermod/OtherMod.class")));
        assertEquals("classes", FacetCompetitors.jarFileName(url("file:/home/dev/facet/build/classes/")));
        assertEquals("an unknown jar", FacetCompetitors.jarFileName(null));
    }
}
