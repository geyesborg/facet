//! Native first-person hands. Java sends one [`Hand`] record of game state per
//! rendered hand; this module owns vanilla `ItemRenderer.renderItemInFirstPerson`'s
//! per-hand transform chains (arm placement, swing/equip curves, eat/drink, bow
//! and block poses), so no GL calls are observed for the hand.

use glam::{Mat4, Vec3};

/// Entity ids Java tags first-person poses with: main hand, off hand.
pub const HAND_ENTITY: [u32; 2] = [u32::MAX, u32::MAX - 1];

/// `EnumAction` + 1 for the hand's active item use; 0 when the hand isn't in use.
pub const USE_NONE: u32 = 1;
pub const USE_EAT: u32 = 2;
pub const USE_DRINK: u32 = 3;
pub const USE_BLOCK: u32 = 4;
pub const USE_BOW: u32 = 5;

pub const KIND_ARM: u32 = 1;
pub const KIND_ITEM: u32 = 2;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Hand {
    /// 0 main hand, 1 off hand.
    pub slot: u32,
    pub kind: u32,
    /// The hand's side (primary-hand setting applied).
    pub right: bool,
    /// Swing progress 0..1 (zero unless this hand is the swinging one).
    pub swing: f32,
    /// `1 - equippedProgress`, 0 fully raised.
    pub equip: f32,
    pub using: u32,
    /// `itemInUseCount - partialTicks + 1`.
    pub use_ticks: f32,
    pub max_use: f32,
    /// `EntityRenderer.getFOVModifier(partialTicks, false)` in degrees.
    pub fov: f32,
    /// The modelview vanilla set up before the hand: hurt tilt, view bob, arm lag.
    pub base: Mat4,
}

impl Hand {
    pub fn valid(&self) -> bool {
        self.slot < 2 && (KIND_ARM..=KIND_ITEM).contains(&self.kind) && self.using <= USE_BOW
            && [self.swing, self.equip, self.use_ticks, self.max_use, self.fov].iter().all(|v| v.is_finite())
            && self.fov > 0.0 && self.fov < 180.0 && self.base.is_finite()
    }

    /// The hand's model-space root in GL eye space.
    pub fn matrix(&self) -> Mat4 {
        let mut m = Chain(self.base);
        let s = if self.right { 1.0 } else { -1.0 };
        if self.kind == KIND_ARM {
            arm(&mut m, s, self.equip, self.swing);
        } else if self.using != 0 {
            match self.using {
                USE_EAT | USE_DRINK => {
                    eat(&mut m, s, self.use_ticks, self.max_use);
                    side(&mut m, s, self.equip);
                }
                USE_BOW => bow(&mut m, s, self.equip, self.max_use - self.use_ticks),
                _ => side(&mut m, s, self.equip),
            }
        } else {
            let root = self.swing.sqrt();
            m.translate(s * -0.4 * (root * PI).sin(), 0.2 * (root * TAU).sin(), -0.2 * (self.swing * PI).sin());
            side(&mut m, s, self.equip);
            let f = (self.swing * self.swing * PI).sin();
            m.rotate(s * (45.0 + f * -20.0), Vec3::Y);
            let f1 = (root * PI).sin();
            m.rotate(s * f1 * -20.0, Vec3::Z);
            m.rotate(f1 * -80.0, Vec3::X);
            m.rotate(s * -45.0, Vec3::Y);
        }
        m.0
    }
}

const PI: f32 = std::f32::consts::PI;
const TAU: f32 = std::f32::consts::TAU;

/// GlStateManager semantics: every op post-multiplies the current matrix.
struct Chain(Mat4);

impl Chain {
    fn translate(&mut self, x: f32, y: f32, z: f32) {
        self.0 *= Mat4::from_translation(Vec3::new(x, y, z));
    }

    fn rotate(&mut self, degrees: f32, axis: Vec3) {
        if degrees != 0.0 {
            self.0 *= Mat4::from_axis_angle(axis, degrees.to_radians());
        }
    }
}

