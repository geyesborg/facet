package org.soutalab.facet.impl.model;

import java.util.List;

/**
 * The v0.4.0 model-path smoke slots (#429 section 6a): the request's answer to "should Facet
 * adopt VintageFix's dynamic resources" is <em>no</em> - the mechanism is a compatibility
 * trade ModernFix itself ships disabled, and VintageFix already covers the need as a
 * companion - so Facet's action is only to make the companion combination a <em>declared,
 * leg-readable</em> smoke slot instead of an undocumented coexistence.
 *
 * <p>This class is the declaration and the marker, nothing else: it never changes how models
 * are loaded, and the base slot is the one every existing pack leg already runs. A leg log
 * carries one {@code FACET_SMOKE_SLOT} line per slot, so "we ran the pack with VintageFix"
 * becomes a fact in the evidence rather than a claim in a report. The marker is emitted from
 * {@code FacetMod.onInit}, where the mod list is already consulted.
 *
 * <p>Licence note (#429 section 6): VintageFix itself is LGPL-3.0-or-later and is used as an
 * external companion, not as copied code; this lane therefore carries no VintageFix source
 * and no attribution obligation beyond this statement of the relationship.
 */
public final class ModelSmokeSlots {

    private ModelSmokeSlots() {
    }

    /** The model-path smoke slots of v0.4.0; the base slot is every pack leg, the companion slot is additive. */
    public enum Slot {
        /** The pack as documented, no model-path companion. */
        BASE("base", "the pack's own model resources"),
        /** The same pack plus VintageFix, whose dynamic-resource handling is the position Facet does not take. */
        VINTAGEFIX_COMPANION("vintagefix-companion", "VintageFix 0.7.x as an external companion");

        private final String id;
        private final String description;

        Slot(String id, String description) {
            this.id = id;
            this.description = description;
        }

        public String id() {
            return id;
        }

        public String description() {
            return description;
        }
    }

    /** Every declared slot, in report order. */
    public static List<Slot> slots() {
        return List.of(Slot.BASE, Slot.VINTAGEFIX_COMPANION);
    }

    /**
     * One leg-readable marker line. {@code present} is the truth of the slot on this run: for the
     * base slot it is always true (the pack ran), for the companion slot it is whether VintageFix
     * was actually loaded - a companion leg whose marker says {@code present=false} did not run
     * the combination and must not be counted as a smoke.
     */
    public static String marker(Slot slot, boolean present, String companionVersion) {
        String version = companionVersion == null || companionVersion.isEmpty() ? "none" : companionVersion;
        return "[Facet] FACET_SMOKE_SLOT id=" + slot.id()
                + " present=" + present
                + " companion=" + (slot == Slot.VINTAGEFIX_COMPANION ? version : "none")
                + " path=" + slot.description();
    }

    /**
     * Logs every slot's marker for this run. Kept as the reporting seat so the contract test can
     * pin the text without a game launch; the caller supplies the companion facts.
     */
    public static void report(boolean vintageFixLoaded, String vintageFixVersion) {
        org.apache.logging.log4j.Logger logger = org.apache.logging.log4j.LogManager.getLogger("Facet");
        for (Slot slot : slots()) {
            boolean present = slot == Slot.BASE || vintageFixLoaded;
            logger.info(marker(slot, present,
                    slot == Slot.VINTAGEFIX_COMPANION ? vintageFixVersion : null));
        }
    }
}
