#!/usr/bin/env python3
"""Check production reflection name lookups carry SRG spellings for vanilla targets.

Twice on Dec 26, 2026 a merged feature reflected a vanilla Minecraft member by
its development (MCP) name only (`colorValue`, CEM part names like
`bipedHead`). String literals are not remapped, so in the shipped jar, where
vanilla members carry SRG names (`field_...` / `func_...`), the lookup missed
and the feature silently never applied; CI could not catch it because dev
names resolve there (#6284).

This checker scans production Java (`forge122`, `facet-vulkan`, `facet-core`
`src/main`, plus `facet-core/src/harness`, which ships inside the
distribution jar) for every route by which a name lookup can reach a member:

- literal lookups: `getDeclaredField` / `getField` / `getDeclaredMethod` /
  `getMethod` with a string-literal name, and `MethodHandles` finders
  (`findVirtual`, `findGetter`, `findStaticVarHandle`, ...) whose name
  argument is a literal;
- variable lookups: the same calls with a non-literal name expression
  (including concatenated literals, which are never guessed at);
- iteration in disguise: `.getName()` comparisons (`equals`, `startsWith`,
  ...) against a literal or a variable, in every spelling - direct
  (`f.getName().equals("colorValue")`), reversed
  (`"colorValue".equals(f.getName())`), through a local assigned from
  `getName()` (`String n = f.getName(); n.equals("colorValue")`), and
  `Objects.equals(f.getName(), "colorValue")` either way round - which is
  how a `getDeclaredFields()` / `getMethods()` scan matches a member by
  name;
- name-agnostic iteration itself (`getDeclaredFields()`, `getMethods()`,
  constructor lookups) carries no name and is allowed, only counted.

Every site found must match the classified census below exactly (file +
call + name/expression, with multiplicity). A new or changed site fails
until a person classifies it here with a reason: `vanilla-paired` (SRG proof is required:
either paired literal lookups, or the pinned tied-literal census of a
table-driven resolver - the SRG and MCP spellings that appear together in
a pairing unit, meaning one resolver/table call or array row carrying
both; an SRG spelling in an unrelated string, such as a log message,
proves nothing and does not count),
`srg-only` (resolves in the shipped jar; the dev miss is deliberate),
`mod` / `jdk` / `facet` (names the remapper never touches), or
`not-reflection` (a `getName()` comparison that is not member matching).
A stale census entry whose site has vanished also fails, so the table
cannot quietly stop describing the tree.

Named limits, not silent skips: ASM transformer member names and mixin
`@Accessor`/`@Shadow`/`@Inject` names are remapped by their own toolchains
and are not scanned; test code (`src/test`) is dev-only and not scanned;
a helper wrapper in a new file is still caught, because the wrapper body
contains the variable lookup site; a `switch` on `getName()` is not
scanned. Pairing proves an SRG spelling is
present, not that it is the right one - that remains review/live proof.
Exit status is 0 when clean and 1 when a problem is reported, like
`scripts/check_patch_groups.py`.
"""
from __future__ import annotations

from bisect import bisect_right
from collections import Counter
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parent.parent
MODULES = ("forge122", "facet-vulkan", "facet-core")
# Extra shipped trees beyond <module>/src/main: the facet-core harness is
# embedded in the distribution jar, so reflection there ships too.
EXTRA_TREES = ("facet-core/src/harness",)
SRG_NAME = re.compile(r"^(?:field|func)_\d+_[A-Za-z0-9_]+$")
STRING_LITERAL = re.compile(r'^\s*"((?:[^"\\]|\\.)*)"\s*$', re.S)
STRING = re.compile(r'"((?:[^"\\]|\\.)*)"')
LOOKUP = re.compile(r"\.(getDeclaredField|getField|getDeclaredMethod|getMethod)\s*\(")
HANDLE = re.compile(
    r"\.(findVirtual|findStatic|findSpecial|findGetter|findSetter|"
    r"findStaticGetter|findStaticSetter|findVarHandle|findStaticVarHandle)\s*\(")
GETNAME = re.compile(r"\.getName\(\)\s*\.\s*(equals|equalsIgnoreCase|startsWith|endsWith|contains|matches)\s*\(")
GETNAME_REVERSED = re.compile(
    r'"\x01(\d+)\x01"\s*\.\s*(equals|equalsIgnoreCase)\s*\(')
OBJECTS_EQUALS = re.compile(r"\bObjects\s*\.\s*equals\s*\(")
# A call that can carry an MCP/SRG pairing: a resolver wrapper
# (findField/resolveField/lookup...) or a table row (Map.entry).
PAIRING_CALL = re.compile(
    r"\b(?:Map\s*\.\s*entry|entry|(?:find|resolve|lookup|getDeclared|get)"
    r"(?:Field|Method|Member|Name)?\w*)\s*\(")
