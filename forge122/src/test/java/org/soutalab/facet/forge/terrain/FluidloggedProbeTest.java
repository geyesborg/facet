package org.soutalab.facet.forge.terrain;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.world.chunk.Chunk;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.TestInstances;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The probe against stand-ins with the method shapes of Fluidlogged API 3, whose packed
 * positions are {@code char}s and whose vanilla chunk keeps one container for all sections.
 */
class FluidloggedProbeTest {

    public interface Action {
        void accept(char position, State fluid);
    }

    public record State(IBlockState state) {
        public IBlockState getState() {
            return state;
        }
    }

    public static class Container {
        final Map<Character, State> fluids = new TreeMap<>();
        int walks;

        public void forEach(Action action) {
            walks++;
            fluids.forEach(action::accept);
        }

        public int deserializeX(char position) {
            return 32 | (position & 15);
        }

        public int deserializeY(char position) {
            return position >> 8;
        }

        public int deserializeZ(char position) {
            return -16 | (position >> 4 & 15);
        }
    }

    public static class Capability {
        static Capability current;
        final Container container = new Container();

        public static Capability get(Object provider) {
            return current;
        }

        public Container getContainer(int y) {
            return container;
        }
    }

    public static class Throwing {
        public static Throwing get(Object provider) {
            throw new IllegalStateException("moved");
        }

        public Container getContainer(int y) {
            return null;
        }
    }

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    static Chunk chunk() throws ReflectiveOperationException {
        return TestInstances.allocate(Chunk.class);
    }

    static char position(int x, int y, int z) {
        return (char) (y << 8 | z << 4 | x);
    }

    @Test
    void readsTheLoggedFluidsOfTheAskedSections() throws Exception {
        Capability.current = new Capability();
        State water = new State(Blocks.WATER.getDefaultState());
        Map<Character, State> fluids = Capability.current.container.fluids;
        fluids.put(position(3, 47, 5), water);
        fluids.put(position(3, 48, 5), water);
        fluids.put(position(15, 255, 15), water);
        FluidloggedProbe probe = new FluidloggedProbe(Capability.class, State.class);

        List<String> read = new ArrayList<>();
        probe.forEachFluid(chunk(), 1, 2, (x, y, z, fluid) -> read.add(x + " " + y + " " + z + " " + fluid));
        assertTrue(probe.present(), "the char positions are read, not mistaken for another type");
        assertEquals(List.of("3 47 5 " + water.state()), read);
        assertEquals(1, Capability.current.container.walks, "one shared container is walked once");

        read.clear();
        probe.forEachFluid(chunk(), 15, 15, (x, y, z, fluid) -> read.add(x + " " + y + " " + z));
        assertEquals(List.of("15 255 15"), read, "a position past the sign bit of a short");
    }

    @Test
    void aFailureTurnsTheProbeOff() throws Exception {
        FluidloggedProbe probe = new FluidloggedProbe(Throwing.class, State.class);
        probe.forEachFluid(chunk(), 0, 0, (x, y, z, fluid) -> { });
        assertFalse(probe.present());
    }
}
