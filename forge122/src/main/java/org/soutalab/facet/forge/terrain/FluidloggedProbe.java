package org.soutalab.facet.forge.terrain;

import net.minecraft.block.state.IBlockState;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.fml.common.Loader;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;

/**
 * Facet's own probe of the Fluidlogged API (mod id {@code fluidlogged_api}): the terrain
 * scanner asks it for one chunk section's logged fluids, and the mesher renders those fluids
 * inside their (non-fluid) host blocks. The probe is reflective end to end - the API is an
 * optional mod, and the terrain lane must build and run identically when it is absent.
 * <p>
 * The API surface mirrored here is the one the mod publishes: the chunk capability
 * ({@code IFluidStateCapability.get(provider)} &rarr; {@code getContainer(y)}), the container's
 * {@code forEach} over (packed position, {@code FluidState}) with its
 * {@code deserializeX/Y/Z} decoders, and {@code FluidState.getState()}. Methods are found by
 * name because the packed position's type is not stable: version 3 made it a {@code char}. Any
 * failure - API moved, capability missing - turns the probe off with one log line, never an
 * exception in a build.
 */
public final class FluidloggedProbe {
    public static final String MODID = "fluidlogged_api";

    /** Receives one logged fluid: chunk-local {@code x} and {@code z}, block-space {@code y}. */
    interface Sink {
        void accept(int x, int y, int z, IBlockState fluid);
    }

    private final boolean present;
    private final Method capabilityGet;
    private final Method getContainer;
    private final Method fluidStateGetState;
    private final Method forEach;
    private final Method deserializeX;
    private final Method deserializeY;
    private final Method deserializeZ;
    private volatile boolean broken;

    private FluidloggedProbe() {
        present = false;
        capabilityGet = getContainer = fluidStateGetState = forEach = null;
        deserializeX = deserializeY = deserializeZ = null;
    }

    /** Binds the probe to the API's {@code IFluidStateCapability} and {@code FluidState}. */
    FluidloggedProbe(Class<?> capability, Class<?> fluidState) throws NoSuchMethodException {
        present = true;
        capabilityGet = method(capability, "get", 1);
        if (!Modifier.isStatic(capabilityGet.getModifiers())) {
            throw new NoSuchMethodException(capability.getName() + ".get is not static");
        }
        getContainer = method(capability, "getContainer", 1);
        fluidStateGetState = method(fluidState, "getState", 0);
        Class<?> container = getContainer.getReturnType();
        forEach = method(container, "forEach", 1);
        deserializeX = method(container, "deserializeX", 1);
        deserializeY = method(container, "deserializeY", 1);
        deserializeZ = method(container, "deserializeZ", 1);
    }

    private static Method method(Class<?> owner, String name, int parameters) throws NoSuchMethodException {
        for (Method method : owner.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == parameters) {
                return method;
            }
        }
        throw new NoSuchMethodException(owner.getName() + "." + name);
    }

    /** Resolves the API once. Never throws. */
    public static FluidloggedProbe resolve() {
        try {
            if (!Loader.isModLoaded(MODID)) {
                return new FluidloggedProbe();
            }
            return new FluidloggedProbe(
                    Class.forName("git.jbredwards.fluidlogged_api.api.capability.IFluidStateCapability"),
                    Class.forName("git.jbredwards.fluidlogged_api.api.util.FluidState"));
        } catch (Throwable failure) {
            reportOff(failure);
            return new FluidloggedProbe();
        }
    }

    private static void reportOff(Throwable failure) {
        Throwable cause = failure instanceof InvocationTargetException && failure.getCause() != null
                ? failure.getCause() : failure;
        System.out.println("[Facet] FACET_FLUIDLOGGED_OFF fluids inside blocks are not drawn: " + cause);
    }

    public boolean present() {
        return present && !broken;
    }

    /**
     * Hands {@code sink} every fluid logged in the chunk's sections {@code firstSection} to
     * {@code lastSection} (section Y indices, 0..15). Nothing when the API is absent.
     */
    void forEachFluid(Chunk chunk, int firstSection, int lastSection, Sink sink) {
        if (!present() || chunk == null) {
            return;
        }
        try {
            Object capability = capabilityGet.invoke(null, chunk);
            Object previous = null;
            for (int section = firstSection; capability != null && section <= lastSection; section++) {
                // The lookup takes a block-space Y. A vanilla chunk answers one container for all
                // of its sections, which is walked once and checked against the whole range.
                Object container = getContainer.invoke(capability, section << 4);
                if (container != null && container != previous) {
                    walk(container, firstSection, lastSection, sink);
                }
                previous = container;
            }
        } catch (Throwable failure) {
            broken = true;
            reportOff(failure);
        }
    }

    private void walk(Object container, int firstSection, int lastSection, Sink sink)
            throws ReflectiveOperationException {
        InvocationHandler handler = (proxy, method, args) -> {
            if (args != null && args.length == 2 && args[1] != null) {
                int y = (int) deserializeY.invoke(container, args[0]);
                if ((y >> 4) >= firstSection && (y >> 4) <= lastSection
                        && fluidStateGetState.invoke(args[1]) instanceof IBlockState fluid) {
                    sink.accept((int) deserializeX.invoke(container, args[0]) & 15, y,
                            (int) deserializeZ.invoke(container, args[0]) & 15, fluid);
                }
            }
            return null;
        };
        Class<?> consumerType = forEach.getParameterTypes()[0];
        forEach.invoke(container, Proxy.newProxyInstance(
                consumerType.getClassLoader(), new Class<?>[]{consumerType}, handler));
    }
}