/// `renderArmFirstPerson`: the bare arm, swinging when empty-handed.
fn arm(m: &mut Chain, s: f32, equip: f32, swing: f32) {
    let root = swing.sqrt();
    m.translate(s * (-0.3 * (root * PI).sin() + 0.64000005), 0.4 * (root * TAU).sin() - 0.6 + equip * -0.6,
        -0.4 * (swing * PI).sin() - 0.71999997);
    m.rotate(s * 45.0, Vec3::Y);
    m.rotate(s * (root * PI).sin() * 70.0, Vec3::Y);
    m.rotate(s * (swing * swing * PI).sin() * -20.0, Vec3::Z);
    m.translate(s * -1.0, 3.6, 3.5);
    m.rotate(s * 120.0, Vec3::Z);
    m.rotate(200.0, Vec3::X);
    m.rotate(s * -135.0, Vec3::Y);
    m.translate(s * 5.6, 0.0, 0.0);
}

/// `transformSideFirstPerson`.
fn side(m: &mut Chain, s: f32, equip: f32) {
    m.translate(s * 0.56, -0.52 + equip * -0.6, -0.72);
}

/// `transformEatFirstPerson`.
fn eat(m: &mut Chain, s: f32, ticks: f32, max_use: f32) {
    let progress = ticks / max_use;
    if progress < 0.8 {
        m.translate(0.0, ((ticks / 4.0 * PI).cos() * 0.1).abs(), 0.0);
    }
    let f = 1.0 - progress.powi(27);
    m.translate(f * 0.6 * s, f * -0.5, 0.0);
    m.rotate(s * f * 90.0, Vec3::Y);
    m.rotate(f * 10.0, Vec3::X);
    m.rotate(s * f * 30.0, Vec3::Z);
}

/// The bow draw pose; `drawn` is `maxUse - useTicks`.
fn bow(m: &mut Chain, s: f32, equip: f32, drawn: f32) {
    side(m, s, equip);
    m.translate(s * -0.2785682, 0.18344387, 0.15731531);
    m.rotate(-13.935, Vec3::X);
    m.rotate(s * 35.3, Vec3::Y);
    m.rotate(s * -9.785, Vec3::Z);
    let pull = drawn / 20.0;
    let pull = ((pull * pull + pull * 2.0) / 3.0).min(1.0);
    if pull > 0.1 {
        m.translate(0.0, ((drawn - 0.1) * 1.3).sin() * (pull - 0.1) * 0.004, 0.0);
    }
    m.translate(0.0, 0.0, pull * 0.04);
    m.0 *= Mat4::from_scale(Vec3::new(1.0, 1.0, 1.0 + pull * 0.2));
    m.rotate(s * 45.0, Vec3::NEG_Y);
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hand(kind: u32, right: bool) -> Hand {
        Hand { slot: 0, kind, right, swing: 0.0, equip: 0.0, using: 0, use_ticks: 0.0, max_use: 0.0, fov: 70.0, base: Mat4::IDENTITY }
    }

    #[test]
    fn idle_item_sits_at_the_side_offset() {
        let m = hand(KIND_ITEM, true).matrix();
        assert!(m.abs_diff_eq(Mat4::from_translation(Vec3::new(0.56, -0.52, -0.72)), 1e-5), "{m:?}");
    }

    #[test]
    fn left_hand_mirrors_right_across_x() {
        let mirror = Mat4::from_scale(Vec3::new(-1.0, 1.0, 1.0));
        for kind in [KIND_ARM, KIND_ITEM] {
            for swing in [0.0, 0.3, 0.7] {
                let right = Hand { swing, ..hand(kind, true) }.matrix();
                let left = Hand { swing, ..hand(kind, false) }.matrix();
                assert!((mirror * right * mirror).abs_diff_eq(left, 1e-4), "kind {kind} swing {swing}");
            }
        }
    }

    #[test]
    fn equip_lowers_the_hand() {
        let up = hand(KIND_ITEM, true).matrix().w_axis.y;
        let down = Hand { equip: 1.0, ..hand(KIND_ITEM, true) }.matrix().w_axis.y;
        assert!((up - down - 0.6).abs() < 1e-5);
    }

    #[test]
    fn rejects_invalid_state() {
        assert!(hand(KIND_ARM, true).valid());
        assert!(!Hand { kind: 3, ..hand(KIND_ARM, true) }.valid());
        assert!(!Hand { fov: f32::NAN, ..hand(KIND_ARM, true) }.valid());
        assert!(!Hand { using: 9, ..hand(KIND_ITEM, true) }.valid());
    }
}
