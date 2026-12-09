/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

/**
 * First-person hand state and matrices for the Java renderer — a direct port
 * of the Rust renderer's {@code first_person.rs}, which itself ports vanilla's
 * {@code ItemRenderer} transform chain. {@code FirstPersonCapture.writeHand}
 * already funnels every hand's game state into one place; the Java renderer
 * reads the same inputs and composes the hand root here instead of in Rust.
 */
public final class JavaFirstPerson {
    public static final int KIND_ARM = 1;
    public static final int KIND_ITEM = 2;
    private static final int USE_EAT = 2;
    private static final int USE_DRINK = 3;
    private static final int USE_BOW = 5;

    /** One hand's captured state for the frame; slot 0 main, 1 off. */
    public static final class Hand {
        public int kind;
        public boolean right;
        public float swing;
        /** {@code 1 - equippedProgress}, 0 fully raised. */
        public float equip;
        public int using;
        public float useTicks;
        public float maxUse;
        public final float[] base = new float[16];
        public final float[] proj = new float[16];
        public boolean present;
    }

    private static final Hand[] HANDS = {new Hand(), new Hand()};

    private JavaFirstPerson() {
    }

    public static Hand hand(int slot) {
        return HANDS[slot];
    }

    /** {@code FirstPersonCapture.writeHand}: one hand's game state plus the
     * live modelview (hurt tilt, view bob, arm lag) and the hand projection
     * vanilla already set up. */
    public static void capture(int slot, int kind, boolean right, float swing, float equip,
            int using, float useTicks, float maxUse, float[] base, float[] proj) {
        if (slot < 0 || slot > 1) {
            return;
        }
        Hand hand = HANDS[slot];
        hand.kind = kind;
        hand.right = right;
        hand.swing = swing;
        hand.equip = equip;
        hand.using = using;
        hand.useTicks = useTicks;
        hand.maxUse = maxUse;
        System.arraycopy(base, 0, hand.base, 0, 16);
        System.arraycopy(proj, 0, hand.proj, 0, 16);
        hand.present = true;
    }

    /** Poses of this hand carry the complete modelview themselves. */
    private static final int KIND_RAW = 3;

    /** A hand whose vanilla body runs: only the hand projection is recorded. */
    public static void captureRaw(int slot, boolean right, float[] proj) {
        Hand hand = HANDS[slot];
        hand.kind = KIND_RAW;
        hand.right = right;
        System.arraycopy(proj, 0, hand.proj, 0, 16);
        hand.present = true;
    }

    /** Frame end: hands not re-captured next frame stay gone. */
    public static void frameRendered() {
        HANDS[0].present = false;
        HANDS[1].present = false;
    }

    /** The hand's model-space root in GL eye space — post-multiplied chain,
     * GlStateManager semantics, mirroring {@code Hand::matrix}. */
    public static void matrix(Hand hand, float[] out) {
        if (hand.kind == KIND_RAW) {
            java.util.Arrays.fill(out, 0.0F);
            out[0] = out[5] = out[10] = out[15] = 1.0F;
            return;
        }
        float[] m = hand.base.clone();
        float s = hand.right ? 1.0F : -1.0F;
        if (hand.kind == KIND_ARM) {
            m = arm(m, s, hand.equip, hand.swing);
        } else if (hand.using != 0) {
            switch (hand.using) {
                case USE_EAT, USE_DRINK -> {
                    m = eat(m, s, hand.useTicks, hand.maxUse);
                    m = side(m, s, hand.equip);
                }
                case USE_BOW -> m = bow(m, s, hand.equip, hand.maxUse - hand.useTicks);
                default -> m = side(m, s, hand.equip);
            }
        } else {
            float root = (float) Math.sqrt(hand.swing);
            m = translate(m, s * -0.4F * sin(root * Math.PI), 0.2F * sin(root * Math.PI * 2),
                    -0.2F * sin(hand.swing * Math.PI));
            m = side(m, s, hand.equip);
            float f = sin(hand.swing * hand.swing * Math.PI);
            m = rotate(m, s * (45.0F + f * -20.0F), 0, 1, 0);
            float f1 = sin(root * Math.PI);
            m = rotate(m, s * f1 * -20.0F, 0, 0, 1);
            m = rotate(m, f1 * -80.0F, 1, 0, 0);
            m = rotate(m, s * -45.0F, 0, 1, 0);
        }
        System.arraycopy(m, 0, out, 0, 16);
    }

    private static float sin(double v) {
        return (float) Math.sin(v);
    }

    /** Column-major post-multiply: out = m · T(x,y,z). */
    private static float[] translate(float[] m, float x, float y, float z) {
        float[] t = new float[16];
        t[0] = t[5] = t[10] = t[15] = 1;
        t[12] = x;
        t[13] = y;
        t[14] = z;
        return mul(m, t);
    }

