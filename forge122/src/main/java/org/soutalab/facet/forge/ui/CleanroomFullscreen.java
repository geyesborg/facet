package org.soutalab.facet.forge.ui;

import net.minecraftforge.common.config.ConfigManager;
import org.soutalab.facet.FacetMod;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

record CleanroomFullscreen(Field borderless, Method sync) {

    static CleanroomFullscreen find() {
        try {
            Class<?> config = Class.forName("net.minecraftforge.common.ForgeEarlyConfig");
            return new CleanroomFullscreen(config.getField("WINDOW_BORDERLESS_REPLACES_FULLSCREEN"),
                    ConfigManager.class.getMethod("sync", Class.class));
        } catch (ReflectiveOperationException | LinkageError e) {
            return new CleanroomFullscreen(null, null);
        }
    }

    boolean available() {
        return borderless != null;
    }

    boolean get() {
        if (!available()) {
            return false;
        }
        try {
            return borderless.getBoolean(null);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    void set(boolean value) {
        boolean previous = get();
        try {
            borderless.setBoolean(null, value);
            try {
                sync.invoke(null, borderless.getDeclaringClass());
            } catch (ReflectiveOperationException e) {
                borderless.setBoolean(null, previous);
                throw e;
            }
        } catch (ReflectiveOperationException e) {
            FacetMod.logger().warn("Could not save Cleanroom's borderless fullscreen setting", e);
        }
    }
}
