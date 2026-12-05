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
        CustomColors customColors) {

    public McPatcherPackIndex(List<ScannedCtmRule> ctmRules, List<CitRule> citRules,
                              List<String> scannedProperties) {
        this(ctmRules, citRules, scannedProperties, null);
    }

    public boolean isEmpty() {
        return ctmRules.isEmpty() && citRules.isEmpty()
                && (customColors == null || customColors.isEmpty());
    }
}
