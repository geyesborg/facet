/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 * Adapted natively for Facet Vulkan 1.3 (MC/GLSM-free).
 */
package org.soutalab.facet.shader.texture.format;

import org.jetbrains.annotations.Nullable;
import org.soutalab.facet.shader.texture.PBRType;
import org.soutalab.facet.shader.texture.mipmap.ChannelMipmapGenerator;
import org.soutalab.facet.shader.texture.mipmap.CustomMipmapGenerator;
import org.soutalab.facet.shader.texture.mipmap.DiscreteBlendFunction;
import org.soutalab.facet.shader.texture.mipmap.LinearBlendFunction;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public interface TextureFormat {
    String name();

    @Nullable
    String version();

    default List<String> getDefines() {
        String name = name();
        String version = version();
        // Build the bare define in one pass over the name instead of
        // an upper-cased copy, a hyphen-replaced copy of that, and a
        // concatenation copy: ASCII letters fold up, hyphens fold to
        // underscores, everything else is verbatim, exactly as
        // toUpperCase(Locale.ROOT).replace('-', '_') ruled for ASCII.
        // A non-ASCII name keeps that original ruling whole (sharp s
        // still expands to SS, the Kelvin sign stays itself), so
        // only the plain format names packs actually use take the
        // single pass. The version define then extends the bare
        // define in place, folding dots and hyphens as it copies,
        // instead of two replace copies plus a concatenation.
        char[] bare = new char[18 + name.length()];
        "MC_TEXTURE_FORMAT_".getChars(0, 18, bare, 0);
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c > 0x7F) {
                List<String> defines = new ArrayList<>(version == null ? 1 : 2);
                String defineName = name.toUpperCase(Locale.ROOT).replace('-', '_');
                defines.add("MC_TEXTURE_FORMAT_" + defineName);
                if (version != null) {
                    defines.add("MC_TEXTURE_FORMAT_" + defineName + "_"
                            + version.replace('.', '_').replace('-', '_'));
                }
                return defines;
            }
            bare[18 + i] = c == '-' ? '_' : (c >= 'a' && c <= 'z' ? (char) (c - 32) : c);
        }
        String bareDefine = new String(bare);
        List<String> defines = new ArrayList<>(version == null ? 1 : 2);
        defines.add(bareDefine);
        if (version != null) {
            char[] versioned = new char[bareDefine.length() + 1 + version.length()];
            bareDefine.getChars(0, bareDefine.length(), versioned, 0);
            versioned[bareDefine.length()] = '_';
            for (int i = 0; i < version.length(); i++) {
                char c = version.charAt(i);
                versioned[bareDefine.length() + 1 + i] = c == '.' || c == '-' ? '_' : c;
            }
            defines.add(new String(versioned));
        }
        return defines;
    }

    default boolean canInterpolateValues(PBRType pbrType) {
        return true;
    }

    @Nullable
    default CustomMipmapGenerator getMipmapGenerator(PBRType pbrType) {
        return null;
    }

    final class LabPBR implements TextureFormat {
        private final String name;
        private final String version;

        public LabPBR(String name, @Nullable String version) {
            this.name = name;
            this.version = version;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        @Nullable
        public String version() {
            return version;
        }

        @Override
        public boolean canInterpolateValues(PBRType pbrType) {
            return pbrType != PBRType.SPECULAR;
        }

        @Override
        @Nullable
        public CustomMipmapGenerator getMipmapGenerator(PBRType pbrType) {
            if (pbrType == PBRType.SPECULAR) {
                return new ChannelMipmapGenerator(
                        LinearBlendFunction.INSTANCE,
                        new DiscreteBlendFunction(v -> v < 230 ? 0 : 1),
                        new DiscreteBlendFunction(v -> v < 65 ? 0 : 1),
                        new DiscreteBlendFunction(v -> v < 255 ? 0 : 1));
            }
            return null;
        }
    }

    final class Registry {
        public static final Registry INSTANCE = new Registry();
        private final Map<String, Factory> factories = new ConcurrentHashMap<>();

        private Registry() {
            register("lab-pbr", LabPBR::new);
        }

        public void register(String name, Factory factory) {
            factories.put(name.toLowerCase(Locale.ROOT), factory);
        }

        @Nullable
        public TextureFormat create(String name, @Nullable String version) {
            // Stored keys are already lower-case (register folds), so an
            // exact hit is the same factory the folded lookup would find;
            // only a miss pays for the locale lower-case. Both current
            // callers pass the exact "lab-pbr" spelling.
            Factory f = factories.get(name);
            if (f == null) {
                f = factories.get(name.toLowerCase(Locale.ROOT));
            }
            return f != null ? f.create(name, version) : null;
        }

        @FunctionalInterface
        public interface Factory {
            TextureFormat create(String name, @Nullable String version);
        }
    }
}
