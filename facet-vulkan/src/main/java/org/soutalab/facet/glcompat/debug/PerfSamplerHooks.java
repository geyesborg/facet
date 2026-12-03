package org.soutalab.facet.glcompat.debug;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.function.Supplier;

/** Connects render-thread report producers and configuration to the sampler. */
public final class PerfSamplerHooks {
    private static final List<Supplier<String>> PROVIDERS = new ArrayList<>();
    private static volatile Runnable enabledChanged;

    private PerfSamplerHooks() {}

    /** Collects the current text from each provider in registration order. */
    public static String getExtraStats() {
        if (PROVIDERS.isEmpty()) return "";

        StringJoiner report = new StringJoiner(" ");
        for (Supplier<String> provider : PROVIDERS) {
            String section = provider.get();
            if (section != null && !section.isEmpty()) {
                report.add(section);
            }
        }
        return report.toString();
    }

    public static void addStatsProvider(Supplier<String> provider) {
        PROVIDERS.add(Objects.requireNonNull(provider, "provider"));
    }

    public static boolean removeStatsProvider(Supplier<String> provider) {
        return PROVIDERS.remove(Objects.requireNonNull(provider, "provider"));
    }

    /** Replaces the registered providers with the supplied provider, if present. */
    public static void setExtraStatsSupplier(Supplier<String> supplier) {
        PROVIDERS.clear();
        if (supplier != null) {
            PROVIDERS.add(supplier);
        }
    }

    public static void setEnabledChangeListener(Runnable listener) {
        enabledChanged = listener;
    }

    /** Clears provider windows and signals the listener when the effective setting changes. */
    public static void setConfiguredEnabled(boolean enabled) {
        if (!PerfSampler.setConfiguredEnabled(enabled)) return;

        for (Supplier<String> provider : PROVIDERS) {
            provider.get();
        }
        Runnable listener = enabledChanged;
        if (listener != null) {
            listener.run();
        }
    }
}
