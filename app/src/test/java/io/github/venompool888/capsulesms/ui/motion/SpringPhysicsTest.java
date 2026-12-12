package io.github.venompool888.capsulesms.ui.motion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class SpringPhysicsTest {
    private static final float DT_60HZ = 1f / 60f;

    @Test
    public void tiersMatchUnifiedMotionSpec() {
        assertEquals(0.75f, Motion.Tier.SNAPPY.dampingRatio, 1e-5f);
        assertEquals(1500f, Motion.Tier.SNAPPY.stiffness, 1e-5f);

        assertEquals(0.80f, Motion.Tier.SMOOTH.dampingRatio, 1e-5f);
        assertEquals(400f, Motion.Tier.SMOOTH.stiffness, 1e-5f);

        assertEquals(0.50f, Motion.Tier.BOUNCY.dampingRatio, 1e-5f);
        assertEquals(200f, Motion.Tier.BOUNCY.stiffness, 1e-5f);

        assertEquals(0.96f, Motion.PRESS_SCALE, 1e-5f);
        assertEquals(200L, Motion.COLOR_TWEEN_MS);
    }

    @Test
    public void allTiersConvergeCleanlyToTarget() {
        for (Motion.Tier tier : Motion.Tier.values()) {
            float value = 0f;
            float velocity = 0f;
            boolean settled = false;
            for (int frame = 0; frame < 300; frame++) {
                Motion.SpringState state = Motion.SpringSolver.step(
                        value, 100f, velocity, DT_60HZ, tier, 0.5f);
                value = state.value;
                velocity = state.velocity;
                if (state.settled) {
                    settled = true;
                    break;
                }
            }
            assertTrue("Tier " + tier + " should settle within 5s", settled);
            assertEquals(100f, value, 1e-4f);
            assertEquals(0f, velocity, 1e-4f);
        }
    }

    @Test
    public void bouncyOvershootsMoreThanSmoothAndSnappy() {
        float bouncyPeak = peakValue(Motion.Tier.BOUNCY, 0f, 1f, 0f);
        float smoothPeak = peakValue(Motion.Tier.SMOOTH, 0f, 1f, 0f);
        float snappyPeak = peakValue(Motion.Tier.SNAPPY, 0f, 1f, 0f);

        assertTrue("Bouncy should overshoot target (>1.10), got " + bouncyPeak, bouncyPeak > 1.10f);
        assertTrue("Smooth should have restrained overshoot (<1.05), got " + smoothPeak,
                smoothPeak > 1.0f && smoothPeak < 1.05f);
        assertTrue("Bouncy peak should exceed Smooth peak", bouncyPeak > smoothPeak);
        assertTrue("Bouncy peak should exceed Snappy peak", bouncyPeak > snappyPeak);
    }

    @Test
    public void snappySettlesFasterThanSmoothAndBouncy() {
        int snappyFrames = framesToSettle(Motion.Tier.SNAPPY, 0.96f, 1f, 0f, 0.001f);
        int smoothFrames = framesToSettle(Motion.Tier.SMOOTH, 0.96f, 1f, 0f, 0.001f);
        int bouncyFrames = framesToSettle(Motion.Tier.BOUNCY, 0.96f, 1f, 0f, 0.001f);

        assertTrue("Snappy (" + snappyFrames + ") should settle faster than Smooth (" + smoothFrames + ")",
                snappyFrames < smoothFrames);
        assertTrue("Smooth (" + smoothFrames + ") should settle faster than Bouncy (" + bouncyFrames + ")",
                smoothFrames < bouncyFrames);
    }

    @Test
    public void initialVelocityIsPreservedOnSwipeRelease() {
        // Released at -40px moving left at -800 px/s toward target 0px:
        // first frame MUST carry momentum further left before reversing back toward 0.
        Motion.SpringState firstFrame = Motion.SpringSolver.step(
                -40f, 0f, -800f, DT_60HZ, Motion.Tier.SMOOTH, 0.5f);
        assertTrue("Negative release velocity should carry position further negative first, got "
                + firstFrame.value, firstFrame.value < -40f);

        // Released at -40px moving right at +800 px/s toward target 0px:
        // should move significantly faster toward 0 than a zero-velocity release.
        Motion.SpringState zeroVel = Motion.SpringSolver.step(
                -40f, 0f, 0f, DT_60HZ, Motion.Tier.SMOOTH, 0.5f);
        Motion.SpringState positiveVel = Motion.SpringSolver.step(
                -40f, 0f, 800f, DT_60HZ, Motion.Tier.SMOOTH, 0.5f);
        assertTrue("Positive release velocity should advance faster toward 0",
                positiveVel.value > zeroVel.value + 5f);
    }

    @Test
    public void criticallyDampedAndOverdampedRemainStable() {
        Motion.SpringState critical = Motion.SpringSolver.step(0f, 1f, 0f, 0.05f, 1.0f, 400f, 0.001f);
        Motion.SpringState over = Motion.SpringSolver.step(0f, 1f, 0f, 0.05f, 1.4f, 400f, 0.001f);
        assertTrue(critical.value > 0f && critical.value <= 1f);
        assertTrue(over.value > 0f && over.value <= 1f);
    }

    private static float peakValue(Motion.Tier tier, float start, float target, float initVel) {
        float value = start;
        float velocity = initVel;
        float peak = start;
        for (int i = 0; i < 300; i++) {
            Motion.SpringState s = Motion.SpringSolver.step(
                    value, target, velocity, DT_60HZ, tier, 0.001f);
            value = s.value;
            velocity = s.velocity;
            if (value > peak) peak = value;
            if (s.settled) break;
        }
        return peak;
    }

    private static int framesToSettle(
            Motion.Tier tier, float start, float target, float initVel, float threshold) {
        float value = start;
        float velocity = initVel;
        for (int i = 1; i <= 600; i++) {
            Motion.SpringState s = Motion.SpringSolver.step(
                    value, target, velocity, DT_60HZ, tier, threshold);
            value = s.value;
            velocity = s.velocity;
            if (s.settled) return i;
        }
        return 600;
    }
}