    /** Column-major post-multiply: out = m · R(degrees, axis). */
    private static float[] rotate(float[] m, float degrees, float ax, float ay, float az) {
        if (degrees == 0.0F) {
            return m;
        }
        double rad = Math.toRadians(degrees);
        float c = (float) Math.cos(rad);
        float s = (float) Math.sin(rad);
        float ic = 1.0F - c;
        float len = (float) Math.sqrt(ax * ax + ay * ay + az * az);
        ax /= len;
        ay /= len;
        az /= len;
        float[] r = new float[16];
        r[0] = ax * ax * ic + c;
        r[1] = ax * ay * ic + az * s;
        r[2] = ax * az * ic - ay * s;
        r[4] = ay * ax * ic - az * s;
        r[5] = ay * ay * ic + c;
        r[6] = ay * az * ic + ax * s;
        r[8] = az * ax * ic + ay * s;
        r[9] = az * ay * ic - ax * s;
        r[10] = az * az * ic + c;
        r[15] = 1;
        return mul(m, r);
    }

    private static float[] scale(float[] m, float x, float y, float z) {
        float[] sc = new float[16];
        sc[0] = x;
        sc[5] = y;
        sc[10] = z;
        sc[15] = 1;
        return mul(m, sc);
    }

    /** Column-major out = a · b. */
    private static float[] mul(float[] a, float[] b) {
        float[] out = new float[16];
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                out[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1]
                        + a[8 + r] * b[c * 4 + 2] + a[12 + r] * b[c * 4 + 3];
            }
        }
        return out;
    }

    /** {@code renderArmFirstPerson}: the bare arm, swinging when empty-handed. */
    private static float[] arm(float[] m, float s, float equip, float swing) {
        float root = (float) Math.sqrt(swing);
        m = translate(m, s * (-0.3F * sin(root * Math.PI) + 0.64000005F),
                0.4F * sin(root * Math.PI * 2) - 0.6F + equip * -0.6F,
                -0.4F * sin(swing * Math.PI) - 0.71999997F);
        m = rotate(m, s * 45.0F, 0, 1, 0);
        m = rotate(m, s * sin(root * Math.PI) * 70.0F, 0, 1, 0);
        m = rotate(m, s * sin(swing * swing * Math.PI) * -20.0F, 0, 0, 1);
        m = translate(m, s * -1.0F, 3.6F, 3.5F);
        m = rotate(m, s * 120.0F, 0, 0, 1);
        m = rotate(m, 200.0F, 1, 0, 0);
        m = rotate(m, s * -135.0F, 0, 1, 0);
        return translate(m, s * 5.6F, 0.0F, 0.0F);
    }

    /** {@code transformSideFirstPerson}. */
    private static float[] side(float[] m, float s, float equip) {
        return translate(m, s * 0.56F, -0.52F + equip * -0.6F, -0.72F);
    }

    /** {@code transformEatFirstPerson}. */
    private static float[] eat(float[] m, float s, float ticks, float maxUse) {
        float progress = ticks / maxUse;
        if (progress < 0.8F) {
            m = translate(m, 0.0F, Math.abs((float) Math.cos(ticks / 4.0 * Math.PI) * 0.1F), 0.0F);
        }
        float f = 1.0F - (float) Math.pow(progress, 27);
        m = translate(m, f * 0.6F * s, f * -0.5F, 0.0F);
        m = rotate(m, s * f * 90.0F, 0, 1, 0);
        m = rotate(m, f * 10.0F, 1, 0, 0);
        return rotate(m, s * f * 30.0F, 0, 0, 1);
    }

    /** The bow draw pose; {@code drawn} is {@code maxUse - useTicks}. */
    private static float[] bow(float[] m, float s, float equip, float drawn) {
        m = side(m, s, equip);
        m = translate(m, s * -0.2785682F, 0.18344387F, 0.15731531F);
        m = rotate(m, -13.935F, 1, 0, 0);
        m = rotate(m, s * 35.3F, 0, 1, 0);
        m = rotate(m, s * -9.785F, 0, 0, 1);
        float pull = drawn / 20.0F;
        pull = Math.min((pull * pull + pull * 2.0F) / 3.0F, 1.0F);
        if (pull > 0.1F) {
            m = translate(m, 0.0F, (float) Math.sin((drawn - 0.1F) * 1.3) * (pull - 0.1F) * 0.004F, 0.0F);
        }
        m = translate(m, 0.0F, 0.0F, pull * 0.04F);
        m = scale(m, 1.0F, 1.0F, 1.0F + pull * 0.2F);
        return rotate(m, s * 45.0F, 0, -1, 0);
    }
}
