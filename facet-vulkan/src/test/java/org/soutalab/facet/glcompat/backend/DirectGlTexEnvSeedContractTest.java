package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.FloatBuffer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.GLSMTexEnvGen;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.ffp.FragmentKey;
import org.soutalab.facet.glcompat.stacks.TextureBindingStack;
import org.soutalab.facet.glcompat.states.TexEnvState;
import org.soutalab.facet.glcompat.states.TextureUnitArray;
import org.soutalab.facet.vulkan.NativeTextureBindings;
import org.soutalab.facet.vulkan.NativeTextureEnvironment;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * NativeTextureEnvironment -> GLSM TexEnv seed (#3655's reverse direction).
 *
 * <p>The GLSM stub mirrors its own texEnv writes into {@link NativeTextureEnvironment}, but the
 * manager mixin and hint entries cancel the GL call after writing the native store, so the GLSM
 * per-unit {@link TexEnvState} - read by uniforms and packed into {@link FragmentKey} - kept
 * whatever an earlier excursion left there. The excursion entrance now seeds every GLSM unit
 * from the native store, value-guarded like the lighting and fog seeds.
 */
class DirectGlTexEnvSeedContractTest {

    private static final int TEXTURE_UNITS = 4;
    private static final int[] SCALE_PNAMES = {GL13.GL_RGB_SCALE, GL11.GL_ALPHA_SCALE};
    /** The tracked enum pnames and the GL defaults TexEnvState.reset() starts from. */
    private static final int[][] ENUM_DEFAULTS = {
            {NativeTextureEnvironment.MODE, GL11.GL_MODULATE},
            {NativeTextureEnvironment.RGB, GL11.GL_MODULATE},
            {NativeTextureEnvironment.ALPHA, GL11.GL_MODULATE},
            {GL13.GL_SOURCE0_RGB, GL11.GL_TEXTURE},
            {GL13.GL_SOURCE1_RGB, GL13.GL_PREVIOUS},
            {GL13.GL_SOURCE2_RGB, GL13.GL_CONSTANT},
            {GL13.GL_SOURCE0_ALPHA, GL11.GL_TEXTURE},
            {GL13.GL_SOURCE1_ALPHA, GL13.GL_PREVIOUS},
            {GL13.GL_SOURCE2_ALPHA, GL13.GL_CONSTANT},
            {GL13.GL_OPERAND0_RGB, GL11.GL_SRC_COLOR},
            {GL13.GL_OPERAND1_RGB, GL11.GL_SRC_COLOR},
            {GL13.GL_OPERAND2_RGB, GL11.GL_SRC_ALPHA},
            {GL13.GL_OPERAND0_ALPHA, GL11.GL_SRC_ALPHA},
            {GL13.GL_OPERAND1_ALPHA, GL11.GL_SRC_ALPHA},
            {GL13.GL_OPERAND2_ALPHA, GL11.GL_SRC_ALPHA},
    };

    private int units;
    private int savedCtxActiveUnit;
    private int savedLedgerActiveUnit;
    private int savedTableActiveUnit;
    private int[][] savedNativeEnums;
    private int[][] savedNativeScales;
    private float[][] savedNativeColors;
    private SavedTexEnv[] savedGlsmStates;
    private final boolean[] savedGlsmEnabled = new boolean[TEXTURE_UNITS];
    private final int[] savedGlsmBinding = new int[TEXTURE_UNITS];
    private final int[] savedGlsmTarget = new int[TEXTURE_UNITS];
    private int[] savedLedgerTextures;
    private final boolean[] savedTableEnabled = new boolean[TEXTURE_UNITS];

    @BeforeEach
    void saveAndNormalize() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        Lane2StateMirror.current().reset();
        this.units = Math.min(GLStateManager.MAX_TEXTURE_UNITS, NativeTextureEnvironment.UNITS);
        this.savedCtxActiveUnit = GLStateManager.ctx().activeTextureUnit.getValue();
        GLStateManager.ctx().activeTextureUnit.setValue(0);

        NativeTextureEnvironment env = NativeTextureEnvironment.current();
        this.savedNativeEnums = new int[this.units][ENUM_DEFAULTS.length];
        this.savedNativeScales = new int[this.units][SCALE_PNAMES.length];
        this.savedNativeColors = new float[this.units][4];
        for (int unit = 0; unit < this.units; unit++) {
            for (int i = 0; i < ENUM_DEFAULTS.length; i++) {
                this.savedNativeEnums[unit][i] =
                        env.unitParameter(unit, ENUM_DEFAULTS[i][0]);
            }
            for (int i = 0; i < SCALE_PNAMES.length; i++) {
                this.savedNativeScales[unit][i] = env.unitParameter(unit, SCALE_PNAMES[i]);
            }
            for (int component = 0; component < 4; component++) {
                this.savedNativeColors[unit][component] =
                        env.unitColorComponent(unit, component);
            }
        }

        TextureUnitArray textures = GLStateManager.getTextures();
        this.savedGlsmStates = new SavedTexEnv[this.units];
        for (int unit = 0; unit < this.units; unit++) {
            this.savedGlsmStates[unit] = SavedTexEnv.of(textures.getTexEnvState(unit));
        }
        for (int unit = 0; unit < TEXTURE_UNITS; unit++) {
            this.savedGlsmEnabled[unit] = textures.getTextureUnitStates(unit).isEnabled();
            TextureBindingStack binding = textures.getTextureUnitBindings(unit);
            this.savedGlsmBinding[unit] = binding.getBinding();
            this.savedGlsmTarget[unit] = binding.getTarget();
        }
        NativeTextureBindings ledger = NativeTextureBindings.current();
        this.savedLedgerActiveUnit = ledger.activeUnit();
        this.savedLedgerTextures = new int[this.units];
        for (int unit = 0; unit < this.units; unit++) {
            this.savedLedgerTextures[unit] = ledger.texture2d(unit);
        }
        RenderStateTable table = RenderStateTable.current();
        this.savedTableActiveUnit = table.activeTextureUnit();
        for (int unit = 0; unit < TEXTURE_UNITS; unit++) {
            this.savedTableEnabled[unit] = table.texture2dEnabled(unit);
        }

        // A clean, known world for every test: default native tex-env, default GLSM tex-env,
        // empty texture gate. The family is restored in restore().
        setNativeDefaults(env);
        for (int unit = 0; unit < this.units; unit++) {
            TexEnvState state = textures.getTexEnvState(unit);
            state.beforeModify();
            state.reset();
        }
        for (int unit = 0; unit < TEXTURE_UNITS; unit++) {
            textures.getTextureUnitStates(unit).setEnabled(false);
            TextureBindingStack binding = textures.getTextureUnitBindings(unit);
            if (binding.getBinding() != 0 || binding.getTarget() != GL11.GL_TEXTURE_2D) {
                binding.beforeModify();
                binding.setBinding(0, GL11.GL_TEXTURE_2D);
            }
            table.setActiveTextureUnit(unit);
            table.setTexture2dEnabled(false);
        }
        table.setActiveTextureUnit(0);
        for (int unit = 0; unit < this.units; unit++) {
            ledger.activeUnit(unit);
            ledger.bindTexture2d(0);
        }
        ledger.activeUnit(0);
    }

    @AfterEach
    void restore() {
        TextureUnitArray textures = GLStateManager.getTextures();
        for (int unit = 0; unit < this.units; unit++) {
            this.savedGlsmStates[unit].restore(textures.getTexEnvState(unit));
        }
        for (int unit = 0; unit < TEXTURE_UNITS; unit++) {
            textures.getTextureUnitStates(unit).setEnabled(this.savedGlsmEnabled[unit]);
            TextureBindingStack binding = textures.getTextureUnitBindings(unit);
            if (binding.getBinding() != this.savedGlsmBinding[unit]
                    || binding.getTarget() != this.savedGlsmTarget[unit]) {
                binding.beforeModify();
                binding.setBinding(this.savedGlsmBinding[unit], this.savedGlsmTarget[unit]);
            }
        }
        NativeTextureEnvironment env = NativeTextureEnvironment.current();
        for (int unit = 0; unit < this.units; unit++) {
            for (int i = 0; i < ENUM_DEFAULTS.length; i++) {
                env.parameter(unit, NativeTextureEnvironment.TARGET, ENUM_DEFAULTS[i][0],
                        this.savedNativeEnums[unit][i]);
            }
            for (int i = 0; i < SCALE_PNAMES.length; i++) {
                env.parameter(unit, NativeTextureEnvironment.TARGET, SCALE_PNAMES[i],
                        this.savedNativeScales[unit][i]);
            }
            env.color(unit, NativeTextureEnvironment.TARGET, NativeTextureEnvironment.COLOR,
                    this.savedNativeColors[unit][0], this.savedNativeColors[unit][1],
                    this.savedNativeColors[unit][2], this.savedNativeColors[unit][3]);
        }
        NativeTextureBindings ledger = NativeTextureBindings.current();
        for (int unit = 0; unit < this.units; unit++) {
            ledger.activeUnit(unit);
            ledger.bindTexture2d(this.savedLedgerTextures[unit]);
        }
        ledger.activeUnit(this.savedLedgerActiveUnit);
        RenderStateTable table = RenderStateTable.current();
        for (int unit = 0; unit < TEXTURE_UNITS; unit++) {
            table.setActiveTextureUnit(unit);
            table.setTexture2dEnabled(this.savedTableEnabled[unit]);
        }
        table.setActiveTextureUnit(this.savedTableActiveUnit);
        GLStateManager.ctx().activeTextureUnit.setValue(this.savedCtxActiveUnit);
    }

    @Test
    void freshDefaultEnvironmentLeavesGlsmStateAndGenerationUnchanged() {
        int generation = GLStateManager.ctx().fragmentGeneration;
        seed();
        assertEquals(generation, GLStateManager.ctx().fragmentGeneration,
                "a default native tex-env must seed no change and bump no generation");
        assertDefaultTexEnv(0);
        assertDefaultTexEnv(1);
        assertDefaultTexEnv(2);
    }

    @Test
    void combineSubtractAndEnvColorSeedGlsmAndFragmentKey() {
        NativeTextureEnvironment env = NativeTextureEnvironment.current();
        // Unit 0: explicit unit setters, the full combine/subtract shape with non-default args.
        env.parameter(0, NativeTextureEnvironment.TARGET, NativeTextureEnvironment.MODE,
                GL13.GL_COMBINE);
        env.parameter(0, NativeTextureEnvironment.TARGET, NativeTextureEnvironment.RGB,
                GL13.GL_SUBTRACT);
        env.parameter(0, NativeTextureEnvironment.TARGET, NativeTextureEnvironment.ALPHA,
                GL13.GL_SUBTRACT);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL13.GL_SOURCE0_RGB, GL13.GL_CONSTANT);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL13.GL_SOURCE1_RGB, GL13.GL_PRIMARY_COLOR);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL13.GL_SOURCE2_RGB, GL11.GL_TEXTURE);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL13.GL_SOURCE0_ALPHA, GL13.GL_CONSTANT);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL13.GL_SOURCE1_ALPHA, GL13.GL_PREVIOUS);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL13.GL_SOURCE2_ALPHA,
                GL13.GL_PRIMARY_COLOR);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL13.GL_OPERAND0_RGB,
                GL11.GL_ONE_MINUS_SRC_COLOR);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL13.GL_OPERAND1_RGB, GL11.GL_SRC_ALPHA);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL13.GL_OPERAND2_RGB,
                GL11.GL_ONE_MINUS_SRC_COLOR);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL13.GL_OPERAND0_ALPHA,
                GL11.GL_ONE_MINUS_SRC_ALPHA);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL13.GL_OPERAND1_ALPHA,
                GL11.GL_ONE_MINUS_SRC_ALPHA);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL13.GL_OPERAND2_ALPHA,
                GL11.GL_ONE_MINUS_SRC_ALPHA);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL13.GL_RGB_SCALE, 2);
        env.parameter(0, NativeTextureEnvironment.TARGET, GL11.GL_ALPHA_SCALE, 4);
        env.color(0, NativeTextureEnvironment.TARGET, NativeTextureEnvironment.COLOR,
                1.0F, 0.0F, 0.0F, 0.3F);

        // Unit 1: the hurt-tint shape through the active-unit entries, then the game restores
        // unit 0 before the excursion opens - the unit-1 colour must still seed.
        RenderStateTable table = RenderStateTable.current();
        table.setActiveTextureUnit(1);
        env.parameter(NativeTextureEnvironment.TARGET, NativeTextureEnvironment.MODE, GL13.GL_COMBINE);
        env.parameter(NativeTextureEnvironment.TARGET, NativeTextureEnvironment.RGB, GL13.GL_INTERPOLATE);
        env.parameter(NativeTextureEnvironment.TARGET, GL13.GL_SOURCE0_RGB, GL13.GL_CONSTANT);
        env.color(NativeTextureEnvironment.TARGET, NativeTextureEnvironment.COLOR,
                0.25F, 0.5F, 0.75F, 1.0F);
        table.setActiveTextureUnit(0);

        int generation = GLStateManager.ctx().fragmentGeneration;
        seed();
        assertTrue(GLStateManager.ctx().fragmentGeneration > generation,
                "seeding a changed tex-env must bump the fragment generation");

        TexEnvState state0 = GLStateManager.getTextures().getTexEnvState(0);
        assertEquals(GL13.GL_COMBINE, state0.mode);
        assertEquals(GL13.GL_SUBTRACT, state0.combineRgb);
        assertEquals(GL13.GL_SUBTRACT, state0.combineAlpha);
        assertEquals(GL13.GL_CONSTANT, state0.sourceRgb[0]);
        assertEquals(GL13.GL_PRIMARY_COLOR, state0.sourceRgb[1]);
        assertEquals(GL11.GL_TEXTURE, state0.sourceRgb[2]);
        assertEquals(GL13.GL_CONSTANT, state0.sourceAlpha[0]);
        assertEquals(GL13.GL_PREVIOUS, state0.sourceAlpha[1]);
        assertEquals(GL13.GL_PRIMARY_COLOR, state0.sourceAlpha[2]);
        assertEquals(GL11.GL_ONE_MINUS_SRC_COLOR, state0.operandRgb[0]);
        assertEquals(GL11.GL_SRC_ALPHA, state0.operandRgb[1]);
        assertEquals(GL11.GL_ONE_MINUS_SRC_COLOR, state0.operandRgb[2]);
        assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, state0.operandAlpha[0]);
        assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, state0.operandAlpha[1]);
        assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, state0.operandAlpha[2]);
        assertEquals(2.0F, state0.scaleRgb);
        assertEquals(4.0F, state0.scaleAlpha);
        assertEquals(1.0F, state0.envColorR);
        assertEquals(0.0F, state0.envColorG);
        assertEquals(0.0F, state0.envColorB);
        assertEquals(0.3F, state0.envColorA);

        TexEnvState state1 = GLStateManager.getTextures().getTexEnvState(1);
        assertEquals(GL13.GL_COMBINE, state1.mode);
        assertEquals(GL13.GL_INTERPOLATE, state1.combineRgb);
        assertEquals(GL11.GL_MODULATE, state1.combineAlpha);
        assertEquals(GL13.GL_CONSTANT, state1.sourceRgb[0]);
        assertEquals(0.25F, state1.envColorR);
        assertEquals(0.5F, state1.envColorG);
        assertEquals(0.75F, state1.envColorB);
        assertEquals(1.0F, state1.envColorA);
        assertDefaultTexEnv(2);

        // Query path reads the seeded state on the active unit: in
        // single-table mode that is RenderStateTable's unit, so move it
        // with the GLSM context unit (restore() puts both back).
        RenderStateTable.current().setActiveTextureUnit(0);
        GLStateManager.ctx().activeTextureUnit.setValue(0);
        assertEquals(GL13.GL_COMBINE,
                GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE));
        assertEquals(GL13.GL_SUBTRACT,
                GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB));
        assertEquals(GL13.GL_CONSTANT,
                GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_SOURCE0_RGB));
        assertEquals(2, GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE));
        assertEquals(4, GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_ALPHA_SCALE));
        RenderStateTable.current().setActiveTextureUnit(1);
        GLStateManager.ctx().activeTextureUnit.setValue(1);
        assertEquals(GL13.GL_INTERPOLATE,
                GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB));
        FloatBuffer color = FloatBuffer.allocate(4);
        GLSMTexEnvGen.glGetTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, color);
        assertEquals(0.25F, color.get(0));
        assertEquals(0.5F, color.get(1));
        assertEquals(0.75F, color.get(2));
        assertEquals(1.0F, color.get(3));

        // The FFP fragment key encodes the seeded combine modes, args and scales.
        enableAndBind(0, 116);
        enableAndBind(1, 201);
        FragmentKey key = FragmentKey.fromState();
        assertEquals(FragmentKey.TEX_ENV_COMBINE, key.unitMode(0));
        assertEquals(FragmentKey.COMBINE_SUBTRACT, key.unitCombineRgb(0));
        assertEquals(FragmentKey.COMBINE_SUBTRACT, key.unitCombineAlpha(0));
        assertTrue(key.unitNeedsEnvColor(0), "a constant source needs the env-colour uniform");
        assertEquals(1, key.unitScaleShiftRgb(0), "scale 2 encodes as shift 1");
        assertEquals(2, key.unitScaleShiftAlpha(0), "scale 4 encodes as shift 2");
        assertEquals(FragmentKey.SRC_CONSTANT, key.unitSourceRgb(0, 0));
        assertEquals(FragmentKey.OP_ONE_MINUS_SRC_COLOR, key.unitOperandRgb(0, 0));
        assertEquals(FragmentKey.SRC_PRIMARY_COLOR, key.unitSourceRgb(0, 1));
        assertEquals(FragmentKey.OP_SRC_ALPHA, key.unitOperandRgb(0, 1));
        assertEquals(FragmentKey.SRC_CONSTANT, key.unitSourceAlpha(0, 0));
        assertEquals(FragmentKey.OP_ONE_MINUS_SRC_ALPHA, key.unitOperandAlpha(0, 0));
        assertEquals(FragmentKey.TEX_ENV_COMBINE, key.unitMode(1));
        assertEquals(FragmentKey.COMBINE_INTERPOLATE, key.unitCombineRgb(1));
        assertEquals(FragmentKey.SRC_CONSTANT, key.unitSourceRgb(1, 0));
    }

    @Test
    void repeatedSeedIsIdempotentAndGenerationBumpsOnlyOnChange() {
        NativeTextureEnvironment env = NativeTextureEnvironment.current();
        env.parameter(1, NativeTextureEnvironment.TARGET, NativeTextureEnvironment.MODE,
                GL13.GL_COMBINE);
        env.parameter(1, NativeTextureEnvironment.TARGET, NativeTextureEnvironment.RGB,
                GL13.GL_SUBTRACT);

        int generation = GLStateManager.ctx().fragmentGeneration;
        seed();
        int afterFirst = GLStateManager.ctx().fragmentGeneration;
        assertTrue(afterFirst > generation, "a changed unit bumps the fragment generation");
        assertEquals(GL13.GL_COMBINE, GLStateManager.getTextures().getTexEnvState(1).mode);
        assertEquals(GL13.GL_SUBTRACT, GLStateManager.getTextures().getTexEnvState(1).combineRgb);
        assertDefaultTexEnv(0);

        seed();
        assertEquals(afterFirst, GLStateManager.ctx().fragmentGeneration,
                "seeding an unchanged environment must not bump the generation again");
        assertEquals(GL13.GL_COMBINE, GLStateManager.getTextures().getTexEnvState(1).mode);

        env.parameter(1, NativeTextureEnvironment.TARGET, NativeTextureEnvironment.RGB, GL13.GL_ADD);
        seed();
        assertEquals(afterFirst + 1, GLStateManager.ctx().fragmentGeneration,
                "only the changed field bumps the generation");
        assertEquals(GL13.GL_ADD, GLStateManager.getTextures().getTexEnvState(1).combineRgb);

        env.parameter(1, NativeTextureEnvironment.TARGET, NativeTextureEnvironment.MODE,
                GL11.GL_MODULATE);
        env.parameter(1, NativeTextureEnvironment.TARGET, NativeTextureEnvironment.RGB,
                GL11.GL_MODULATE);
        seed();
        assertDefaultTexEnv(1);
        assertEquals(afterFirst + 2, GLStateManager.ctx().fragmentGeneration,
                "returning to the defaults is a change too");
    }

    private static void seed() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        try (LightStateRegister register = new LightStateRegister()) {
            runtime.stateTracker.syncFromRegister(register);
        }
    }

    private static void setNativeDefaults(NativeTextureEnvironment env) {
        for (int unit = 0; unit < Math.min(GLStateManager.MAX_TEXTURE_UNITS,
                NativeTextureEnvironment.UNITS); unit++) {
            for (int[] row : ENUM_DEFAULTS) {
                env.parameter(unit, NativeTextureEnvironment.TARGET, row[0], row[1]);
            }
            for (int pname : SCALE_PNAMES) {
                env.parameter(unit, NativeTextureEnvironment.TARGET, pname, 1);
            }
            env.color(unit, NativeTextureEnvironment.TARGET, NativeTextureEnvironment.COLOR,
                    0.0F, 0.0F, 0.0F, 0.0F);
        }
    }

    private static void enableAndBind(int unit, int name) {
        TextureUnitArray textures = GLStateManager.getTextures();
        textures.getTextureUnitStates(unit).setEnabled(true);
        TextureBindingStack binding = textures.getTextureUnitBindings(unit);
        binding.beforeModify();
        binding.setBinding(name, GL11.GL_TEXTURE_2D);
    }

    private static void assertDefaultTexEnv(int unit) {
        TexEnvState state = GLStateManager.getTextures().getTexEnvState(unit);
        assertEquals(GL11.GL_MODULATE, state.mode, "unit " + unit + " mode");
        assertEquals(GL11.GL_MODULATE, state.combineRgb, "unit " + unit + " combineRgb");
        assertEquals(GL11.GL_MODULATE, state.combineAlpha, "unit " + unit + " combineAlpha");
        assertEquals(GL11.GL_TEXTURE, state.sourceRgb[0], "unit " + unit + " sourceRgb[0]");
        assertEquals(GL13.GL_PREVIOUS, state.sourceRgb[1], "unit " + unit + " sourceRgb[1]");
        assertEquals(GL13.GL_CONSTANT, state.sourceRgb[2], "unit " + unit + " sourceRgb[2]");
        assertEquals(GL11.GL_TEXTURE, state.sourceAlpha[0], "unit " + unit + " sourceAlpha[0]");
        assertEquals(GL13.GL_PREVIOUS, state.sourceAlpha[1], "unit " + unit + " sourceAlpha[1]");
        assertEquals(GL13.GL_CONSTANT, state.sourceAlpha[2], "unit " + unit + " sourceAlpha[2]");
        assertEquals(GL11.GL_SRC_COLOR, state.operandRgb[0], "unit " + unit + " operandRgb[0]");
        assertEquals(GL11.GL_SRC_COLOR, state.operandRgb[1], "unit " + unit + " operandRgb[1]");
        assertEquals(GL11.GL_SRC_ALPHA, state.operandRgb[2], "unit " + unit + " operandRgb[2]");
        assertEquals(GL11.GL_SRC_ALPHA, state.operandAlpha[0], "unit " + unit + " operandAlpha[0]");
        assertEquals(GL11.GL_SRC_ALPHA, state.operandAlpha[1], "unit " + unit + " operandAlpha[1]");
        assertEquals(GL11.GL_SRC_ALPHA, state.operandAlpha[2], "unit " + unit + " operandAlpha[2]");
        assertEquals(1.0F, state.scaleRgb, "unit " + unit + " scaleRgb");
        assertEquals(1.0F, state.scaleAlpha, "unit " + unit + " scaleAlpha");
        assertEquals(0.0F, state.envColorR, "unit " + unit + " envColorR");
        assertEquals(0.0F, state.envColorG, "unit " + unit + " envColorG");
        assertEquals(0.0F, state.envColorB, "unit " + unit + " envColorB");
        assertEquals(0.0F, state.envColorA, "unit " + unit + " envColorA");
    }

    /** Immutable copy of one unit's GLSM TexEnvState for the test's restore step. */
    private record SavedTexEnv(int mode, int combineRgb, int combineAlpha,
            int[] sourceRgb, int[] sourceAlpha, int[] operandRgb, int[] operandAlpha,
            float scaleRgb, float scaleAlpha,
            float envColorR, float envColorG, float envColorB, float envColorA) {
        static SavedTexEnv of(TexEnvState state) {
            return new SavedTexEnv(state.mode, state.combineRgb, state.combineAlpha,
                    state.sourceRgb.clone(), state.sourceAlpha.clone(),
                    state.operandRgb.clone(), state.operandAlpha.clone(),
                    state.scaleRgb, state.scaleAlpha,
                    state.envColorR, state.envColorG, state.envColorB, state.envColorA);
        }

        void restore(TexEnvState state) {
            state.beforeModify();
            state.mode = mode;
            state.combineRgb = combineRgb;
            state.combineAlpha = combineAlpha;
            System.arraycopy(sourceRgb, 0, state.sourceRgb, 0, 3);
            System.arraycopy(sourceAlpha, 0, state.sourceAlpha, 0, 3);
            System.arraycopy(operandRgb, 0, state.operandRgb, 0, 3);
            System.arraycopy(operandAlpha, 0, state.operandAlpha, 0, 3);
            state.scaleRgb = scaleRgb;
            state.scaleAlpha = scaleAlpha;
            state.envColorR = envColorR;
            state.envColorG = envColorG;
            state.envColorB = envColorB;
            state.envColorA = envColorA;
        }
    }
}
