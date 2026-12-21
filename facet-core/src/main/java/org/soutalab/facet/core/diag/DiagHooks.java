package org.soutalab.facet.core.diag;

/**
 * The diagnostic hook seams between the release code and the diag variant
 * (issue #2525, maintainer ruling 2026-12-20).
 * <p>
 * The release jar is to ship no probe code: probes, censuses, readbacks,
 * dumps and traces move to a {@code diag} source set built as a separate
 * jar variant, and the release code reaches them only through these tiny
 * interfaces. Each area interface is the seam for one family of call sites
 * (present, draw, terrain, pack); the event methods for an area are added
 * to its interface, as default no-ops, in the same change that moves the
 * first probe behind that seam, so {@link #NONE} stays a valid
 * implementation at every step of the migration.
 * <p>
 * Until a diag variant installs an implementation through
 * {@link DiagHookRegistry}, every area answers {@code enabled() == false}
 * and call sites keep their current behaviour. What stays in release is
 * exactly the ruling's list: kill switches, bounded warn-once/event logs,
 * the Diagnostics page, the F3 summary and crash context; none of that
 * moves behind these seams.
 */
public interface DiagHooks {

    /** {@return the present-path seam: present audit and readback probes}. */
    Present present();

    /** {@return the draw-path seam: per-draw census and trace probes}. */
    Draw draw();

    /** {@return the terrain seam: terrain build and occlusion probes}. */
    Terrain terrain();

    /** {@return the pack seam: shaderpack attachment and uniform probes}. */
    Pack pack();

    /** Present-path diagnostic seam; event methods land with the first present probe move. */
    interface Present {

        /** {@return whether a diag implementation is installed and armed for this area}. */
        default boolean enabled() {
            return false;
        }
    }

    /** Draw-path diagnostic seam; event methods land with the first draw probe move. */
    interface Draw {

        /** {@return whether a diag implementation is installed and armed for this area}. */
        default boolean enabled() {
            return false;
        }
    }

    /** Terrain diagnostic seam; event methods land with the first terrain probe move. */
    interface Terrain {

        /** {@return whether a diag implementation is installed and armed for this area}. */
        default boolean enabled() {
            return false;
        }
    }

    /** Pack diagnostic seam; event methods land with the first pack probe move. */
    interface Pack {

        /** {@return whether a diag implementation is installed and armed for this area}. */
        default boolean enabled() {
            return false;
        }
    }

    /** The uninstalled answer: every area disabled, every event a no-op. */
    DiagHooks NONE = new DiagHooks() {
        private final Present present = new Present() {
        };
        private final Draw draw = new Draw() {
        };
        private final Terrain terrain = new Terrain() {
        };
        private final Pack pack = new Pack() {
        };

        @Override
        public Present present() {
            return this.present;
        }

        @Override
        public Draw draw() {
            return this.draw;
        }

        @Override
        public Terrain terrain() {
            return this.terrain;
        }

        @Override
        public Pack pack() {
            return this.pack;
        }
    };
}
