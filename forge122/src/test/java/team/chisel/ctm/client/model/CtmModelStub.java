package team.chisel.ctm.client.model;

import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;

import java.util.List;
import java.util.Map;

/** Supplies the CTM model namespace without loading the mod. */
public final class CtmModelStub extends SimpleBakedModel {
    public CtmModelStub() {
        super(List.of(), Map.of(), true, false, null, ItemCameraTransforms.DEFAULT, ItemOverrideList.NONE);
    }
}
