/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

/** Implemented on {@code Entity} by {@code EntityTickNameMixin}: {@code getName()} cached
 * per world tick (an unnamed mob's name is a translation lookup). */
public interface TickName {

    String rvTickName();

    /** {@code TextFormatting.getTextWithoutFormattingCodes(name)}, cached while {@code name}
     * is this tick's cached name (same instance); computed directly otherwise. */
    String rvTickStripped(String name);
}
