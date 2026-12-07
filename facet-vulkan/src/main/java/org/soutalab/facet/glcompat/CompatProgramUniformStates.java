package org.soutalab.facet.glcompat;

/**
 * Publishes locations for linked programs across shared contexts. Registry operations
 * share a monitor so a link can publish its locations only while its epoch is current.
 * The context that owns the source state alone records uploads. It may still hold a
 * reference after a relink or delete, so removal also invalidates that reference.
 */
final class CompatProgramUniformStates {

    private static final int INITIAL_CAPACITY = 16;

    private int[] keys = new int[INITIAL_CAPACITY];
    private long[] epochs = new long[INITIAL_CAPACITY];
    private CompatProgramUniformState[] values = new CompatProgramUniformState[INITIAL_CAPACITY];
    private int size;

    private long lastEpoch;

    private boolean memoPresent;
    private int memoProgram;
    private CompatProgramUniformState memoState;

    synchronized long invalidate(int program) {
        clearMemo(program);
        int slot = findSlot(program);
        CompatProgramUniformState retired = values[slot];
        if (retired != null) {
            retired.invalidate();
            removeAt(slot);
            slot = findSlot(program);
        }

        // Keep the new epoch even when there are no locations to publish.
        long epoch = ++lastEpoch;
        if (epoch == 0) {
            epoch = ++lastEpoch;
        }
        slot = reserve(program, slot);
        epochs[slot] = epoch;
        return epoch;
    }

    synchronized boolean storeLinkedProgram(int program, long epoch, int[] locations) {
        clearMemo(program);
        int slot = findSlot(program);
        if (epochs[slot] != epoch) {
            return false;
        }

        for (int location : locations) {
            if (location != -1) {
                CompatProgramUniformState linkedState = new CompatProgramUniformState(locations);
                slot = reserve(program, slot);
                values[slot] = linkedState;
                return true;
            }
        }
        return false;
    }

    synchronized CompatProgramUniformState get(int program) {
        if (memoPresent && memoProgram == program) {
            return memoState;
        }
        memoState = values[findSlot(program)];
        memoProgram = program;
        memoPresent = true;
        return memoState;
    }

    synchronized boolean contains(int program) {
        return values[findSlot(program)] != null;
    }

    private void clearMemo(int program) {
        if (memoPresent && memoProgram == program) {
            memoPresent = false;
            memoState = null;
        }
    }

    private int findSlot(int program) {
        int mask = keys.length - 1;
        int slot = home(program, mask);
        while (keys[slot] != program && occupied(slot)) {
            slot = (slot + 1) & mask;
        }
        return slot;
    }

    private boolean occupied(int slot) {
        // Key zero is legal. Its row is live if it has an epoch or locations.
        return keys[slot] != 0 || epochs[slot] != 0 || values[slot] != null;
    }

    private static int home(int program, int mask) {
        int mixed = program * 0x9E3779B9;
        return (mixed ^ (mixed >>> 16)) & mask;
    }

    private int reserve(int program, int slot) {
        if (occupied(slot)) {
            return slot;
        }
        if ((size + 1L) * 10 >= keys.length * 7L) {
            grow();
            slot = findSlot(program);
        }
        keys[slot] = program;
        size++;
        return slot;
    }

    private void removeAt(int gap) {
        int mask = keys.length - 1;
        int slot = (gap + 1) & mask;
        while (occupied(slot)) {
            int home = home(keys[slot], mask);
            // Move the entry if its probe from home would encounter the gap first.
            if (((gap - home) & mask) < ((slot - home) & mask)) {
                keys[gap] = keys[slot];
                epochs[gap] = epochs[slot];
                values[gap] = values[slot];
                gap = slot;
            }
            slot = (slot + 1) & mask;
        }
        keys[gap] = 0;
        epochs[gap] = 0;
        values[gap] = null;
        size--;
    }

    private void grow() {
        int[] oldKeys = keys;
        long[] oldEpochs = epochs;
        CompatProgramUniformState[] oldValues = values;
        int capacity = oldKeys.length * 2;
        int[] newKeys = new int[capacity];
        long[] newEpochs = new long[capacity];
        CompatProgramUniformState[] newValues = new CompatProgramUniformState[capacity];

        keys = newKeys;
        epochs = newEpochs;
        values = newValues;
        for (int i = 0; i < oldKeys.length; i++) {
            if (oldKeys[i] != 0 || oldEpochs[i] != 0 || oldValues[i] != null) {
                int slot = findSlot(oldKeys[i]);
                keys[slot] = oldKeys[i];
                epochs[slot] = oldEpochs[i];
                values[slot] = oldValues[i];
            }
        }
    }
}
