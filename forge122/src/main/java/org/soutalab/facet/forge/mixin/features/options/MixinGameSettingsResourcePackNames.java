package org.soutalab.facet.forge.mixin.features.options;

import net.minecraft.client.settings.GameSettings;

import org.soutalab.facet.forge.util.ResourcePackSelectionNames;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Heals resource-pack selections written in the 1.13+ {@code file/} prefixed
 * form so vanilla 1.12.2's selection loop can match them again.
 *
 * <p>The seat (q-facet-v041-0081/0082, static trace against the decompiled
 * vanilla sources): {@code ResourcePackRepository}'s constructor matches each
 * {@code GameSettings.resourcePacks} string against
 * {@code entry.getResourcePackName()} with a plain {@code equals}, and an
 * entry's name is the raw file/folder name with no prefix. An options.txt that
 * stores {@code file/unicode-swap-test} therefore selects nothing at all - the
 * pack is scanned (it is present in {@code getRepositoryEntriesAll()}) yet the
 * enabled list stays empty, with no log line, and every downstream consumer
 * (the resource manager, and with it Facet's font atlas) silently serves the
 * vanilla resources instead of the pack's.
 *
 * <p>{@code GameSettings.loadOptions} runs inside the {@code GameSettings}
 * constructor, which {@code Minecraft} completes before it constructs the
 * {@code ResourcePackRepository} - so canonicalising both selection lists at
 * the tail of {@code loadOptions} is in time for the constructor's match, and
 * for every later reload that re-reads the settings lists.
 *
 * <p>{@code require = 0} and a swallowed failure, like every other directive
 * gate in this package: a build without the method must degrade to vanilla
 * behaviour, never to a client that will not start.
 */
@Mixin(GameSettings.class)
public class MixinGameSettingsResourcePackNames {

    @Inject(method = {"loadOptions", "func_74300_a"}, at = @At("RETURN"), require = 0)
    private void facet$canonicaliseResourcePackNames(CallbackInfo info) {
        try {
            GameSettings settings = (GameSettings) (Object) this;
            ResourcePackSelectionNames.normalizeInPlace(settings.resourcePacks);
            ResourcePackSelectionNames.normalizeInPlace(settings.incompatibleResourcePacks);
        } catch (RuntimeException | LinkageError ignored) {
            // Selection-name healing must never break settings loading.
        }
    }
}