PLACEHOLDER = re.compile(r'"\x01(\d+)\x01"')
ITERATION = re.compile(
    r"\.(getDeclaredFields|getFields|getDeclaredMethods|getMethods|"
    r"getDeclaredConstructors|getConstructors|getDeclaredConstructor|getConstructor)\s*\(")
KINDS = ("literal", "variable", "getname_literal", "getname_variable")

# Classified census of production reflection name lookups. Keyed by file,
# not line, so unrelated edits do not churn it; a renamed name is a new
# site and must be reclassified deliberately. `pairs` maps an MCP literal
# to the SRG literal that must also be looked up in the same file;
# `srg_literals` pins the exact SRG spellings a table-driven vanilla
# resolver carries, so removing one pairing fails here.
CLASSIFIED = {
    'facet-core/src/main/java/org/soutalab/facet/core/mcpatcher/PackResourceSource.java': {
        'category': 'not-reflection', 'reason': 'ZipEntry.getName comparison, not a reflection lookup',
        'getname_literal': [('endsWith', '/')],
        'getname_variable': [('equals', 'listed')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLDebug.java': {
        'category': 'jdk', 'reason': 'LWJGL debug callback invoke handle',
        'literal': [('findVirtual', 'invoke')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java': {
        'category': 'facet', 'reason': 'Facet Matrix4fStack.curr',
        'literal': [('getDeclaredField', 'curr')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/GlTrampolines.java': {
        'category': 'jdk', 'reason': 'LWJGL FFM and java.lang.foreign names',
        'literal': [('getMethod', 'address'), ('getMethod', 'allocate'), ('getMethod', 'build'), ('getMethod',
            'ffmConfig'), ('getMethod', 'ffmConfigBuilder'), ('getMethod', 'ffmUpcall'), ('getMethod', 'ofAuto')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ShaderPack.java': {
        'category': 'not-reflection', 'reason': 'texture path from RawDefinition.getName, not a reflection lookup',
        'getname_literal': [('startsWith', '/')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/materialmap/VanillaBlockTags.java': {
        'category': 'not-reflection', 'reason': 'NamespacedId.getName tag comparison, reversed equals form',
        'getname_literal': [('equals', 'leaves')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/AsyncPresentSubmitter.java': {
        'category': 'facet', 'reason': 'diagnostic read of Facet submitter long fields by caller-supplied name',
        'variable': [('getDeclaredField', 'fieldName')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BackendDiagnostics.java': {
        'category': 'jdk', 'reason': 'LWJGL Display diagnostic getters',
        'literal': [('getMethod', 'getHeight'), ('getMethod', 'getWidth'), ('getMethod', 'isActive'), ('getMethod',
            'isCloseRequested'), ('getMethod', 'isCreated'), ('getMethod', 'isFullscreen')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/CopyReadSide.java': {
        'category': 'jdk', 'reason': 'LWJGL Display.getWindow',
        'literal': [('getMethod', 'getWindow')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FacetWindow.java': {
        'category': 'jdk', 'reason': 'LWJGL Display method probe by caller-supplied name',
        'variable': [('getMethod', 'name')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameStatsReport.java': {
        'category': 'facet', 'reason': 'Facet GameLoopTiming.summaryDelta',
        'literal': [('getMethod', 'summaryDelta')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java': {
        'category': 'jdk', 'reason': 'LWJGL Display methods',
        'literal': [('getMethod', 'getWindow'), ('getMethod', 'processMessages')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ShaderPackBridge.java': {
        'category': 'mod', 'reason': 'Iris API methods',
        'literal': [('getDeclaredMethod', 'getInstance'), ('getDeclaredMethod', 'isShaderPackInUse'),
            ('getDeclaredMethod', 'openMainIrisScreenObj')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ValidationBridge.java': {
        'category': 'facet', 'reason': 'Facet validation support methods',
        'literal': [('getDeclaredMethod', 'createMessenger'), ('getDeclaredMethod', 'destroy'), ('getDeclaredMethod',
            'enable')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java': {
        'category': 'jdk', 'reason': 'LWJGL Display.getWindow',
        'literal': [('getMethod', 'getWindow')],
    },
    'forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java': {
        'category': 'mod/jdk', 'reason': 'VoxelMap GLUtils fields, ForgeEarlyConfig fields, LWJGL GLFW/capability names: mod/Forge/LWJGL names are not remapped',
        'literal': [('getField', 'OPENGL_COMPAT_PROFILE'), ('getField', 'OPENGL_VERSION_MAJOR'), ('getField',
            'OPENGL_VERSION_MINOR'), ('getField', 'fboTextureID'), ('getMethod', 'glfwWindowHint')],
        'variable': [('getField', 'field'), ('getField', 'field'), ('getField', 'field'), ('getMethod', 'getter')],
        'getname_literal': [('startsWith', 'java.'), ('startsWith', 'jdk.'),
            ('startsWith', 'org.lwjgl.'), ('startsWith', 'org.lwjglx.')],
    },
    'forge122/src/main/java/org/soutalab/facet/forge/FacetCommand.java': {
        'category': 'facet', 'reason': 'Facet VulkanBootstrap entry point',
        'literal': [('getMethod', 'bootstrapJson')],
    },
    'forge122/src/main/java/org/soutalab/facet/forge/light/BaublesDynamicLightCompat.java': {
        'category': 'mod', 'reason': 'Baubles API methods',
        'literal': [('getMethod', 'getBaublesHandler'), ('getMethod', 'getBaublesHandler'), ('getMethod', 'getSlots'),
            ('getMethod', 'getStackInSlot')],
    },
    'forge122/src/main/java/org/soutalab/facet/forge/light/LuxColoredLightFeed.java': {
        'category': 'mod', 'reason': 'Lux/HammerCore fields',
        'literal': [('getField', 'b'), ('getField', 'enableColoredLighting'), ('getField', 'g'), ('getField',
            'lights'), ('getField', 'r'), ('getField', 'radius'), ('getField', 'x'), ('getField', 'y'), ('getField',
            'z')],
    },
    'forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/CemAdapterRegistry.java': {
        'category': 'vanilla-paired', 'reason': 'CEM part table pairs every MCP part name with SRG field spellings; SRG census pinned below',
        'variable': [('getDeclaredField', 'name')],
        'srg_literals': ['field_178721_j', 'field_178722_k', 'field_178723_h', 'field_178724_i', 'field_78105_b',
            'field_78106_a', 'field_78108_b', 'field_78109_a', 'field_78115_e', 'field_78116_c', 'field_78127_b',
            'field_78128_a', 'field_78129_f', 'field_78130_g', 'field_78131_d', 'field_78132_e', 'field_78134_c',
            'field_78135_a', 'field_78136_f', 'field_78137_g', 'field_78138_d', 'field_78139_e', 'field_78140_b',
            'field_78141_c', 'field_78142_a', 'field_78143_h', 'field_78144_f', 'field_78146_d', 'field_78147_e',
            'field_78148_b', 'field_78149_c', 'field_78150_a', 'field_78179_f', 'field_78181_d', 'field_78182_e',
            'field_78183_b', 'field_78184_c', 'field_78185_a', 'field_78187_d', 'field_78188_e', 'field_78189_b',
            'field_78190_c', 'field_78191_a', 'field_78197_d', 'field_78198_b', 'field_78199_c', 'field_78200_a',
            'field_78203_f', 'field_78204_g', 'field_78205_d', 'field_78206_e', 'field_78207_b', 'field_78208_c',
            'field_78209_a', 'field_78210_j', 'field_78211_k', 'field_78212_h', 'field_78213_i', 'field_82898_f',
            'field_82902_i'],

        'paired_literals': ['bill', 'bipedBody', 'bipedHead', 'bipedLeftArm', 'bipedLeftLeg',
            'bipedRightArm', 'bipedRightLeg', 'blazeHead', 'blazeSticks', 'body', 'chin', 'core',
            'head', 'leftLeg', 'leftVillagerLeg', 'leftWing', 'leg1', 'leg2', 'leg3', 'leg4',
            'rightLeg', 'rightVillagerLeg', 'rightWing', 'segments', 'slimeBodies', 'slimeLeftEye',
            'slimeMouth', 'slimeRightEye', 'spiderBody', 'spiderHead', 'spiderLeg1', 'spiderLeg2',
            'spiderLeg3', 'spiderLeg4', 'spiderLeg5', 'spiderLeg6', 'spiderLeg7', 'spiderLeg8',
            'spiderNeck', 'tentacles', 'villagerArms', 'villagerBody', 'villagerHead',
            'villagerNose', 'witchHat', 'wolfBody', 'wolfHeadMain', 'wolfLeg1', 'wolfLeg2',
            'wolfLeg3', 'wolfLeg4'],    },
    'forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/CemAdditiveGeometry.java': {
        'category': 'vanilla-paired', 'reason': 'ModelBox/ModelRenderer fields resolved MCP+SRG pairs; SRG census pinned below',
        'variable': [('getDeclaredField', 'name')],
        'srg_literals': ['field_78246_f', 'field_78248_d', 'field_78249_e', 'field_78250_b', 'field_78251_c',
            'field_78252_a', 'field_78254_i'],

        'paired_literals': ['posX1', 'posX2', 'posY1', 'posY2', 'posZ1', 'posZ2', 'quadList'],    },
    'forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/CustomColorTableSwap.java': {
        'category': 'vanilla-paired', 'reason': 'MapColor/EnumDyeColor/cache fields resolved SRG+MCP pairs; SRG census pinned below',
        'variable': [('getDeclaredField', 'name')],
        'srg_literals': ['field_187479_a', 'field_187484_b', 'field_193351_w', 'field_193352_x', 'field_76291_p'],

        'paired_literals': ['cacheMap', 'colorComponentValues', 'colorValue', 'textureLocation'],    },
    'forge122/src/main/java/org/soutalab/facet/forge/mixin/compat/LittleTilesRenderingThreadMixin.java': {
        'category': 'vanilla-paired', 'reason': 'ViewFrustum.getRenderChunk with func_178161_a sibling',
        'literal': [('getDeclaredMethod', 'func_178161_a'), ('getDeclaredMethod', 'getRenderChunk')],
        'pairs': {'getRenderChunk': 'func_178161_a'},
    },
    'forge122/src/main/java/org/soutalab/facet/forge/mixin/core/LoadingScreenRendererMixin.java': {
        'category': 'facet', 'reason': 'Facet ValidationClient entry point',
        'literal': [('getMethod', 'requestLoadingProgressDump')],
    },
    'forge122/src/main/java/org/soutalab/facet/forge/mixin/core/MinecraftMixin.java': {
        'category': 'facet/jdk', 'reason': 'Facet validation/backend entry points and LWJGL GL capability names',
        'literal': [('getField', 'GL_ARB_shader_objects'), ('getField', 'glCreateShaderObjectARB'), ('getMethod',
            'capacity'), ('getMethod', 'createForWindow'), ('getMethod', 'get'), ('getMethod', 'getAddressBuffer'),
            ('getMethod', 'getCapabilities'), ('getMethod', 'getFunctionProvider'), ('getMethod',
            'requestLoadingDump')],
    },
    'forge122/src/main/java/org/soutalab/facet/forge/mixin/core/ParticleMixin.java': {
        'category': 'vanilla-paired', 'reason': 'Particle.getBrightnessForRender with func_189214_a sibling',
        'literal': [('getMethod', 'func_189214_a'), ('getMethod', 'getBrightnessForRender')],
        'pairs': {'getBrightnessForRender': 'func_189214_a'},
    },
    'forge122/src/main/java/org/soutalab/facet/forge/nativecomp/PanoramaNativeWiring.java': {
        'category': 'vanilla-paired', 'reason': 'GuiMainMenu panorama fields/method resolved MCP+SRG pairs; SRG census pinned below',
        'variable': [('getDeclaredField', 'name'), ('getDeclaredField', 'name'), ('getDeclaredMethod', 'name')],
        'getname_variable': [('equals', 'lastLoggedFailure')],
        'srg_literals': ['field_73978_o', 'field_73979_m', 'func_73971_c'],

        'paired_literals': ['TITLE_PANORAMA_PATHS', 'panoramaTimer', 'renderSkybox'],    },
    'forge122/src/main/java/org/soutalab/facet/forge/TerrainBackendStatus.java': {
        'category': 'facet', 'reason': 'Facet backend class-name comparison, reversed equals form',
        'getname_literal': [('equals', 'org.soutalab.facet.vulkan.VulkanBackendAdapter')],
    },
    'forge122/src/main/java/org/soutalab/facet/forge/terrain/CtmAtlas.java': {
        'category': 'mod', 'reason': 'Chisel CTM and Forge model classes; class-name comparisons name mod classes',
        'literal': [('findStaticVarHandle', 'connectInsideCTM'), ('findStaticVarHandle', 'disableCTM'),
            ('getDeclaredField', 'blocklight'), ('getDeclaredField', 'cache'), ('getDeclaredField', 'hasLight'),
            ('getDeclaredField', 'metaOverrides'), ('getDeclaredField', 'modelinfo'), ('getDeclaredField', 'models'),
            ('getDeclaredField', 'overrides'), ('getDeclaredField', 'skylight'), ('getDeclaredField',
            'spriteOverrides'), ('getMethod', 'getAdditionalTextures'), ('getMethod', 'getExtraData'), ('getMethod',
            'getLayer'), ('getMethod', 'getLayer'), ('getMethod', 'getModel'), ('getMethod', 'getOverrideTexture'),
            ('getMethod', 'getParent'), ('getMethod', 'getTexture'), ('getMethod', 'getTextures'), ('getMethod',
            'getType'), ('getMethod', 'getType')],
        'getname_literal': [('equals', 'team.chisel.ctm.client.model.ModelCTM'), ('equals',
            'team.chisel.ctm.client.texture.render.AbstractTexture'), ('equals',
            'team.chisel.ctm.client.texture.render.TextureCTM'), ('equals',
            'team.chisel.ctm.client.texture.render.TextureNormal'), ('equals',
            'team.chisel.ctm.client.texture.type.TextureTypeCTM'), ('equals',
            'team.chisel.ctm.client.texture.type.TextureTypeCTM')],
        'getname_variable': [('equals', 'name')],
    },
    'forge122/src/main/java/org/soutalab/facet/forge/terrain/FluidloggedProbe.java': {
        'category': 'mod', 'reason': 'Fluidlogged API method names matched over getMethods() iteration',
        'getname_variable': [('equals', 'name')],
    },
    'forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java': {
        'category': 'vanilla-paired', 'reason': 'IBlockState.getActualState resolved func_176221_a+MCP pair (SRG census pinned); canHandle/renderBlock are CodeChickenLib, getName comparisons name CTM classes and block properties',
        'literal': [('getDeclaredMethod', 'renderBlock'), ('getMethod', 'canHandle')],
        'variable': [('getMethod', 'name')],
        'getname_literal': [('startsWith', 'net.minecraft.client.renderer.block.model.'),
            ('startsWith', 'net.minecraftforge.client.model.'), ('startsWith', 'team.chisel.ctm.')],
        'getname_variable': [('equals', 'property'), ('startsWith', 'BlockColors.class.getName() + "$"')],
        'srg_literals': ['func_176221_a'],

        'paired_literals': ['getActualState'],    },
    'forge122/src/main/java/org/soutalab/facet/forge/terrain/StaticBeModelHarvest.java': {
        'category': 'vanilla-paired', 'reason': 'ModelBox.quadList with field_78254_i sibling; SRG census pinned below',
        'variable': [('getDeclaredField', 'name')],
        'srg_literals': ['field_78254_i'],

        'paired_literals': ['quadList'],    },
    'forge122/src/main/java/org/soutalab/facet/forge/ui/CleanroomFullscreen.java': {
        'category': 'mod', 'reason': 'ForgeEarlyConfig field and Cleanroom ConfigManager method',
        'literal': [('getField', 'WINDOW_BORDERLESS_REPLACES_FULLSCREEN'), ('getMethod', 'sync')],
    },
    'forge122/src/main/java/org/soutalab/facet/forge/ui/ShaderPackFiles.java': {
        'category': 'mod', 'reason': 'Cleanroom SDL drop-event methods',
        'literal': [('getMethod', 'events'), ('getMethod', 'path')],
    },
    'forge122/src/main/java/org/soutalab/facet/impl/compat/littletiles/LittleTilesTerrainAdapter.java': {
        'category': 'mod', 'reason': 'LittleTiles/CreativeCore classes',
        'literal': [('getField', 'render'), ('getMethod', 'byteBuffer'), ('getMethod', 'get'), ('getMethod',
            'getBufferCache'), ('getMethod', 'length'), ('getMethod', 'updateQuadCache'), ('getMethod',
            'vertexCount')],
    },
    'forge122/src/main/java/org/soutalab/facet/impl/compat/modernui/MuiGuiScaleHook.java': {
        'category': 'mod', 'reason': 'ModernUI calcGuiScales',
        'literal': [('getDeclaredMethod', 'calcGuiScales')],
    },
}


TOKEN = re.compile(
    r'""".*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])*\'|//[^\n]*|/\*.*?\*/|/\*.*\Z',
    re.S)


def strip_comments(text, path, problems):
    """Return `text` with comments blanked (newlines kept); strings kept verbatim."""
    def blank(match):
        token = match.group(0)
        if token.startswith("/*"):
            if not token.endswith("*/"):
                problems.append(f"{path}: unterminated block comment")
            return "".join(c if c == "\n" else " " for c in token)
        if token.startswith("//"):
            return " " * len(token)
        return token

    code = TOKEN.sub(blank, text)
    without_strings = TOKEN.sub(
        lambda match: "" if not match.group(0).startswith("/") else match.group(0), code)
    if '"' in without_strings:
        problems.append(f"{path}: unterminated string literal")
    return code


def split_arguments(text, open_index):
    """Return the top-level argument texts of the call whose `(` is at `open_index`, or None."""
    arguments = []
    depth = 0
    index = open_index
    start = open_index + 1
    length = len(text)
    while index < length:
        char = text[index]
        if text.startswith('"""', index):
            end = text.find('"""', index + 3)
            index = length if end < 0 else end + 3
            continue
        if char in ('"', "'"):
            end = index + 1
            while end < length:
                if text[end] == "\\":
                    end += 2
                    continue
                if text[end] == char:
                    end += 1
                    break
                end += 1
            index = end
            continue
        if char in "([{":
            depth += 1
        elif char in ")]}":
            depth -= 1
            if depth == 0:
                arguments.append(text[start:index])
                return arguments
        elif char == "," and depth == 1:
            arguments.append(text[start:index])
            start = index + 1
        index += 1
    return None


def _brace_body(text, open_index):
    """Return the text inside the brace group opening at `open_index`, or None."""
    depth = 0
    for index in range(open_index, len(text)):
        if text[index] == "{":
            depth += 1
        elif text[index] == "}":
            depth -= 1
            if depth == 0:
                return text[open_index + 1:index]
    return None


def _scope_end(text, at):
    """End of the brace block enclosing offset `at` (len(text) if none)."""
    stack = []
    for index, char in enumerate(text):
        if char == "{":
            stack.append(index)
        elif char == "}":
            if stack:
                opening = stack.pop()
                if opening < at < index:
                    return index
    return len(text)


def scan_file(path, text, problems):
    """Return the reflection name-lookup sites in one Java file, by kind."""
    code = strip_comments(text, path, problems)
    # Replace every string/char/text-block literal with a numbered
    # placeholder, so lookup-shaped text inside a literal (a log message, a
    # shader source) is never mistaken for a call, while a literal argument
    # still resolves to its exact value through the table.
    literals = []

    def placeholder(match):
        token = match.group(0)
        if token.startswith("/"):
            return token
        if token.startswith('"') and not token.startswith('"""'):
            literals.append(STRING.match(token).group(1))
        else:
            literals.append(None)
        # A text block spans lines; keep its newlines after the
        # placeholder so later file:line diagnostics stay true.
        return '"\x01%d\x01"' % (len(literals) - 1) + "\n" * token.count("\n")

    code = TOKEN.sub(placeholder, code)
    sites = {kind: [] for kind in KINDS}
    sites["iteration"] = len(ITERATION.findall(code))
    sites["srg_literals"] = []
    sites["paired_literals"] = []
    sites["unpaired_units"] = []
    newlines = [index for index, char in enumerate(code) if char == "\n"]

    def line(at):
        return bisect_right(newlines, at) + 1

    def record(kind, call, argument, at):
        literal = STRING_LITERAL.match(argument)
        value = None
        if literal:
            marker = re.fullmatch(r"\x01(\d+)\x01", literal.group(1))
            value = literals[int(marker.group(1))] if marker else literal.group(1)
        if value is not None:
            sites["literal" if kind == "lookup" else "getname_literal"].append((call, value, line(at)))
        else:
            expression = re.sub(r"\s+", " ", argument.strip())
            expression = re.sub(
                r'"\x01(\d+)\x01"',
                lambda marker: '"%s"' % literals[int(marker.group(1))],
                expression)
            sites["variable" if kind == "lookup" else "getname_variable"].append((call, expression, line(at)))

    for match in LOOKUP.finditer(code):
        arguments = split_arguments(code, match.end() - 1)
        if not arguments:
            problems.append(f"{path}:{line(match.start())}: "
                            f"cannot parse {match.group(1)} call")
            continue
        record("lookup", match.group(1), arguments[0], match.start())
    for match in HANDLE.finditer(code):
        arguments = split_arguments(code, match.end() - 1)
        if not arguments or len(arguments) < 2:
            problems.append(f"{path}:{line(match.start())}: "
                            f"cannot parse {match.group(1)} call")
            continue
        record("lookup", match.group(1), arguments[1], match.start())
    for match in GETNAME.finditer(code):
        arguments = split_arguments(code, match.end() - 1)
        if not arguments:
            problems.append(f"{path}:{line(match.start())}: "
                            "cannot parse getName comparison")
            continue
        record("getname", match.group(1), arguments[0], match.start())

    # Locals assigned from getName(), scoped to their enclosing block:
    # `String n = f.getName(); n.equals("colorValue")` is the same
    # member-matching route as the direct chain.
    tracked = []  # (name, assignment end, scope end)
    for match in re.finditer(
            r"\b(?:String|var)\s+(\w+)\s*=\s*[^;]*\.getName\(\)[^;]*;", code):
        tracked.append((match.group(1), match.end(),
                        _scope_end(code, match.start())))
    for match in re.finditer(
            r"(?<![\w.!=<>])(\w+)\s*=(?!=)\s*[^;]*\.getName\(\)[^;]*;", code):
        # A declaration matched above is not a second assignment.
        if match.group(1) in ("String", "var") or re.search(
                r"\b(?:String|var)\s+$", code[:match.start()]):
            continue
        tracked.append((match.group(1), match.end(),
                        _scope_end(code, match.start())))
    tracked = sorted(set(tracked))

    def is_getname_expression(expression, at):
        if ".getName()" in expression:
            return True
        name = expression.strip()
        return any(name == var and start <= at < end
                   for var, start, end in tracked)

    # Reversed: "colorValue".equals(f.getName()) / .equals(trackedVar)
    for match in GETNAME_REVERSED.finditer(code):
        arguments = split_arguments(code, match.end() - 1)
        if not arguments or not is_getname_expression(arguments[0], match.start()):
            continue
        value = literals[int(match.group(1))]
        if value is not None:
            sites["getname_literal"].append((match.group(2), value, line(match.start())))
    # Tracked local as receiver: n.equals("colorValue")
    for var, start, end in tracked:
        receiver = re.compile(
            r"\b" + re.escape(var) +
            r"\s*\.\s*(equals|equalsIgnoreCase|startsWith|endsWith|contains|matches)\s*\(")
        for match in receiver.finditer(code, start, end):
            arguments = split_arguments(code, match.end() - 1)
            if arguments:
                record("getname", match.group(1), arguments[0], match.start())
    # Objects.equals(f.getName(), "colorValue") either way round.
    for match in OBJECTS_EQUALS.finditer(code):
        arguments = split_arguments(code, match.end() - 1)
        if not arguments or len(arguments) != 2:
            continue
        first, second = arguments
        if is_getname_expression(first, match.start()):
            record("getname", "equals", second, match.start())
        elif is_getname_expression(second, match.start()):
            record("getname", "equals", first, match.start())

    # Pairing units: one resolver/table call or string-array row
    # carrying the spellings together. Only literals inside a unit
    # that also carries an SRG spelling are tied proof; an SRG
    # spelling in an unrelated string (a log message) counts for
    # nothing, and a unit with MCP spellings but no SRG sibling is
    # reported for vanilla-paired files in analyze().
    units = []
    for match in PAIRING_CALL.finditer(code):
        arguments = split_arguments(code, match.end() - 1)
        if not arguments:
            continue
        values = [literals[int(marker.group(1))]
                  for argument in arguments
                  for marker in PLACEHOLDER.finditer(argument)]
        values = [value for value in values if value is not None]
        if len(values) >= 2:
            units.append((values, match.start()))
    for match in re.finditer(r"new\s+String\s*\[\]\s*\{", code):
        body = _brace_body(code, match.end() - 1)
        if body is None:
            continue
        values = [literals[int(marker.group(1))]
                  for marker in PLACEHOLDER.finditer(body)]
        values = [value for value in values if value is not None]
        if len(values) >= 2:
            units.append((values, match.start()))
    tied = set()
    for values, at in units:
        if any(SRG_NAME.match(value) for value in values):
            tied.update(values)
        else:
            sites["unpaired_units"].append((tuple(values), line(at)))
    # A sole-literal assignment (a named constant) and a direct SRG
    # lookup are tied on their own.
    for match in re.finditer(r"=\s*" + PLACEHOLDER.pattern + r"\s*;", code):
        value = literals[int(match.group(1))]
        if value is not None and SRG_NAME.match(value):
            tied.add(value)
    tied.update(name for _call, name, _line in sites["literal"]
                if SRG_NAME.match(name))
    sites["srg_literals"] = sorted(v for v in tied if SRG_NAME.match(v))
    sites["paired_literals"] = sorted(v for v in tied if not SRG_NAME.match(v))
    return sites


def analyze(root=ROOT, classified=None, require_modules=False):
    """Return (problems, summary) for the production tree below `root`."""
    root = Path(root)
    classified = CLASSIFIED if classified is None else classified
    problems = []
    found = {}
    scanned = 0
    iteration = 0
    trees = [root / module / "src" / "main" for module in MODULES]
    trees += [root / extra for extra in EXTRA_TREES]
    for base in trees:
        if not base.is_dir():
            if require_modules:
                problems.append(f"{base.relative_to(root).as_posix()}: missing production tree")
            continue
        for path in sorted(base.rglob("*.java")):
            scanned += 1
            relative = path.relative_to(root).as_posix()
            try:
                text = path.read_text(encoding="utf-8")
            except (OSError, UnicodeDecodeError) as failure:
                problems.append(f"{relative}: cannot read ({failure})")
                continue
            sites = scan_file(relative, text, problems)
            iteration += sites["iteration"]
            if any(sites[kind] for kind in KINDS):
                found[relative] = sites
    if not scanned:
        problems.append("no production Java files scanned (check the root before trusting a clean result)")

    for relative in sorted(set(found) | set(classified)):
        sites = found.get(relative)
        entry = classified.get(relative)
        if entry is None:
            for kind in KINDS:
                for call, name, line in sites[kind]:
                    problems.append(
                        f"{relative}:{line}: unclassified reflection name lookup "
                        f"{call}({name!r}); if the target is vanilla, pair the MCP name with its "
                        "SRG (field_.../func_...) spelling, then classify the site in "
                        "scripts/check_srg_reflection.py with a reason")
            continue
        if sites is None:
            problems.append(f"{relative}: classified in check_srg_reflection.py but no lookup "
                            "site remains; remove or update the stale census entry")
            continue
        for kind in KINDS:
            actual = Counter((call, name) for call, name, _line in sites[kind])
            expected = Counter(tuple(item) for item in entry.get(kind, []))
            lines = {}
            for call, name, line in sites[kind]:
                lines.setdefault((call, name), []).append(line)
            for (call, name), count in sorted((actual - expected).items()):
                problems.append(
                    f"{relative}:{lines[(call, name)][0]}: unclassified reflection name lookup "
                    f"{call}({name!r}) x{count}; classify it in scripts/check_srg_reflection.py "
                    f"(file is classified {entry['category']}: {entry['reason']})")
            for (call, name), count in sorted((expected - actual).items()):
                problems.append(
                    f"{relative}: classified {call}({name!r}) x{count} no longer present; "
                    "update the census in scripts/check_srg_reflection.py")
        literal_names = {name for _call, name, _line in sites["literal"]}
        for mcp, srg in sorted(entry.get("pairs", {}).items()):
            if mcp not in literal_names:
                problems.append(f"{relative}: paired MCP name {mcp!r} is not looked up")
            if srg not in literal_names:
                problems.append(
                    f"{relative}: vanilla lookup {mcp!r} lost its SRG sibling {srg!r}; "
                    "the shipped jar only carries the SRG spelling")
        if "srg_literals" in entry and sites["srg_literals"] != sorted(entry["srg_literals"]):
            missing = sorted(set(entry["srg_literals"]) - set(sites["srg_literals"]))
            extra = sorted(set(sites["srg_literals"]) - set(entry["srg_literals"]))
            problems.append(
                f"{relative}: SRG spelling census drifted (missing {missing}, extra {extra}); "
                "only SRG spellings tied to an MCP sibling in a pairing unit count, so a "
                "removed pairing breaks the shipped jar and a new one must be classified")
        if "paired_literals" in entry and sites["paired_literals"] != sorted(entry["paired_literals"]):
            missing = sorted(set(entry["paired_literals"]) - set(sites["paired_literals"]))
            extra = sorted(set(sites["paired_literals"]) - set(entry["paired_literals"]))
            problems.append(
                f"{relative}: paired MCP spelling census drifted (missing {missing}, "
                f"extra {extra}); a table/resolver entry without its SRG sibling breaks "
                "the shipped jar, a new pairing must be classified")
        if entry["category"] == "vanilla-paired":
            pairs = entry.get("pairs", {})
            proof = bool(pairs) or bool(entry.get("srg_literals"))
            if not proof:
                problems.append(
                    f"{relative}: classified vanilla-paired but carries no SRG proof "
                    "(no pairs and no tied srg_literals census); an MCP-only vanilla "
                    "lookup misses in the shipped jar")
            if entry.get("srg_literals") and "paired_literals" not in entry:
                problems.append(
                    f"{relative}: vanilla-paired srg_literals census without the "
                    "paired_literals census; pin the MCP spellings tied to them")
            for mcp, srg in sorted(pairs.items()):
                if not SRG_NAME.match(srg):
                    problems.append(
                        f"{relative}: paired sibling {srg!r} for {mcp!r} is not an "
                        "SRG spelling")
            for values, line in sites["unpaired_units"]:
                problems.append(
                    f"{relative}:{line}: resolver/table unit {list(values)!r} carries "
                    "MCP spellings with no SRG sibling in the same unit; the shipped "
                    "jar only carries the SRG spelling")
        if entry["category"] == "srg-only":
            for _call, name, line in sites["literal"]:
                if not SRG_NAME.match(name):
                    problems.append(
                        f"{relative}:{line}: classified srg-only but looks up "
                        f"non-SRG name {name!r}")
        for _call, name, line in sites["literal"]:
            if SRG_NAME.match(name) and entry["category"] not in ("vanilla-paired", "srg-only"):
                problems.append(
                    f"{relative}:{line}: SRG name {name!r} looked up in a file classified "
                    f"{entry['category']}; reclassify it as vanilla-paired or srg-only")
    summary = {
        "scanned": scanned,
        "files": len(found),
        "sites": sum(len(found[path][kind]) for path in found for kind in KINDS),
        "iteration": iteration,
    }
    return problems, summary


def check(root=ROOT):
    """Return the list of problems for the tree below `root` (empty when the census holds)."""
    return analyze(root, require_modules=True)[0]


def main():
    problems, summary = analyze(require_modules=True)
    for problem in problems:
        print(f"FAIL: {problem}", file=sys.stderr)
    if problems:
        return 1
    print(f"SRG reflection guard: {summary['sites']} classified name-lookup sites in "
          f"{summary['files']} files, {summary['iteration']} name-agnostic iteration sites, "
          f"{summary['scanned']} production files scanned.")
    print("This proves every classified vanilla lookup still carries an SRG spelling; "
          "it does not prove the spelling is the right one.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
