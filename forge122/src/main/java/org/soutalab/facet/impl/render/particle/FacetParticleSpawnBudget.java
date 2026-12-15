package org.soutalab.facet.impl.render.particle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Per-type particle spawn throttling (issue #429 section 12).
 * <p>
 * Facet's particle work so far is the GPU expansion of what the game already spawned; the CPU-side spawn
 * volume is untouched. A mod farm, a rain system or a large explosion can spawn thousands of particles a
 * tick, and every one of them is then simulated and drawn until it dies. This class is the throttle: it
 * decides, per particle type, whether a spawn request is admitted, at a rate the player sets (0 = none, 1 =
 * vanilla).
 * <p>
 * <b>Deterministic, not random.</b> Each type carries an accumulator; a spawn is admitted when the
 * accumulator crosses one, and the remainder carries into the next request. At rate 0.25 every fourth
 * request is admitted, at 0.5 every second, spread evenly over the tick rather than in random bursts - so an
 * effect that is thinned out still looks like the effect, and the admitted count over any window is exactly
 * {@code rate * requested} to within one particle. Random sampling was rejected for that reason: it wastes
 * the budget on clumps and leaves gaps.
 * <p>
 * <b>Default is vanilla.</b> With no configuration the default rate is 1.0 and nothing is ever dropped; the
 * throttle only exists once a rate is lower. The per-type table overrides the default for one particle id,
 * which is what "per type" means for the game: vanilla particle ids 0..47 plus whatever a mod registers
 * through {@code ParticleManager.registerParticle}.
 * <p>
 * <b>What is not throttled.</b> Nothing else: the class never touches the particle's simulation, its light
 * lookup or its render path, and it never reorders spawns. A dropped spawn is a spawn the game never made,
 * exactly as if the effect had emitted fewer particles.
 * <p>
 * Thread: client main thread only, like the spawn path itself. No locks, no allocation on the admit path.
 */
public final class FacetParticleSpawnBudget {

    /** Spawn requests admitted at most once per tick per type, whatever the rate, is not a rule here. */
    private double defaultRate = 1.0;
    /** Per-type rates; a type without an entry takes {@link #defaultRate}. */
    private final Map<Integer, Double> rates = new HashMap<>();
    /** Carry per type, in request units: {@code accumulate(rate) - 1} when admitted. */
    private final Map<Integer, Double> carry = new HashMap<>();
    /**
     * {@link #isThrottlingAnything()}'s answer, settled by {@link #configure} - the only writer of
     * {@link #defaultRate} and {@link #rates}. The spawn seat asks it on every spawn request, so it is
     * a field read rather than a rebuild of {@link #throttledTypes()} (a list, an iterator and a sort
     * per spawn, with the throttle off).
     */
    private boolean throttling;

    private long requested;
    private long admitted;
    private long dropped;
    private final Map<Integer, long[]> perTypeCounters = new TreeMap<>();

    /** {@return the rate a type is throttled at: its override, else the default}. */
    public double rateFor(int particleId) {
        Double rate = rates.get(particleId);
        return rate == null ? defaultRate : rate;
    }

    /**
     * Sets the throttle. A rate outside 0..1 is clamped; a null map clears the per-type overrides. Changing the
     * configuration resets the carries, so a type's next request after a change starts from a clean accumulator
     * rather than from the previous rate's debt.
     */
    public void configure(double defaultRate, Map<Integer, Double> perType) {
        this.defaultRate = clamp(defaultRate);
        this.rates.clear();
        if (perType != null) {
            for (Map.Entry<Integer, Double> entry : perType.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    this.rates.put(entry.getKey(), clamp(entry.getValue()));
                }
            }
        }
        this.throttling = this.defaultRate < 1.0 || !throttledTypes().isEmpty();
        this.carry.clear();
    }

    /** {@return whether one spawn request of {@code particleId} is admitted}. */
    public boolean allow(int particleId) {
        requested++;
        double rate = rateFor(particleId);
        if (rate >= 1.0) {
            admitted++;
            note(particleId, true);
            return true;
        }
        if (rate <= 0.0) {
            dropped++;
            note(particleId, false);
            return false;
        }
        double next = carry.getOrDefault(particleId, 0.0) + rate;
        if (next >= 1.0) {
            carry.put(particleId, next - 1.0);
            admitted++;
            note(particleId, true);
            return true;
        }
        carry.put(particleId, next);
        dropped++;
        note(particleId, false);
        return false;
    }

    private void note(int particleId, boolean admit) {
        long[] counters = perTypeCounters.computeIfAbsent(particleId, id -> new long[2]);
        counters[admit ? 0 : 1]++;
    }

    /** Drops the counters and carries but keeps the configuration; a leg reads a clean window with this. */
    public void resetCounters() {
        requested = 0;
        admitted = 0;
        dropped = 0;
        perTypeCounters.clear();
        carry.clear();
    }

    public long requested() {
        return requested;
    }

    public long admitted() {
        return admitted;
    }

    public long dropped() {
        return dropped;
    }

    /** {@return the particle ids with traffic, each as {admitted, dropped}}, ordered by id}. */
    public Map<Integer, long[]> perType() {
        Map<Integer, long[]> copy = new LinkedHashMap<>();
        for (Map.Entry<Integer, long[]> entry : perTypeCounters.entrySet()) {
            copy.put(entry.getKey(), entry.getValue().clone());
        }
        return copy;
    }

    /** {@return the ids whose rate is below 1 (the configured overrides)}, ordered by id}. */
    public List<Integer> throttledTypes() {
        List<Integer> ids = new ArrayList<>();
        for (Map.Entry<Integer, Double> entry : rates.entrySet()) {
            if (entry.getValue() != null && entry.getValue() < 1.0) {
                ids.add(entry.getKey());
            }
        }
        ids.sort(Integer::compareTo);
        return ids;
    }

    public boolean isThrottlingAnything() {
        return throttling;
    }

    /** {@return one line for diagnostics: the win, per-type drops and the effective default}. */
    public String summary() {
        StringBuilder text = new StringBuilder();
        text.append("particleSpawnBudget defaultRate=").append(defaultRate)
                .append(" requested=").append(requested)
                .append(" admitted=").append(admitted)
                .append(" dropped=").append(dropped);
        if (!perTypeCounters.isEmpty()) {
            text.append(" types=");
            boolean first = true;
            for (Map.Entry<Integer, long[]> entry : perTypeCounters.entrySet()) {
                if (!first) {
                    text.append(',');
                }
                first = false;
                text.append(entry.getKey()).append(':').append(entry.getValue()[0]).append('/')
                        .append(entry.getValue()[1]);
            }
        }
        return text.toString();
    }

    private static double clamp(double rate) {
        if (Double.isNaN(rate)) {
            return 1.0;
        }
        return Math.max(0.0, Math.min(1.0, rate));
    }
}
