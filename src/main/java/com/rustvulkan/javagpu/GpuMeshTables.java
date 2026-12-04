/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import net.minecraft.block.state.IBlockState;

/**
 * Binary state/model/quad tables in the exact WGSL struct layout validated by
 * the offline replay harness. All values are little-endian payload words;
 * floats are stored as their raw IEEE bits. This class performs no GPU work,
 * so it is independently testable and reload lifecycle stays explicit.
 */
public final class GpuMeshTables {
    public static final int FACT_WORDS = 24;
    public static final int MODEL_WORDS = 64;
    public static final int QUAD_WORDS = 40;

    public static final class Packed {
        public final int[] facts;
        public final int[] models;
        public final int[] quads;
        public final int factCount;
        public final int modelCount;
        public final int quadCount;

        private Packed(int[] facts, int[] models, int[] quads) {
            this.facts = facts;
            this.models = models;
            this.quads = quads;
            factCount = facts.length / FACT_WORDS;
            modelCount = models.length / MODEL_WORDS;
            quadCount = quads.length / QUAD_WORDS;
        }
    }

    private GpuMeshTables() {
    }

    public static Packed pack(GpuMeshTable table) {
        Map<IBlockState, GpuMeshTable.Facts> factsMap = table.factsSnapshot();
        Map<Integer, GpuMeshTable.Model> modelMap = table.modelsSnapshot();
        int maxFact = 0;
        for (GpuMeshTable.Facts facts : factsMap.values()) {
            maxFact = Math.max(maxFact, facts.stateId);
        }
        int[] factsWords = new int[(maxFact + 1) * FACT_WORDS];
        List<GpuMeshTable.Facts> orderedFacts = new ArrayList<>(factsMap.values());
        orderedFacts.sort(Comparator.comparingInt(f -> f.stateId));
        for (GpuMeshTable.Facts facts : orderedFacts) {
            int b = facts.stateId * FACT_WORDS;
            factsWords[b] = facts.renderType;
            factsWords[b + 1] = facts.layerMask;
            factsWords[b + 2] = facts.opaqueCube ? 1 : 0;
            factsWords[b + 3] = facts.fullCube ? 1 : 0;
            factsWords[b + 4] = facts.lightValue;
            factsWords[b + 5] = facts.lightOpacity;
            factsWords[b + 6] = facts.offsetType;
            factsWords[b + 7] = facts.classBits;
            for (int i = 0; i < 3; i++) {
                factsWords[b + 8 + i] = Float.floatToRawIntBits(facts.bbox[i]);
                factsWords[b + 12 + i] = Float.floatToRawIntBits(facts.bbox[i + 3]);
            }
            factsWords[b + 16] = facts.materialFlags;
            factsWords[b + 17] = facts.liquidLevel;
            factsWords[b + 18] = facts.fullBlock ? 1 : 0;
            factsWords[b + 19] = facts.faceShapeSolid;
            factsWords[b + 20] = facts.tintKind;
            factsWords[b + 21] = facts.tintConstant;
            factsWords[b + 22] = facts.lightPackedKind;
            factsWords[b + 23] = Float.floatToRawIntBits(facts.aoLightValue);
        }

        int maxModel = 0;
        for (int id : modelMap.keySet()) {
            maxModel = Math.max(maxModel, id);
        }
        List<GpuMeshTable.Model> ordered = new ArrayList<>(modelMap.values());
        ordered.sort(Comparator.comparingInt(m -> m.id));

        // Variant model records are appended after the dense main table. Their
        // base depends only on the maximum main-table id, exactly like the
        // harness; iteration order is sorted so tables are deterministic.
        int variantTotal = 0;
        for (GpuMeshTable.Model model : ordered) {
            if (model.weighted) {
                variantTotal += model.variants.size();
            }
        }
        int[] modelWords = new int[(maxModel + 1 + variantTotal) * MODEL_WORDS];
        List<int[]> quadChunks = new ArrayList<>();
        int quadCount = 0;
        int variantCursor = maxModel + 1;
        for (GpuMeshTable.Model model : ordered) {
            int base = model.id * MODEL_WORDS;
            modelWords[base + 56] = model.ambientOcclusion ? 1 : 0;
            if (model.weighted) {
                modelWords[base + 58] = model.variants.size();
                modelWords[base + 59] = variantCursor;
                int totalWeight = 0;
                for (GpuMeshTable.Variant variant : model.variants) {
                    totalWeight += variant.weight;
                    int variantBase = variantCursor * MODEL_WORDS;
                    quadCount += fillModel(modelWords, variantBase, variant.quads, quadChunks, quadCount);
                    modelWords[variantBase + 61] = variant.weight;
                    variantCursor++;
                }
                modelWords[base + 60] = totalWeight;
            } else {
                quadCount += fillModel(modelWords, base, model.quads, quadChunks, quadCount);
            }
        }

        int[] quadWords = new int[quadCount * QUAD_WORDS];
        int at = 0;
        for (int[] chunk : quadChunks) {
            System.arraycopy(chunk, 0, quadWords, at, chunk.length);
            at += chunk.length;
        }
        return new Packed(factsWords, modelWords, quadWords);
    }

    /** Appends one model's four-layer/seven-list quad table. {@code quadBase}
     * is the number of complete quads already appended before this call. */
    private static int fillModel(int[] models, int modelBase, GpuMeshTable.QuadLists lists,
            List<int[]> chunks, int quadBase) {
        int appended = 0;
        int total = 0;
        for (int layer = 0; layer < 4; layer++) {
            for (int faceList = 0; faceList < 7; faceList++) {
                int listIndex = layer * 7 + faceList;
                List<GpuMeshTable.Quad> quads = lists.lists[listIndex];
                int base = quadBase + appended;
                int count = quads.size();
                for (GpuMeshTable.Quad quad : quads) {
                    int[] words = new int[QUAD_WORDS];
                    System.arraycopy(quad.data, 0, words, 0, QUAD_DATA_COPY_INTS);
                    System.arraycopy(quad.meta, 0, words, 28, 12);
                    chunks.add(words);
                    appended++;
                }
                int slot = modelBase + (listIndex >> 1) * 4;
                if ((listIndex & 1) == 0) {
                    models[slot] = base;
                    models[slot + 1] = count;
                } else {
                    models[slot + 2] = base;
                    models[slot + 3] = count;
                }
                total += count;
            }
        }
        models[modelBase + 57] = total;
        return appended;
    }

    private static final int QUAD_DATA_COPY_INTS = 28;
}
