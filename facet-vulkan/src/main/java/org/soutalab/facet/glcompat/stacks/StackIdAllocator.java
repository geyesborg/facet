package org.soutalab.facet.glcompat.stacks;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


public final class StackIdAllocator {
    private static final int STATIC_BASE = 4096;
    private static final int STATIC_CAPACITY = 16;

    private static int next = -1;
    private static int perContext = -1;
    private static int staticNext;

    private StackIdAllocator() {}

    public static void beginContext() {
        // One context is built at a time under the class lock. Beginning
        // again mid-context reset the counter to 0, so the outer
        // context's remaining stacks were handed ids its earlier stacks
        // already own, and the two registrations alias one slot in the
        // per-context stackById table. Refuse the re-entry instead of
        // silently duplicating ids.
        if (next >= 0) {
            throw new IllegalStateException("stack id context already begun");
        }
        next = 0;
    }

    public static void endContext() {
        if (next < 0) {
            throw new IllegalStateException("stack id context ended without begin");
        }
        if (perContext == -1) {
            perContext = next;
        } else if (next != perContext) {
            int count = next;
            next = -1;
            throw new IllegalStateException("stack id count changed across contexts: " + perContext + " -> " + count);
        }
        next = -1;
    }

    public static int nextId() {
        if (next < 0) {
            return -1;
        }
        // Per-context ids index the stackById table sized capacity(),
        // whose top STATIC_CAPACITY slots belong to the static ids.
        // nextStaticId already refuses to overrun its range; this side
        // did not, so a context with more than STATIC_BASE stacks was
        // handed ids aliasing the static slots (and past capacity(),
        // an unnamed array-index error at registration). Refuse at the
        // boundary the same way.
        if (next >= STATIC_BASE) {
            throw new IllegalStateException("per-context stack id capacity exceeded");
        }
        return next++;
    }

    public static int nextStaticId() {
        if (staticNext >= STATIC_CAPACITY) {
            throw new IllegalStateException("static stack id capacity exceeded");
        }
        return STATIC_BASE + staticNext++;
    }

    public static int capacity() {
        return STATIC_BASE + STATIC_CAPACITY;
    }
}
