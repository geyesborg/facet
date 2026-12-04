/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

/** Implemented on {@code ModelRenderer} by {@code ModelRendererMixin}: the part's node
 * index within the registered model that last resolved it, so per-draw lookups skip the
 * binding's identity map. */
public interface NodeIndexed {

    /** The cached node index for {@code model}, or -1. */
    int rvNode(int model);

    void rvSetNode(int model, int node);
}
