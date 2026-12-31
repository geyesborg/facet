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
  (`f.getName().equals("colorValue")`), reversed with a literal, a
  string constant/literal local (`MCP.equals(f.getName())`), or any
  other receiver expression
  (`ProgramId.Water.getSourceName().equals(source.getName())`), through
  a local assigned from `getName()`
  (`String n = f.getName(); n.equals("colorValue")`), through any
  expression derived from `getName()` or such a local on either side
  of the comparison - chained (`f.getName().trim().equals(...)`,
  `n.trim().equals(...)`), wrapped (`String.valueOf(f.getName())`),
  parenthesised, or concatenated (`("pre" + f.getName()).endsWith(...)`,
  `"colorValue".equals(f.getName().trim())`) - and through identity
  comparison (`f.getName() == "colorValue"`, `!=` likewise; a `null`
  check is not name matching and is not a site),
  `Objects.equals(f.getName(), "colorValue")` either way round, a
  static-imported bare `equals(f.getName(), "colorValue")`, and an
  `::equals` method reference on a literal, constant, tracked local,
  `getName()` result or expression derived from one, `String`, or
  `Objects` - which is how a
  `getDeclaredFields()` / `getMethods()` scan matches a member by
  name. A string constant/literal local is resolved to its value
  wherever it is the compared or looked-up name, so renaming the
  constant does not hide the spelling;
- name-agnostic iteration itself (`getDeclaredFields()`, `getMethods()`,
  constructor lookups) carries no name and is allowed, only counted.

Every site found must match the classified census below exactly (file +
call + name/expression, with multiplicity). A new or changed site fails
until a person classifies it here with a reason: `vanilla-paired` (SRG proof is required:
either paired literal lookups, or the pinned tied-literal census of a
table-driven resolver - the SRG and MCP spellings that appear together in
a pairing unit, meaning one resolver call (`findField`/`resolveField`/
`lookupMethod`-shaped names only, never a generic `getProperty`-style
call), table entry (`Map.entry`, `Map.of` pair, `List.of`/`Set.of`/
`Arrays.asList`), or string-array row carrying both. Every such unit in
a `vanilla-paired` file must itself carry an SRG spelling, down to a
single-literal row, so a dead paired unit elsewhere in the file cannot
rescue a live MCP-only row; a genuinely unrelated unit is pinned in the
census entry's `allowed_unpaired` with the file's reason. An SRG
spelling in an unrelated string, such as a log message, proves nothing
and does not count),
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
scanned; an `::equals` reference on a named type other than `String`/
`Objects` (a shader `Vector2f::equals`) cannot compare a member name
and is not scanned; a constant defined in another file is a variable
site here, pinned by expression. Pairing proves an SRG spelling is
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
GETNAME = re.compile(
    r"\.getName\(\)\s*\.\s*"
    r"(equals|equalsIgnoreCase|contentEquals|startsWith|endsWith|contains|matches)\s*\(")
# Any receiver compared against a getName() result: the reversed route.
REVERSED_COMPARE = re.compile(
    r"\.\s*(equals|equalsIgnoreCase|contentEquals|startsWith|endsWith|contains|matches)\s*\(")
OBJECTS_EQUALS = re.compile(r"\bObjects\s*\.\s*equals\s*\(")
BARE_EQUALS = re.compile(r"(?<![\w.])equals\s*\(")
METHOD_REF_EQUALS = re.compile(r"::\s*equals\b")
# A call that can carry an MCP/SRG pairing: a resolver wrapper whose name
# says so (findField/resolveField/lookupMethod...), or a table row
# (Map.entry, or a static-imported entry). A generic two-string call
# (properties.getProperty, map.getOrDefault, getString) is not a pairing
# unit: it can neither supply SRG proof nor fail a vanilla-paired file.
PAIRING_CALL = re.compile(
    r"\b(?:Map\s*\.\s*entry|entry|(?:find|resolve|lookup)"
    r"(?:Field|Method|Member)\w*)\s*\(")
COLLECTION_CALL = re.compile(
    r"\b(?:List|Set)\s*\.\s*of\s*\(|\bArrays\s*\.\s*asList\s*\(")
