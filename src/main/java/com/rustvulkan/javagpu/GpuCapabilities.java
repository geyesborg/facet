/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import com.rustvulkan.wgpu.WebGPU;
import com.rustvulkan.wgpu.WGPUAdapterInfo;
import com.rustvulkan.wgpu.WGPULimits;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * What this machine's GPU, driver and backend can do, and which renderer features are
 * therefore on. Every optional technique the renderer uses is a {@link Feature}; code
 * asks {@link #enabled} instead of assuming hardware. A feature is on only when
 * (1) the adapter supports what it needs, (2) no {@link DriverRule} blocks it for this
 * vendor/driver/backend, and (3) the user hasn't switched it off with
 * {@code -Drustvulkan.gpu.off=name,name} (names are the lower-case enum names, e.g.
 * {@code multi_draw_indirect}). The decision and its reason are logged once at startup.
 *
 * <p>Size limits are taken from the adapter (the WebGPU defaults are far below what
 * desktop GPUs allow), so buffers can be as large as the hardware permits.
 */
public final class GpuCapabilities {

    /** Optional renderer techniques. */
    public enum Feature {
        /** Indirect draws whose args carry firstInstance (per-draw record lookup). */
        INDIRECT_FIRST_INSTANCE,
        /** One multiDrawIndirect call for many draws (needs INDIRECT_FIRST_INSTANCE). */
        MULTI_DRAW_INDIRECT,
        /** GPU-side draw count for multiDrawIndirect (future GPU culling). */
        MULTI_DRAW_INDIRECT_COUNT,
        /** GPU timestamp queries for profiling. */
        TIMESTAMP_QUERY,
        /** Storage bindings / buffers above the 128/256 MiB WebGPU defaults. */
        LARGE_BUFFERS
    }

    /** A known-bad combination: blocks {@code feature} when {@code matches} holds. */
    public record DriverRule(Feature feature, Predicate<GpuCapabilities> matches, String reason) {
    }

    /** Known driver problems. Empty today; add a rule with the evidence instead of
     * disabling a feature for everyone. */
    private static final List<DriverRule> RULES = List.of();

    private static final long DEFAULT_STORAGE_BINDING = 128L << 20;
    private static final long DEFAULT_BUFFER = 256L << 20;

    public final String vendor;
    public final String device;
    public final String driver;
    public final String backend;
    public final String adapterType;
    public final int vendorId;
    public final int deviceId;
    /** Adapter limits as reported; requested verbatim at device creation. */
    public final long maxStorageBufferBindingSize;
    public final long maxBufferSize;
    private final Map<Feature, String> decisions = new EnumMap<>(Feature.class);
    /** Adapter feature ids to request at device creation. */
    final int[] requiredFeatures;

    private GpuCapabilities(MemorySegment adapter, MemorySegment limits, Arena arena) {
        MemorySegment info = arena.allocate(WGPUAdapterInfo.layout()).fill((byte) 0);
        WebGPU.wgpuAdapterGetInfo(adapter, info);
        vendor = Wgpu.stringView(WGPUAdapterInfo.vendor(info));
        device = Wgpu.stringView(WGPUAdapterInfo.device(info));
        driver = Wgpu.stringView(WGPUAdapterInfo.description(info));
        backend = backendName(WGPUAdapterInfo.backendType(info));
        adapterType = adapterTypeName(WGPUAdapterInfo.adapterType(info));
        vendorId = WGPUAdapterInfo.vendorID(info);
        deviceId = WGPUAdapterInfo.deviceID(info);
        WebGPU.wgpuAdapterInfoFreeMembers(info);
        maxStorageBufferBindingSize = WGPULimits.maxStorageBufferBindingSize(limits);
        maxBufferSize = WGPULimits.maxBufferSize(limits);

        Set<String> off = Set.of(System.getProperty("rustvulkan.gpu.off", "").toLowerCase(Locale.ROOT).split(","));
        boolean firstInstance = has(adapter, WebGPU.WGPUFeatureName_IndirectFirstInstance());
        boolean drawCount = has(adapter, WebGPU.WGPUNativeFeature_MultiDrawIndirectCount());
        boolean timestamps = has(adapter, WebGPU.WGPUFeatureName_TimestampQuery());
        decide(Feature.INDIRECT_FIRST_INSTANCE, firstInstance, off);
        decide(Feature.MULTI_DRAW_INDIRECT, firstInstance, off);
        decide(Feature.MULTI_DRAW_INDIRECT_COUNT, drawCount, off);
        decide(Feature.TIMESTAMP_QUERY, timestamps, off);
        decide(Feature.LARGE_BUFFERS, maxStorageBufferBindingSize > DEFAULT_STORAGE_BINDING
                && maxBufferSize > DEFAULT_BUFFER, off);
        // A feature depending on a disabled one is off too.
        if (!enabled(Feature.INDIRECT_FIRST_INSTANCE) && enabled(Feature.MULTI_DRAW_INDIRECT)) {
            decisions.put(Feature.MULTI_DRAW_INDIRECT, "needs indirect_first_instance");
        }
        requiredFeatures = java.util.stream.IntStream.of(
                firstInstance ? WebGPU.WGPUFeatureName_IndirectFirstInstance() : 0,
                drawCount ? WebGPU.WGPUNativeFeature_MultiDrawIndirectCount() : 0,
                timestamps ? WebGPU.WGPUFeatureName_TimestampQuery() : 0).filter(f -> f != 0).toArray();
    }

    /** Reads the adapter; {@code limits} must be a filled {@link WGPULimits}. */
    static GpuCapabilities probe(MemorySegment adapter, MemorySegment limits, Arena arena) {
        return new GpuCapabilities(adapter, limits, arena);
    }

    private static boolean has(MemorySegment adapter, int feature) {
        return WebGPU.wgpuAdapterHasFeature(adapter, feature) != 0;
    }

    private void decide(Feature feature, boolean supported, Set<String> off) {
        String name = feature.name().toLowerCase(Locale.ROOT);
        if (!supported) {
            decisions.put(feature, "unsupported by adapter");
        } else if (off.contains(name)) {
            decisions.put(feature, "disabled by -Drustvulkan.gpu.off");
        } else {
            for (DriverRule rule : RULES) {
                if (rule.feature() == feature && rule.matches().test(this)) {
                    decisions.put(feature, "blocked: " + rule.reason());
                    return;
                }
            }
            decisions.put(feature, null);
        }
    }

    public boolean enabled(Feature feature) {
        return decisions.containsKey(feature) && decisions.get(feature) == null;
    }

    /** Largest single storage binding the renderer may create. */
    public long storageBindingLimit() {
        long cap = enabled(Feature.LARGE_BUFFERS) ? Math.min(maxStorageBufferBindingSize, maxBufferSize)
                : DEFAULT_STORAGE_BINDING;
        // Bindings are u32-sized on most backends; keep a 4-byte-aligned value below 4 GiB.
        return Math.min(cap, (1L << 32) - 4) & ~3L;
    }

    /** One startup line: adapter, driver, limits and every feature decision. */
    public String summary() {
        String features = decisions.entrySet().stream()
                .map(e -> e.getKey().name().toLowerCase(Locale.ROOT) + "=" + (e.getValue() == null ? "on" : "off(" + e.getValue() + ")"))
                .collect(Collectors.joining(" "));
        return "gpu " + device + " [" + vendor + " 0x" + Integer.toHexString(vendorId) + ", " + adapterType + ", "
                + backend + "] driver=\"" + driver + "\" maxStorageBinding=" + (maxStorageBufferBindingSize >> 20)
                + "MiB maxBuffer=" + (maxBufferSize >> 20) + "MiB " + features;
    }

    private static String backendName(int type) {
        if (type == WebGPU.WGPUBackendType_Vulkan()) {
            return "vulkan";
        }
        if (type == WebGPU.WGPUBackendType_D3D12()) {
            return "d3d12";
        }
        if (type == WebGPU.WGPUBackendType_Metal()) {
            return "metal";
        }
        if (type == WebGPU.WGPUBackendType_OpenGL() || type == WebGPU.WGPUBackendType_OpenGLES()) {
            return "gl";
        }
        return "other(" + type + ")";
    }

    private static String adapterTypeName(int type) {
        if (type == WebGPU.WGPUAdapterType_DiscreteGPU()) {
            return "discrete";
        }
        if (type == WebGPU.WGPUAdapterType_IntegratedGPU()) {
            return "integrated";
        }
        if (type == WebGPU.WGPUAdapterType_CPU()) {
            return "cpu";
        }
        return "unknown";
    }
}
