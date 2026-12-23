package org.soutalab.facet.forge.light;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the {@code facet.dynamicLights} override grammar: a recognised
 * spelling wins over the configured {@code enableDynamicLights} setting, while
 * an unset or unrecognised value defers to that setting instead of forcing the
 * gather off. Drives the production
 * {@link MinecraftDynamicLightService#dynamicLightsEnabled} directly.
 */
class DynamicLightsOverrideGrammarContractTest {

    @Test
    void recognisedOnSpellingsWinOverConfiguredOff() {
        for (String value : new String[] {"true", "TRUE", "True", "tRuE", "1",
                " true ", "\t1\r\n"}) {
            assertTrue(MinecraftDynamicLightService.dynamicLightsEnabled(value, false),
                    "recognised on spelling must win over configured off: [" + value + "]");
        }
    }

    @Test
    void recognisedOffSpellingsWinOverConfiguredOn() {
        for (String value : new String[] {"false", "FALSE", "False", "fAlSe", "0",
                " false ", "\t0\r\n"}) {
            assertFalse(MinecraftDynamicLightService.dynamicLightsEnabled(value, true),
                    "recognised off spelling must win over configured on: [" + value + "]");
        }
    }

    @Test
    void unsetOrUnrecognisedDefersToConfiguredSetting() {
        String[] unrecognised = {null, "", " ", "yes", "on", "off", "2", "01", "-1",
                "tru", "falsee", "\u0001true", "true\u0001", "\u2003true",
                "fal\u017fe", "tr\u00fc" + "e"};
        for (String value : unrecognised) {
            assertTrue(MinecraftDynamicLightService.dynamicLightsEnabled(value, true),
                    "unrecognised value must defer to configured on: [" + value + "]");
            assertFalse(MinecraftDynamicLightService.dynamicLightsEnabled(value, false),
                    "unrecognised value must defer to configured off: [" + value + "]");
        }
    }

    @Test
    void recognisedSpellingsAgreeWithEitherConfiguredSetting() {
        assertEquals(true, MinecraftDynamicLightService.dynamicLightsEnabled("1", true));
        assertEquals(false, MinecraftDynamicLightService.dynamicLightsEnabled("0", false));
    }
}
