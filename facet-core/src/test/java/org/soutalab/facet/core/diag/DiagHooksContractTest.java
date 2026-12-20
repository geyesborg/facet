package org.soutalab.facet.core.diag;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The diag hook seam contract (issue #2525): uninstalled, every area is
 * disabled and the answer is the stable no-op; installation is the only way
 * an area arms, and uninstalling restores the no-op. This is the property
 * the release jar relies on once probes move behind the seams.
 */
class DiagHooksContractTest {

    @AfterEach
    void restoreUninstalled() {
        DiagHookRegistry.install(null);
    }

    @Test
    void uninstalledHooksAreTheDisabledNoOp() {
        DiagHooks hooks = DiagHookRegistry.current();
        assertSame(DiagHooks.NONE, hooks);
        assertFalse(hooks.present().enabled());
        assertFalse(hooks.draw().enabled());
        assertFalse(hooks.terrain().enabled());
        assertFalse(hooks.pack().enabled());
    }

    @Test
    void noOpAreasAreStableSingletons() {
        assertSame(DiagHooks.NONE.present(), DiagHooks.NONE.present());
        assertSame(DiagHooks.NONE.draw(), DiagHooks.NONE.draw());
        assertSame(DiagHooks.NONE.terrain(), DiagHooks.NONE.terrain());
        assertSame(DiagHooks.NONE.pack(), DiagHooks.NONE.pack());
    }

    @Test
    void installedHooksArmOnlyTheirOwnAreas() {
        DiagHooks installed = new DiagHooks() {
            @Override
            public Present present() {
                return new Present() {
                    @Override
                    public boolean enabled() {
                        return true;
                    }
                };
            }

            @Override
            public Draw draw() {
                return new Draw() {
                };
            }

            @Override
            public Terrain terrain() {
                return new Terrain() {
                };
            }

            @Override
            public Pack pack() {
                return new Pack() {
                };
            }
        };
        DiagHookRegistry.install(installed);
        assertSame(installed, DiagHookRegistry.current());
        assertTrue(DiagHookRegistry.current().present().enabled());
        assertFalse(DiagHookRegistry.current().draw().enabled());
        assertFalse(DiagHookRegistry.current().terrain().enabled());
        assertFalse(DiagHookRegistry.current().pack().enabled());
    }

    @Test
    void installingNullRestoresTheNoOp() {
        DiagHookRegistry.install(new DiagHooks() {
            @Override
            public Present present() {
                return new Present() {
                    @Override
                    public boolean enabled() {
                        return true;
                    }
                };
            }

            @Override
            public Draw draw() {
                return new Draw() {
                };
            }

            @Override
            public Terrain terrain() {
                return new Terrain() {
                };
            }

            @Override
            public Pack pack() {
                return new Pack() {
                };
            }
        });
        DiagHookRegistry.install(null);
        assertSame(DiagHooks.NONE, DiagHookRegistry.current());
        assertFalse(DiagHookRegistry.current().present().enabled());
    }
}
