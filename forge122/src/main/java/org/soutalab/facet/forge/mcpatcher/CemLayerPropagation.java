package org.soutalab.facet.forge.mcpatcher;

import java.util.Map;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;

/**
 * Layer propagation operations for the CEM render seat (SHADOW-Q0036 contract rows 5/6,
 * residual of q-facet-shadow-0037): the Facet-native forms of the two vanilla
 * {@link ModelBase} propagation operations that layer models rely on.
 *
 * <p>Vanilla layer renderers copy the three model attributes ({@code swingProgress},
 * {@code isRiding}, {@code isChild}) from the main model via
 * {@link ModelBase#setModelAttributes(ModelBase)} and reproduce the main model's pose in
 * their own {@code setRotationAngles}. A CEM program instead overwrites the main model's
 * part transforms at render time (see {@link CemRenderRuntime}), after
 * {@code setRotationAngles} has run, so the layer model must receive the driven pose
 * explicitly: the six per-part quantities of {@code ModelBase.copyModelAngles}
 * (rotateAngleX/Y/Z + rotationPointX/Y/Z) for every part both models share, on top of the
 * three attribute quantities.</p>
 */
public final class CemLayerPropagation {

    private CemLayerPropagation() {}

    /**
     * {@code ModelBase.copyModelAngles} equivalent: copies the six pose quantities. The
     * target's pre-CEM pose is snapshotted before its first write so
     * {@link CemRenderRuntime#invalidateAll()} restores it on reload or program removal.
     */
    public static void copyModelAngles(ModelRenderer source, ModelRenderer target) {
        if (source == null || target == null) {
            return;
        }
        CemRenderRuntime.snapshotLayerBaseline(target);
        target.rotateAngleX = source.rotateAngleX;
        target.rotateAngleY = source.rotateAngleY;
        target.rotateAngleZ = source.rotateAngleZ;
        target.rotationPointX = source.rotationPointX;
        target.rotationPointY = source.rotationPointY;
        target.rotationPointZ = source.rotationPointZ;
    }

    /** {@code ModelBase.setModelAttributes} equivalent: copies the three model attributes. */
    public static void copyModelAttributes(ModelBase source, ModelBase target) {
        if (source == null || target == null) {
            return;
        }
        target.swingProgress = source.swingProgress;
        target.isRiding = source.isRiding;
        target.isChild = source.isChild;
    }

    /**
     * Full main-&gt;layer propagation: the three attributes plus the six pose quantities for
     * every part id that resolves on both models under {@code adapter}. Returns the number
     * of parts propagated (0 when the models share no resolvable part).
     */
    public static int propagate(ModelBase mainModel, ModelBase layerModel,
            CemAdapterRegistry.Adapter adapter) {
        if (mainModel == null || layerModel == null || adapter == null || mainModel == layerModel) {
            return 0;
        }
        copyModelAttributes(mainModel, layerModel);
        Map<String, ModelRenderer> mainParts = CemAdapterRegistry.resolveParts(mainModel, adapter);
        Map<String, ModelRenderer> layerParts = CemAdapterRegistry.resolveParts(layerModel, adapter);
        int propagated = 0;
        for (Map.Entry<String, ModelRenderer> e : mainParts.entrySet()) {
            ModelRenderer layerPart = layerParts.get(e.getKey());
            if (layerPart != null) {
                copyModelAngles(e.getValue(), layerPart);
                propagated++;
            }
        }
        return propagated;
    }
}