MAP_OF = re.compile(r"\bMap\s*\.\s*of\s*\(")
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
        # kept holds a listed entry name (derived local), so both
        # equals sites record their compared argument, listed.
        'getname_variable': [('equals', 'listed'), ('equals', 'listed')],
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
        'getname_variable': [('equals', 'caller')],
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
        'srg_literals': ['field_178713_d', 'field_178721_j', 'field_178722_k', 'field_178723_h', 'field_178724_i', 'field_78105_b',
            'field_78106_a', 'field_78108_b', 'field_78109_a', 'field_78115_e', 'field_78116_c', 'field_78127_b',
            'field_78128_a', 'field_78129_f', 'field_78130_g', 'field_78131_d', 'field_78132_e', 'field_78134_c',
            'field_78135_a', 'field_78136_f', 'field_78137_g', 'field_78138_d', 'field_78139_e', 'field_78140_b',
            'field_78141_c', 'field_78142_a', 'field_78143_h', 'field_78144_f', 'field_78146_d', 'field_78147_e',
            'field_78148_b', 'field_78149_c', 'field_78150_a', 'field_78179_f', 'field_78181_d', 'field_78182_e',
            'field_78183_b', 'field_78184_c', 'field_78185_a', 'field_78187_d', 'field_78188_e', 'field_78189_b',
            'field_78190_c', 'field_78191_a', 'field_78197_d', 'field_78198_b', 'field_78199_c', 'field_78200_a',
            'field_78201_b', 'field_78202_a', 'field_78203_f', 'field_78204_g', 'field_78205_d', 'field_78206_e', 'field_78207_b', 'field_78208_c',
            'field_78209_a', 'field_78210_j', 'field_78211_k', 'field_78212_h', 'field_78213_i', 'field_82898_f',
            'field_82902_i'],

        'paired_literals': ['bill', 'bipedBody', 'bipedHead', 'bipedLeftArm', 'bipedLeftLeg',
            'bipedRightArm', 'bipedRightLeg', 'blazeHead', 'blazeSticks', 'body', 'bodyParts', 'chin', 'core',
            'head', 'leftLeg', 'leftVillagerLeg', 'leftWing', 'leg1', 'leg2', 'leg3', 'leg4',
            'rightLeg', 'rightVillagerLeg', 'rightWing', 'segments', 'slimeBodies', 'slimeLeftEye',
            'slimeMouth', 'slimeRightEye', 'spiderBody', 'spiderHead', 'spiderLeg1', 'spiderLeg2',
            'spiderLeg3', 'spiderLeg4', 'spiderLeg5', 'spiderLeg6', 'spiderLeg7', 'spiderLeg8',
            'spiderNeck', 'squidBody', 'squidTentacles', 'tentacles', 'villagerArms', 'villagerBody', 'villagerHead',
            'villagerNose', 'witchHat', 'wolfBody', 'wolfHeadMain', 'wolfLeg1', 'wolfLeg2',
            'wolfLeg3', 'wolfLeg4'],    },
    'forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/CemAdditiveGeometry.java': {
        'category': 'vanilla-paired', 'reason': 'ModelBox/ModelRenderer fields resolved MCP+SRG pairs; SRG census pinned below',
        'variable': [('getDeclaredField', 'name')],
        'srg_literals': ['field_78246_f', 'field_78248_d', 'field_78249_e', 'field_78250_b', 'field_78251_c',
            'field_78252_a', 'field_78254_i', 'field_78811_r', 'field_78812_q'],

        'paired_literals': ['compiled', 'displayList', 'posX1', 'posX2', 'posY1', 'posY2', 'posZ1', 'posZ2',
            'quadList'],    },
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
    'forge122/src/main/java/org/soutalab/facet/impl/profile/GameLoopTiming.java': {
        'category': 'jdk/vanilla-paired', 'reason': 'findField walks caller-supplied paired MCP/SRG '
            'names (scheduledTasks/field_71432_I) against the vanilla Minecraft class, and readField '
            'reads JDK-internal wrapper fields by caller-supplied name (FutureTask.callable, '
            'Executors$RunnableAdapter.task) for the slow scheduled-task instrument; the vanilla '
            'names arrive already paired and JDK field names are never SRG-remapped',
        'variable': [('getDeclaredField', 'name'), ('getDeclaredField', 'name')],
    },
    # Reversed-receiver sites the widened route now records: every one
    # compares a program/option/uniform/class/package name, never a
    # reflected member name.
    'facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java': {
        'category': 'not-reflection', 'reason': 'shader source name against ProgramId.Water source name',
        'getname_variable': [('equals', 'ProgramId.Water.getSourceName()')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/ProgramDirectives.java': {
        'category': 'not-reflection', 'reason': 'qualified shader program name against source program name',
        'getname_variable': [('equals', 'qualifiedName'), ('equals', 'qualifiedName')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionAnnotatedSource.java': {
        'category': 'not-reflection', 'reason': 'shader option name in boolean define references',
        'getname_variable': [('contains', 'booleanDefineReferences')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/option/OptionSet.java': {
        'category': 'not-reflection', 'reason': 'shader option name in ambiguous-option sets',
        'getname_variable': [('contains', 'ambiguousBooleanOptions'),
            ('contains', 'ambiguousStringOptions')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/shader/uniforms/custom/CustomUniforms.java': {
        'category': 'not-reflection', 'reason': 'custom uniform name in exported-uniform set',
        'getname_variable': [('contains', 'exportedUniformNames')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateFogState.java': {
        'category': 'not-reflection', 'reason': 'stack frame class name against Thread/own class name',
        'getname_variable': [('equals', 'className'), ('equals', 'className')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PortalRingTrace.java': {
        'category': 'not-reflection', 'reason': 'stack frame class name against Facet class names',
        'getname_variable': [('equals', 'className'), ('equals', 'className')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCaptureStore.java': {
        'category': 'not-reflection', 'reason': 'stack frame class name against own class name',
        'getname_variable': [('equals', 'cls')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java': {
        'category': 'not-reflection', 'reason': 'stack frame class name against Facet class names',
        'getname_variable': [('equals', 'className'), ('startsWith', 'className')],
    },
    'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanHostBuffer.java': {
        'category': 'not-reflection', 'reason': 'stack frame class name against own class name',
        'getname_variable': [('equals', 'frame.getClassName()')],
    },
    'forge122/src/main/java/org/soutalab/facet/forge/terrain/StaticBlockEntityRouter.java': {
        'category': 'not-reflection', 'reason': 'renderer package name against the vanilla TESR package constant; class names are not remapped',
        'getname_literal': [('equals', 'net.minecraft.client.renderer.tileentity')],
    },
    'forge122/src/main/java/org/soutalab/facet/impl/render/particle/FacetParticleTickPolicy.java': {
        'category': 'not-reflection', 'reason': 'particle class name in the async allowlist; class names are not remapped',
        'getname_variable': [('contains', 'allowlist')],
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

    # Brace matching once, so scope lookup is not a rescan per site.
    _openings = []
    _matching = {}
    _stack = []
    for _index, _char in enumerate(code):
        if _char == "{":
            _stack.append(_index)
            _openings.append(_index)
        elif _char == "}" and _stack:
            _matching[_stack.pop()] = _index
    _scope_cache = {}

    def scope_end(at):
        if at not in _scope_cache:
            result = len(code)
            index = bisect_right(_openings, at) - 1
            while index >= 0:
                opening = _openings[index]
                closing = _matching.get(opening, len(code))
                if opening < at < closing:
                    result = closing
                    break
                index -= 1
            _scope_cache[at] = result
        return _scope_cache[at]

    # String constants and literal locals, resolved to their values:
    # `MCP.equals(f.getName())`, `getDeclaredField(MCP)`, and a resolver
    # row `{MCP}` carry the spelling "colorValue", not the name MCP.
    # A later non-literal assignment to the same name in scope
    # invalidates the resolution from that point. Shadowing by a
    # parameter is not modelled (named limit in the module docstring).
    constants = []  # (name, value, assignment end, scope end)
    invalidated = []  # (name, assignment end, scope end)
    for match in re.finditer(r"(?<![\w.])(\w+)\s*=(?!=)\s*([^;]+);", code):
        name, initializer = match.group(1), match.group(2).strip()
        pieces = re.findall(r'"\x01(\d+)\x01"', initializer)
        literal_only = re.fullmatch(
            r'"\x01\d+\x01"(?:\s*\+\s*"\x01\d+\x01")*', initializer)
        if literal_only and all(literals[int(piece)] is not None for piece in pieces):
            constants.append((name, "".join(literals[int(piece)] for piece in pieces),
                              match.end(), scope_end(match.start())))
        elif re.search(r"\b(?:String|var)\s+$", code[max(0, match.start() - 16):match.start()]) or \
                any(name == known for known, _v, _s, _e in constants):
            invalidated.append((name, match.end(), scope_end(match.start())))

    _constants_by_name = {}
    for _name, _value, _start, _end in constants:
        _constants_by_name.setdefault(_name, []).append((_value, _start, _end))
    _invalidated_by_name = {}
    for _name, _at, _end in invalidated:
        _invalidated_by_name.setdefault(_name, []).append((_at, _end))

    def resolve_constant(name, at):
        best = None
        for value, start, end in _constants_by_name.get(name, ()):
            if start <= at < end:
                if any(start < bad_at <= at < bad_end
                       for bad_at, bad_end in _invalidated_by_name.get(name, ())):
                    continue
                if best is None or start > best[0]:
                    best = (start, value)
        return best[1] if best else None

    def literal_value(argument, at):
        """The exact string an argument carries, or None if not literal."""
        text = argument.strip()
        pieces = re.findall(r'"\x01(\d+)\x01"', text)
        if re.fullmatch(r'"\x01\d+\x01"(?:\s*\+\s*"\x01\d+\x01")*', text) and \
                all(literals[int(piece)] is not None for piece in pieces):
            return "".join(literals[int(piece)] for piece in pieces)
        if re.fullmatch(r"\w+", text):
            return resolve_constant(text, at)
        return None

    def restore(expression):
        expression = re.sub(r"\s+", " ", expression.strip())
        return re.sub(r'"\x01(\d+)\x01"',
                      lambda marker: '"%s"' % (
                          literals[int(marker.group(1))]
                          if literals[int(marker.group(1))] is not None
                          else "<literal>"),
                      expression)

    def record(kind, call, argument, at):
        value = literal_value(argument, at)
        if value is not None:
            sites["literal" if kind == "lookup" else "getname_literal"].append((call, value, line(at)))
        else:
            sites["variable" if kind == "lookup" else "getname_variable"].append(
                (call, restore(argument), line(at)))

    # Locals assigned from getName(), scoped to their enclosing block:
    # `String n = f.getName(); n.equals("colorValue")` is the same
    # member-matching route as the direct chain.
    tracked = []  # (name, assignment end, scope end)
    for match in re.finditer(
            r"\b(?:String|var)\s+(\w+)\s*=\s*[^;]*\.getName\(\)[^;]*;", code):
        tracked.append((match.group(1), match.end(),
                        scope_end(match.start())))
    for match in re.finditer(
            r"(?<![\w.!=<>])(\w+)\s*=(?!=)\s*[^;]*\.getName\(\)[^;]*;", code):
        # A declaration matched above is not a second assignment, and
        # a declaration of any other type is not a name local at all:
        # `OptionalBoolean value = values.getBooleanValue(o.getName())`
        # holds a boolean, not the name, however its initializer reads.
        if match.group(1) in ("String", "var") or re.search(
                r"\b(?:String|var)\s+$", code[max(0, match.start() - 16):match.start()]):
            continue
        prefix = code[max(0, match.start() - 40):match.start()]
        if re.search(r"[\w>\]]\s+$", prefix) and not re.search(
                r"\b(?:return|case|throw|else|do)\s+$", prefix):
            continue
        tracked.append((match.group(1), match.end(),
                        scope_end(match.start())))
    # A String/var local derived from a tracked local is tracked too:
    # `String m = n.trim(); m.equals("colorValue")` is the same route
    # one hop further. Iterate so chains of derivations settle.
    declarations = [(match.group(1), match.group(2), match.start(),
                     match.end(), scope_end(match.start()))
                    for match in re.finditer(
                        r"\b(?:String|var)\s+(\w+)\s*=\s*([^;]+);", code)]
    changed = True
    while changed:
        changed = False
        for name, initializer, at, end, scope in declarations:
            if ".getName()" in initializer or (name, end, scope) in tracked:
                continue
            if any(start <= at < limit and
                   re.search(r"(?<![\w.])" + re.escape(var) + r"\b", initializer)
                   for var, start, limit in tracked):
                tracked.append((name, end, scope))
                changed = True
    tracked = sorted(set(tracked))

    def is_tracked(name, at):
        return any(name == var and start <= at < end
                   for var, start, end in tracked)

    def is_getname_expression(expression, at):
        """True when `expression` carries a getName() result, however derived.

        The receiver/argument of a comparison is inspected as a whole
        expression, not only in the direct `f.getName().equals(...)`
        spelling: chained (`f.getName().trim()`), wrapped
        (`String.valueOf(f.getName())`), concatenated
        (`"pre" + f.getName()`), and tracked-local forms (`n.trim()`)
        all carry the member name into the comparison.
        """
        if ".getName()" in expression:
            return True
        return any(re.search(r"(?<![\w.])" + re.escape(var) + r"\b", expression)
                   for var, start, end in tracked if start <= at < end)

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

    def receiver_before(end):
        """Receiver expression text ending just before offset `end`."""
        index = end - 1
        while index >= 0 and code[index] in " \t\r\n":
            index -= 1
        last_was_call = False
        while index >= 0:
            char = code[index]
            last_was_call = char in ")]"
            if char in ")]":
                depth = 0
                while index >= 0:
                    if code[index] in ")]":
                        depth += 1
                    elif code[index] in "([{":
                        depth -= 1
                        if depth == 0:
                            break
                    index -= 1
                index -= 1
            elif char == '"':
                index = code.rfind('"', 0, index) - 1
            elif char.isalnum() or char == "_":
                while index >= 0 and (code[index].isalnum() or code[index] == "_"):
                    index -= 1
            else:
                break
            before_space = index
            while index >= 0 and code[index] in " \t\r\n":
                index -= 1
            spaced = index != before_space
            if index >= 0 and code[index] == "." and not code.startswith("..", index):
                index -= 1
                while index >= 0 and code[index] in " \t\r\n":
                    index -= 1
                continue
            if index >= 0 and (code[index].isalnum() or code[index] in '_)]"') \
                    and (last_was_call or not spaced or code[index] in ")]"):
                continue  # attached name/call/literal: getSourceName(), (cast)name
            break
        return code[index + 1:end].strip()

    # Every other comparison shape: inspect both the receiver and the
    # argument expression for a getName() result. A derived receiver
    # (`f.getName().trim().equals("colorValue")`,
    # `String.valueOf(f.getName()).equals(...)`,
    # `("pre" + f.getName()).endsWith(...)`, `n.trim().equals(...)`)
    # records its argument; a derived argument
    # (`"colorValue".equals(f.getName().trim())`, any receiver at all)
    # records its receiver. The direct chain and a bare tracked
    # receiver are recorded by their own routes above/below, never
    # twice, and Objects.equals by its route below.
    for match in REVERSED_COMPARE.finditer(code):
        arguments = split_arguments(code, match.end() - 1)
        if not arguments:
            continue
        receiver = receiver_before(match.start())
        if not receiver or receiver.endswith(".getName()") \
                or receiver.rsplit(".", 1)[-1] == "Objects":
            continue
        if re.fullmatch(r"\w+", receiver) and is_tracked(receiver, match.start()):
            continue
        if is_getname_expression(receiver, match.start()):
            record("getname", match.group(1), arguments[0], match.start())
        elif is_getname_expression(arguments[0], match.start()):
            record("getname", match.group(1), receiver, match.start())
    # Tracked local as receiver: n.equals("colorValue")
    for var, start, end in tracked:
        receiver = re.compile(
            r"\b" + re.escape(var) +
            r"\s*\.\s*(equals|equalsIgnoreCase|contentEquals|startsWith|endsWith|contains|matches)\s*\(")
        for match in receiver.finditer(code, start, end):
            arguments = split_arguments(code, match.end() - 1)
            if arguments:
                record("getname", match.group(1), arguments[0], match.start())
    # Objects.equals(f.getName(), "colorValue") either way round, and a
    # static-imported bare equals(...) in the same shape.
    for pattern in (OBJECTS_EQUALS, BARE_EQUALS):
        for match in pattern.finditer(code):
            arguments = split_arguments(code, match.end() - 1)
            if not arguments or len(arguments) != 2:
                continue
            first, second = arguments
            if is_getname_expression(first, match.start()):
                record("getname", "equals", second, match.start())
            elif is_getname_expression(second, match.start()):
                record("getname", "equals", first, match.start())
    # Identity comparison: `f.getName() == "colorValue"` (or `!=`,
    # either way round, derived forms included) is member matching by
    # spelling just as equals is, interning aside. A null/boolean/
    # numeric/char other side is not name matching, and neither is a
    # derived side reduced to a non-string terminal call
    # (`f.getName().length() == count`).
    def operand_before(end):
        depth = 0
        index = end - 1
        while index >= 0:
            char = code[index]
            if char in ")]":
                depth += 1
            elif char in "([{":
                if depth == 0:
                    break
                depth -= 1
            elif depth == 0 and (char in ";,?:&|=<>!^~" or
                                 code.startswith("->", index)):
                break
            index -= 1
        return re.sub(r"^\s*(?:return|if|while|for|case|throw|assert)\b\s*",
                      "", code[index + 1:end].strip())

    def operand_after(start):
        depth = 0
        index = start
        while index < len(code):
            char = code[index]
            if char in "([{":
                depth += 1
            elif char in ")]}":
                if depth == 0:
                    break
                depth -= 1
            elif depth == 0 and (char in ";,?:&|=<>!^~" or
                                 code.startswith("->", index)):
                break
            index += 1
        return code[start:index].strip()

    def is_string_derived(expression, at):
        """True when the whole operand is a string carrying a member name.

        Identity comparison is also how enums and booleans compare, so
        mere containment is not enough here: `resolve(...).filter(
        s -> s.getName().equals(x)).orElse(null) == BlendMode.OFF`
        mentions getName() but compares an enum. The operand must be
        headed by getName() / a tracked local (chain, cast, concat, or
        a known string wrapper around one), with no lambda inside.
        """
        text = expression.strip()
        text = re.sub(r"^\(\s*String\s*\)\s*", "", text)
        if text.startswith("(") and text.endswith(")"):
            depth = 0
            for index, char in enumerate(text):
                if char == "(":
                    depth += 1
                elif char == ")":
                    depth -= 1
                    if depth == 0 and index < len(text) - 1:
                        break
            else:
                text = text[1:-1].strip()
        if "->" in text:
            return False
        # Top-level concatenation: one derived part carries the name.
        parts, depth, start = [], 0, 0
        for index, char in enumerate(text):
            if char in "([{":
                depth += 1
            elif char in ")]}":
                depth -= 1
            elif char == "+" and depth == 0:
                parts.append(text[start:index])
                start = index + 1
        if parts:
            parts.append(text[start:])
            return any(is_string_derived(part, at) for part in parts)
        chain = r"(?:\s*\.\s*\w+\s*\((?:[^()]|\([^()]*\))*\))*\s*$"
        if re.search(r"\.getName\(\)" + chain, text):
            return not re.search(
                r"\.\s*(?:length|hashCode|isEmpty|isBlank|indexOf|"
                r"lastIndexOf|compareTo|codePointAt|charAt)\s*\(", text)
        head = re.match(r"(\w+)" + chain, text)
        if head and is_tracked(head.group(1), at):
            return True
        wrapper = re.fullmatch(
            r"(?:\w+\s*\.\s*)*(valueOf|requireNonNull|format|join|"
            r"copyValueOf)\s*\((.*)\)", text, re.S)
        return bool(wrapper) and is_getname_expression(wrapper.group(2), at)

    for match in re.finditer(r"==|!=", code):
        left = operand_before(match.start())
        right = operand_after(match.end())
        for derived, other in ((left, right), (right, left)):
            if not is_string_derived(derived, match.start()):
                continue
            if other in ("null", "true", "false") or \
                    re.fullmatch(r"[+-]?[\d_][\w.]*|'\\?.'", other, re.S):
                break
            record("getname", match.group(0), other, match.start())
            break
    # ::equals on a literal, constant, tracked local, getName() result
    # or expression derived from one, String, or Objects. A named
    # type's ::equals (Vector2f::equals) cannot compare a member name
    # and is not a site.
    for match in METHOD_REF_EQUALS.finditer(code):
        receiver = receiver_before(match.start())
        if not receiver:
            continue
        if literal_value(receiver, match.start()) is not None:
            record("getname", "equals", receiver, match.start())
        elif is_getname_expression(receiver, match.start()) or \
                receiver.rsplit(".", 1)[-1] in ("String", "Objects") or \
                (re.fullmatch(r"\w+", receiver) and
                 (is_tracked(receiver, match.start()) or receiver[0].islower())):
            sites["getname_variable"].append(
                ("equals", restore(receiver) + "::equals", line(match.start())))

    # Pairing units: one resolver/table call or string-array row
    # carrying the spellings together, down to a single literal or
    # resolved constant. Only spellings inside a unit that also
    # carries an SRG spelling are tied proof; an SRG spelling in an
    # unrelated string (a log message) counts for nothing, and every
    # unit in a vanilla-paired file must itself carry an SRG sibling
    # (or be pinned allowed_unpaired), so a dead paired unit cannot
    # rescue a live MCP-only row. A unit nested inside a wider unit
    # (List.of inside Map.entry) is judged as part of the outer unit.
    def unit_values(fragments, at):
        values = []
        for fragment in fragments:
            for token in re.finditer(r'"\x01(\d+)\x01"|\b(\w+)\b', fragment):
                if token.group(1) is not None:
                    value = literals[int(token.group(1))]
                    if value is not None:
                        values.append(value)
                else:
                    value = resolve_constant(token.group(2), at)
                    if value is not None:
                        values.append(value)
        return values

    def call_end(open_index):
        depth = 0
        for index in range(open_index, len(code)):
            if code[index] in "([{":
                depth += 1
            elif code[index] in ")]}":
                depth -= 1
                if depth == 0:
                    return index + 1
        return len(code)

    units = []  # (values, start, end)
    for pattern in (PAIRING_CALL, COLLECTION_CALL):
        for match in pattern.finditer(code):
            arguments = split_arguments(code, match.end() - 1)
            if not arguments:
                continue
            values = unit_values(arguments, match.start())
            if values:
                units.append((values, match.start(), call_end(match.end() - 1)))
    for match in MAP_OF.finditer(code):
        arguments = split_arguments(code, match.end() - 1)
        if not arguments:
            continue
        # Map.of pairs key/value; each pair is its own unit, so an
        # SRG spelling in a later pair cannot pair an earlier one.
        for index in range(0, len(arguments), 2):
            values = unit_values(arguments[index:index + 2], match.start())
            if values:
                units.append((values, match.start(), call_end(match.end() - 1)))
    array_rows = [match.end() - 1 for match in
                  re.finditer(r"new\s+String\s*\[\]\s*\{", code)]
    array_rows += [match.end() - 1 for match in re.finditer(
        r"\bString\s*\[\]\s*\w+\s*=\s*\{", code)]
    array_rows += [match.end() - 1 for match in re.finditer(
        r"(?:new\s+String\s*\[\]\s*\[\]|\bString\s*\[\]\s*\[\]\s*\w+\s*=)\s*\{", code)]
    for open_index in sorted(set(array_rows)):
        body = _brace_body(code, open_index)
        if body is None:
            continue
        # Innermost brace groups are the rows; an outer group carrying
        # an SRG spelling must not pair a sibling row that lacks one.
        groups = []
        stack = []
        for offset, char in enumerate(body):
            if char == "{":
                stack.append([offset, False])
            elif char == "}" and stack:
                start, has_child = stack.pop()
                if stack:
                    stack[-1][1] = True
                if not has_child:
                    groups.append((body[start + 1:offset],
                                   open_index + 1 + start,
                                   open_index + 1 + offset + 1))
        if not groups:
            groups = [(body, open_index, open_index + len(body) + 2)]
        for fragment, start, end in groups:
            values = unit_values([fragment], start)
            if values:
                units.append((values, start, end))
    kept_units = []
    for unit in sorted(units, key=lambda item: (item[1], -item[2])):
        if kept_units and kept_units[-1][1] <= unit[1] and unit[2] <= kept_units[-1][2] \
                and (kept_units[-1][2] - kept_units[-1][1]) > (unit[2] - unit[1]):
            continue  # nested inside the wider unit just kept
        kept_units.append(unit)
    units = kept_units
    tied = set()
    for values, at, _end in units:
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
            allowed = Counter(tuple(item) for item in entry.get("allowed_unpaired", []))
            actual_unpaired = Counter(values for values, _line in sites["unpaired_units"])
            unpaired_lines = {}
            for values, line in sites["unpaired_units"]:
                unpaired_lines.setdefault(values, []).append(line)
            for values, count in sorted((actual_unpaired - allowed).items()):
                problems.append(
                    f"{relative}:{unpaired_lines[values][0]}: resolver/table unit "
                    f"{list(values)!r} x{count} carries MCP spellings with no SRG "
                    "sibling in the same unit; the shipped jar only carries the "
                    "SRG spelling (pin it in allowed_unpaired only if it is "
                    "genuinely not a vanilla name row)")
            for values, count in sorted((allowed - actual_unpaired).items()):
                problems.append(
                    f"{relative}: allowed_unpaired unit {list(values)!r} x{count} "
                    "no longer present; update the census in "
                    "scripts/check_srg_reflection.py")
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
