package net.minecraft.client.renderer;

public final class GLAllocation {
    public static int generateDisplayLists(int count) {
        if (count != 1) {
            throw new AssertionError("Only ModelBoat's unused patch-list allocation is expected in CPU bridge checks");
        }
        return 1;
    }
}
