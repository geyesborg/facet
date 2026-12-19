package org.soutalab.facet.core.mcpatcher;

import java.util.List;

/**
 * The result of scanning one pack (MP-11): every CTM and CIT rule found
 * under {@code assets/<namespace>/(mcpatcher|optifine)/}, in
 * alphabetical properties-path order — the order the grammar says
 * competing rules are processed in.
 */
public record McPatcherPackIndex(
        List<ScannedCtmRule> ctmRules,
        List<CitRule> citRules,
        List<String> scannedProperties,
        CustomColors customColors,
        java.util.Map<String, String> emissiveTextures) {

    public McPatcherPackIndex(List<ScannedCtmRule> ctmRules, List<CitRule> citRules,
                              List<String> scannedProperties, CustomColors customColors) {
        this(ctmRules, citRules, scannedProperties, customColors, java.util.Map.of());
    }

    public McPatcherPackIndex(List<ScannedCtmRule> ctmRules, List<CitRule> citRules,
                              List<String> scannedProperties) {
        this(ctmRules, citRules, scannedProperties, null, java.util.Map.of());
    }

    public boolean isEmpty() {
        return ctmRules.isEmpty() && citRules.isEmpty()
                && (customColors == null || customColors.isEmpty())
                && emissiveTextures.isEmpty();
    }
}
