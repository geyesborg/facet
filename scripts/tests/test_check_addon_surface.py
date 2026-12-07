import importlib.util
from pathlib import Path
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "check_addon_surface.py"
spec = importlib.util.spec_from_file_location("check_addon_surface", SCRIPT)
surface = importlib.util.module_from_spec(spec)
spec.loader.exec_module(surface)

MIXINS = "forge122/src/main/java/org/soutalab/facet/forge/mixin"

FUNNEL_MIXIN = """package org.soutalab.facet.forge.mixin.core;
@Mixin(World.class)
public class WorldCombinedLightMixin {
    @WrapMethod(method = { "func_175626_b", "getCombinedLight" }, require = 0)
    private int funnel(BlockPos pos, int lightValue, Operation<Integer> original) { return 0; }
}
"""

RENDER_GLOBAL = """package org.soutalab.facet.forge.mixin.core.terrain;
@Mixin(RenderGlobal.class)
public class RenderGlobalMixin {
    @Overwrite
    public void markBlocksForUpdate(int a, int b, int c, int d, int e, int f, boolean g) {}
}
"""


def mixin(name, body):
    return ("package org.soutalab.facet.forge.mixin.core;\n"
            f"@Mixin({name}.class)\npublic class SyntheticMixin {{\n{body}\n}}\n")


class AddonSurfaceTests(unittest.TestCase):
    def tree(self, tmp, extra_mixins=None, funnel=FUNNEL_MIXIN, render_global=RENDER_GLOBAL):
        root = Path(tmp)
        files = {
            "core/WorldCombinedLightMixin.java": funnel,
            "core/terrain/RenderGlobalMixin.java": render_global,
        }
        if extra_mixins:
            files.update(extra_mixins)
        for relative, text in files.items():
            if text is None:
                continue
            path = root / MIXINS / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding="utf-8")
        return root

    def test_consistent_tree_passes(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.assertEqual(surface.check(self.tree(tmp)), [])

    def test_head_cancel_on_entity_brightness_is_reported(self):
        bad = mixin("Entity", """    @Inject(method = "func_70070_b", at = @At("HEAD"), cancellable = true, require = 0)
    private void hook(CallbackInfoReturnable<Integer> info) {}""")
        with tempfile.TemporaryDirectory() as tmp:
            problems = surface.check(self.tree(tmp, {"core/BadMixin.java": bad}))
            self.assertTrue(any("II-2" in problem for problem in problems), problems)

    def test_head_cancel_on_packed_lightmap_coords_is_reported(self):
        bad = mixin("BlockState", """    @Inject(method = "func_185484_c", at = @At("HEAD"), cancellable = true, require = 0)
    private void hook(CallbackInfoReturnable<Integer> info) {}""")
        with tempfile.TemporaryDirectory() as tmp:
            problems = surface.check(self.tree(tmp, {"core/BadMixin.java": bad}))
            self.assertTrue(any("II-1" in problem for problem in problems), problems)

    def test_wrap_on_combined_light_call_site_is_reported(self):
        bad = mixin("TileEntityRendererDispatcher", """    @WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getCombinedLight(Lnet/minecraft/util/math/BlockPos;I)I"), require = 0)
    private int hook(World world, BlockPos pos, int lightValue, Operation<Integer> original) { return 0; }""")
        with tempfile.TemporaryDirectory() as tmp:
            problems = surface.check(self.tree(tmp, {"core/BadMixin.java": bad}))
            self.assertTrue(any("II-4" in problem for problem in problems), problems)

    def test_second_funnel_is_reported(self):
        bad = mixin("World", """    @WrapMethod(method = "func_175626_b")
    private int hook(BlockPos pos, int lightValue, Operation<Integer> original) { return 0; }""")
        with tempfile.TemporaryDirectory() as tmp:
            problems = surface.check(self.tree(tmp, {"core/BadMixin.java": bad}))
            self.assertTrue(any("II-7" in problem for problem in problems), problems)

    def test_injection_on_ledger_point_without_require_is_reported(self):
        bad = mixin("Particle", """    @Inject(method = "func_189214_a", at = @At("HEAD"))
    private void hook(CallbackInfoReturnable<Integer> info) {}""")
        with tempfile.TemporaryDirectory() as tmp:
            problems = surface.check(self.tree(tmp, {"core/BadMixin.java": bad}))
            self.assertTrue(any("require" in problem and "II-3" in problem
                                for problem in problems), problems)

    def test_missing_funnel_is_reported(self):
        with tempfile.TemporaryDirectory() as tmp:
            problems = surface.check(self.tree(tmp, funnel=None))
            self.assertTrue(any("II-7" in problem for problem in problems), problems)

    def test_missing_overwrite_is_reported(self):
        with tempfile.TemporaryDirectory() as tmp:
            problems = surface.check(self.tree(tmp, render_global=None))
            self.assertTrue(any("II-6" in problem for problem in problems), problems)

    def test_repository_tree_passes(self):
        self.assertEqual(surface.check(), [])


if __name__ == "__main__":
    unittest.main()
