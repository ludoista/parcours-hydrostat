package dev.ludoista.parcours.physics.bar;

import dev.ludoista.parcours.state.BarPoleState;
import net.minecraft.util.Mth;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PoleAndCeilingPhysicsTest {
	@Test
	void poleSpinConservesScalarSpeedFromEntryThroughOrbitToTangentialEjectionAndBuildsOverFlow() {
		double r = PoleAction.ORBIT_RADIUS;
		// Pure tangential approach at 6.4 b/s (0.32 b/tick) at (relX = r, relZ = 0), moving along +Z
		double entrySpeedBpt = 0.32;
		double relX = r;
		double relZ = 0.0;
		double vx = 0.0;
		double vz = entrySpeedBpt;

		assertTrue(
			PoleAction.canEnterPoleSpin(true, r, entrySpeedBpt * 20.0, relX, relZ, vx, vz),
			"Tangential approach with orbital clearance must qualify for POLE_SPIN"
		);

		double omega0 = PoleAction.computeInitialOmega(relX, relZ, vx, vz, r);
		double expectedOmega0 = (entrySpeedBpt * PoleAction.ENTRY_WHIP_EFFICIENCY) / r;
		assertEquals(expectedOmega0, omega0, 1.0e-6, "omega = (vt * ENTRY_WHIP_EFFICIENCY) / R must be exact");

		// Ejecting immediately without whip charge applies SLINGSHOT_BASE_MULT to tangential speed
		double expectedEjectSpeed = Math.abs(omega0) * r * PoleAction.SLINGSHOT_BASE_MULT;
		double[] ejectVel = new double[2];
		PoleAction.computeEjectionVelocity(0.0, omega0, r, 0.0, 1.0, ejectVel);
		assertEquals(expectedEjectSpeed, Math.hypot(ejectVel[0], ejectVel[1]), 1.0e-6, "Tangential ejection must apply SLINGSHOT_BASE_MULT");

		// Aim-assisted ejection within same hemisphere blends up to MAX_EJECT_AIM_BLEND_RAD while conserving slingshot speed
		double[] aimedVel = new double[2];
		PoleAction.computeEjectionVelocity(0.0, omega0, r, -1.0, 0.1, aimedVel); // ~84 deg left of +Z -> clamped to MAX_EJECT_AIM_BLEND_RAD
		assertEquals(expectedEjectSpeed, Math.hypot(aimedVel[0], aimedVel[1]), 1.0e-6, "Aim-assisted ejection must conserve slingshot speed");
		double angleFromTangent = Math.acos(Mth.clamp(aimedVel[1] / expectedEjectSpeed, -1.0, 1.0));
		assertEquals(PoleAction.MAX_EJECT_AIM_BLEND_RAD, angleFromTangent, 1.0e-4, "Aim assist must clamp at MAX_EJECT_AIM_BLEND_RAD");

		// Boosting around the pole feeds Over-Flow up to MAX_OVERFLOW_SPIN and preserves it on ejection
		double theta = 0.0;
		double omega = omega0;
		float flow = 0.85f;
		double[] out3 = new double[3];
		for (int i = 0; i < 25; i++) {
			PoleAction.stepOrbitKinematics(theta, omega, true, flow, out3);
			theta = out3[0];
			omega = out3[1];
			flow = (float) out3[2];
		}
		assertEquals(PoleAction.MAX_OVERFLOW_SPIN, flow, 1.0e-5f, "Boosted spin must build Over-Flow to MAX_OVERFLOW_SPIN");
		assertTrue(Math.abs(omega) * r > entrySpeedBpt, "Boosted spin must increase tangential orbital speed");
	}

	@Test
	void poleSpinIsBlockedWithoutOrbitalClearanceOrOnHeadOnApproachOrFlatBarWall() {
		double r = PoleAction.ORBIT_RADIUS;
		double speedBpt = 0.35;

		// Blocked orbital clearance -> must reject POLE_SPIN (falling back to POLE_HOLD)
		assertFalse(
			PoleAction.canEnterPoleSpin(false, r, speedBpt * 20.0, r, 0.0, 0.0, speedBpt),
			"Missing orbitalClearance must strictly block POLE_SPIN"
		);

		// Head-on approach (zero angular momentum cross2D == 0) -> must reject POLE_SPIN
		assertFalse(
			PoleAction.canEnterPoleSpin(true, r, speedBpt * 20.0, r, 0.0, -speedBpt, 0.0),
			"Head-on approach with zero angular momentum must not trigger POLE_SPIN"
		);

		// Geometric axial bounds: standalone fence/bar passes; flat east-west iron bar wall is rejected
		assertTrue(PoleProbe.isAxialPoleBounds(0.375, 0.625, 0.375, 0.625), "Standalone fence post is an axial pole");
		assertTrue(PoleProbe.isAxialPoleBounds(0.4375, 0.5625, 0.4375, 0.5625), "Standalone iron/copper bar is an axial pole");
		assertFalse(PoleProbe.isAxialPoleBounds(0.0, 1.0, 0.4375, 0.5625), "Flat east-west iron bar wall must NOT be an axial pole");
		assertFalse(PoleProbe.isAxialPoleBounds(0.375, 1.0, 0.375, 0.625), "Connected fence arm must NOT be an axial pole");
	}

	@Test
	void ceilingGripEnforcesGapClearanceEdgeClampingAndLacheVelocity() {
		// Head gap must be in [0.08, 0.60]
		assertFalse(CeilingGripProbe.isValidHeadGap(66.04, 66.0));
		assertTrue(CeilingGripProbe.isValidHeadGap(66.25, 66.0));
		assertFalse(CeilingGripProbe.isValidHeadGap(66.80, 66.0));

		// Hang clearance must be >= 1.90 blocks
		assertFalse(CeilingGripProbe.isValidHangClearance(1.80));
		assertTrue(CeilingGripProbe.isValidHangClearance(1.90));
		assertTrue(CeilingGripProbe.isValidHangClearance(2.50));

		// Speed scales cleanly from 3.1 b/s (flow=0) to 3.8 b/s (flow=1)
		assertEquals(3.1 / 20.0, CeilingGripAction.computeTraverseSpeedBpt(0.0f), 1.0e-6);
		assertEquals(3.8 / 20.0, CeilingGripAction.computeTraverseSpeedBpt(1.0f), 1.0e-6);

		// Edge clamping stops movement when ceiling grid ends, or slides along valid axis
		double[] step = new double[2];
		CeilingGripAction.resolveTraverseStep(0.15, 0.10, false, false, false, step);
		assertEquals(0.0, step[0], 1.0e-6, "Must stop cleanly at ceiling grid boundary");
		assertEquals(0.0, step[1], 1.0e-6, "Must stop cleanly at ceiling grid boundary");

		CeilingGripAction.resolveTraverseStep(0.15, 0.10, false, true, false, step);
		assertEquals(0.15, step[0], 1.0e-6, "Should slide smoothly along valid X edge");
		assertEquals(0.0, step[1], 1.0e-6);

		// Lache velocity launches forward with upward lift
		double[] lache = new double[3];
		CeilingGripAction.computeLacheVelocity(0.0, 0.0, 1.0, 0.0, 0.5f, lache);
		assertTrue(lache[0] > 0.38, "Lache must propel horizontally along look direction");
		assertTrue(lache[1] > 0.30, "Lache must include light upward pendulum lift");
	}

	@Test
	void ceilingGripRejectsIsolatedVerticalFenceAndOffFootprintPositions() {
		// Standalone oak_fence post at block (10, 58, -20) occupies X=[10.375..10.625], Z=[-19.625..-19.375]
		// 1. Player hanging in empty air beside the fence at (10.10, -19.50): 10.10 + 0.14 = 10.24 < 10.375 -> MUST REJECT
		assertFalse(
			CeilingGripProbe.intersectsHorizontalFootprint(10.10, -19.50, 10, -20, 0.375, 0.625, 0.375, 0.625),
			"Position in empty air beside fence VoxelShape must be rejected"
		);
		// 2. Player directly under the fence center at (10.50, -19.50) intersects horizontal footprint
		assertTrue(
			CeilingGripProbe.intersectsHorizontalFootprint(10.50, -19.50, 10, -20, 0.375, 0.625, 0.375, 0.625),
			"Position directly under VoxelShape footprint intersects"
		);
		// 3. Isolated vertical axial fence post (no horizontal continuity) MUST be rejected as ceiling grip
		assertTrue(
			CeilingGripProbe.isIsolatedVerticalPole(true, false),
			"Isolated vertical oak_fence column without horizontal monkey-bar continuity must be rejected"
		);
		// 4. Connected horizontal monkey-bar / fence span with horizontal continuity IS allowed
		assertFalse(
			CeilingGripProbe.isIsolatedVerticalPole(true, true),
			"Block with horizontal ceiling-grip continuity must not be rejected as isolated pole"
		);
		assertFalse(
			CeilingGripProbe.isIsolatedVerticalPole(false, false),
			"Non-axial connected bar/fence shape is not an isolated vertical pole"
		);
	}

	@Test
	void poleProbeRejectsLowGroundedFenceAndAllowsTallPole() {
		// Single 1.5-block fence on ground while player is grounded/coyote -> MUST reject so Vault/Step runs
		assertFalse(
			PoleProbe.isTallEnoughPole(1.5, false),
			"Isolated low 1.5-block fence must NOT trigger POLE_HOLD when grounded/coyote"
		);
		assertFalse(
			PoleProbe.isTallEnoughPole(1.0, false),
			"1-block low post must NOT trigger POLE_HOLD when grounded/coyote"
		);
		// Tall >= 2.0-block pole -> MUST allow even when grounded (for POLE_SPIN / climb)
		assertTrue(
			PoleProbe.isTallEnoughPole(2.0, false),
			"2.0-block tall pole must be eligible when grounded"
		);
		assertTrue(
			PoleProbe.isTallEnoughPole(3.5, false),
			"3.5-block tall pole must be eligible when grounded"
		);
		// Truly airborne player above ground can grab shorter mid-air axial pole (> 0.75)
		assertTrue(
			PoleProbe.isTallEnoughPole(1.5, true),
			"Airborne player above ground may grab aerial pole"
		);
	}

	@Test
	void poleAndCeilingExitsApplyCrossCooldownsAndRequireSpaceRelease() {
		BarPoleState bar = new BarPoleState();

		// Exiting POLE_HOLD / POLE_SPIN must block BOTH pole AND ceiling re-grab and arm Space release
		PoleAction.applyExitCooldowns(bar);
		assertTrue(bar.poleCooldownTicks >= 6, "Pole exit must apply poleCooldownTicks >= 6");
		assertTrue(bar.ceilingCooldownTicks >= 6, "Pole exit must apply cross ceilingCooldownTicks >= 6");
		assertTrue(bar.requireSpaceRelease, "Pole exit must require Space release before re-grab");

		// Exiting CEILING_GRIP (Lache / release) must block BOTH ceiling AND pole re-grab and arm Space release
		bar.reset();
		CeilingGripAction.applyExitCooldowns(bar);
		assertTrue(bar.ceilingCooldownTicks >= 6, "Ceiling exit must apply ceilingCooldownTicks >= 6");
		assertTrue(bar.poleCooldownTicks >= 5, "Ceiling exit must apply cross poleCooldownTicks >= 5");
		assertTrue(bar.requireSpaceRelease, "Ceiling exit must require Space release before re-grab");
	}
}
