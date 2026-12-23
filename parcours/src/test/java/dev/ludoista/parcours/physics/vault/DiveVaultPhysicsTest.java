package dev.ludoista.parcours.physics.vault;

import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.Posture;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.physics.ground.RollAction;

class DiveVaultPhysicsTest {
	/**
	 * Minimal synthetic voxel grid for deterministic 3D Dive-Vault probing without Minecraft bootstrap.
	 */
	private static final class SyntheticSampler implements DiveVaultProbe.ColumnSampler {
		private final boolean[][][] solid; // [x][y][z]

		SyntheticSampler(int sizeX, int sizeY, int sizeZ) {
			this.solid = new boolean[sizeX][sizeY][sizeZ];
		}

		void setBlock(int x, int y, int z, boolean isSolid) {
			if (x >= 0 && x < this.solid.length && y >= 0 && y < this.solid[0].length && z >= 0 && z < this.solid[0][0].length) {
				this.solid[x][y][z] = isSolid;
			}
		}

		private boolean isSolidCell(int x, int y, int z) {
			if (x < 0 || x >= this.solid.length || y < 0 || y >= this.solid[0].length || z < 0 || z >= this.solid[0][0].length) {
				return false;
			}
			return this.solid[x][y][z];
		}

		@Override
		public double findSillTopY(double wx, double wz, double minY, double maxY) {
			int bx = (int) Math.floor(wx), bz = (int) Math.floor(wz);
			int minBy = (int) Math.floor(minY) - 1, maxBy = (int) Math.floor(maxY);
			for (int by = maxBy; by >= minBy; by--) {
				if (isSolidCell(bx, by, bz)) {
					double worldTop = by + 1.0;
					if (worldTop > maxY + 0.05) continue;
					if (worldTop < minY - 0.05) return Double.NaN;
					if (!isSolidCell(bx, by + 1, bz)) return worldTop;
				}
			}
			return Double.NaN;
		}

		@Override
		public double findLintelBottomY(double wx, double wz, double minY, double maxY) {
			int bx = (int) Math.floor(wx), bz = (int) Math.floor(wz);
			int minBy = (int) Math.floor(minY), maxBy = (int) Math.floor(maxY);
			for (int by = minBy; by <= maxBy; by++) {
				if (isSolidCell(bx, by, bz) && !isSolidCell(bx, by - 1, bz)) {
					double worldMin = by;
					if (worldMin >= minY - 1.0e-4 && worldMin <= maxY + 1.0e-4) return worldMin;
				}
			}
			return Double.NaN;
		}

		@Override
		public boolean isBandClear(double wx, double wz, double minY, double maxY) {
			int bx = (int) Math.floor(wx), bz = (int) Math.floor(wz);
			int minBy = (int) Math.floor(minY) - 1, maxBy = (int) Math.floor(maxY);
			for (int by = minBy; by <= maxBy; by++) {
				if (isSolidCell(bx, by, bz)) {
					double worldMin = by, worldMax = by + 1.0;
					if (worldMax > minY && worldMin < maxY) return false;
				}
			}
			return true;
		}

		@Override
		public boolean isSolidSurfaceAt(double wx, double wz, double minY, double expectedTopY) {
			double top = findSillTopY(wx, wz, minY, expectedTopY + 0.20);
			return !Double.isNaN(top) && top >= expectedTopY - 0.35;
		}
	}

	@Test
	void detectsConfinedOneBlockWindowAndRejectsOpenWallClosedWallOrCaveCeiling() {
		// 1. Confined 1-block window at z=2: [Block Y=0, Air Y=1, Block Y=2] across x=1..3
		SyntheticSampler windowWorld = new SyntheticSampler(5, 5, 6);
		for (int x = 1; x <= 3; x++) {
			windowWorld.setBlock(x, 0, 2, true);
			windowWorld.setBlock(x, 1, 2, false);
			windowWorld.setBlock(x, 2, 2, true);
		}
		DiveVaultProbe.Result res = new DiveVaultProbe.Result();
		assertTrue(DiveVaultProbe.probe(windowWorld, 2.5, 0.0, 1.2, 0.0, 1.0, res),
			"Must detect confined [Block Y=0, Air Y=1, Block Y=2] window");
		assertTrue(res.isConfinedWindow);
		assertEquals(1.0, res.sillTopY, 1.0e-4);
		assertEquals(2.0, res.lintelBottomY, 1.0e-4);
		assertEquals(1.0, res.windowHeight, 1.0e-4);
		assertTrue(res.approachDot > 0.95, "Frontal approach must have approachDot near 1.0");

		// 2. Open wall at z=2 without lintel -> MUST return false so VaultAction runs STEP/SPEED/LAZY/KONG
		SyntheticSampler openWall = new SyntheticSampler(5, 5, 6);
		for (int x = 1; x <= 3; x++) {
			openWall.setBlock(x, 0, 2, true);
		}
		assertFalse(DiveVaultProbe.probe(openWall, 2.5, 0.0, 1.2, 0.0, 1.0, res),
			"Open wall without lintel must NOT trigger Dive-Vault");
		assertFalse(res.isConfinedWindow);

		// 3. Closed solid wall at z=2 -> MUST return false
		SyntheticSampler closedWall = new SyntheticSampler(5, 5, 6);
		for (int x = 1; x <= 3; x++) {
			closedWall.setBlock(x, 0, 2, true);
			closedWall.setBlock(x, 1, 2, true);
			closedWall.setBlock(x, 2, 2, true);
		}
		assertFalse(DiveVaultProbe.probe(closedWall, 2.5, 0.0, 1.2, 0.0, 1.0, res),
			"Closed solid wall must return false");

		// 4. 2-block deep [Block Y=0, Air Y=1, Block Y=2] tunnel window (z=2..3) -> MUST detect!
		SyntheticSampler twoBlockWindow = new SyntheticSampler(5, 5, 7);
		for (int x = 1; x <= 3; x++) {
			for (int z = 2; z <= 3; z++) {
				twoBlockWindow.setBlock(x, 0, z, true);
				twoBlockWindow.setBlock(x, 1, z, false);
				twoBlockWindow.setBlock(x, 2, z, true);
			}
		}
		assertTrue(DiveVaultProbe.probe(twoBlockWindow, 2.5, 0.0, 1.2, 0.0, 1.0, res),
			"Must detect 2-block deep confined [Block, Air, Block] window");
		assertTrue(res.isConfinedWindow);

		// 5. Already crouched inside a 1-block crawlspace (feetY=1.0, lintel=2.0 -> headroom 1.0 < 1.45) -> MUST return false
		assertFalse(DiveVaultProbe.probe(twoBlockWindow, 2.5, 1.0, 1.2, 0.0, 1.0, res),
			"Already inside a 1-block crawlspace must return false");
	}

	@Test
	void classifiesPrecisionDiveVsContainedCrouchStepForObliqueOrSlowEntries() {
		// Fast, high-flow, frontal approach -> PRECISION_DIVE
		assertEquals(
			DiveVaultAction.AttemptOutcome.PRECISION_DIVE,
			DiveVaultAction.classifyConfinedWindowAttempt(true, true, 6.4f, 0.45f, 0.92),
			"Fast, aligned, high-flow sprinting entry must classify as PRECISION_DIVE"
		);

		// Oblique entry (approachDot = 0.55 < 0.78) -> CONTAINED_CROUCH_STEP (prevents head-bonk KONG)
		assertEquals(
			DiveVaultAction.AttemptOutcome.CONTAINED_CROUCH_STEP,
			DiveVaultAction.classifyConfinedWindowAttempt(true, true, 6.4f, 0.45f, 0.55),
			"Oblique entry into 1-block window must downgrade safely to CONTAINED_CROUCH_STEP"
		);

		// Slow entry (speed = 4.2 < 5.2) -> CONTAINED_CROUCH_STEP
		assertEquals(
			DiveVaultAction.AttemptOutcome.CONTAINED_CROUCH_STEP,
			DiveVaultAction.classifyConfinedWindowAttempt(true, true, 4.2f, 0.45f, 0.95),
			"Slow entry into 1-block window must downgrade safely to CONTAINED_CROUCH_STEP"
		);

		// Low flow (flow = 0.10 < 0.25) -> CONTAINED_CROUCH_STEP
		assertEquals(
			DiveVaultAction.AttemptOutcome.CONTAINED_CROUCH_STEP,
			DiveVaultAction.classifyConfinedWindowAttempt(true, true, 6.0f, 0.10f, 0.95),
			"Low-flow entry into 1-block window must downgrade safely to CONTAINED_CROUCH_STEP"
		);
	}

	@Test
	void diveFunnelKeepsCompactHitboxStrictlyBelowLintelAcrossTraversal() {
		double sillTopY = 1.0;
		double lintelBottomY = 2.0;
		double barEndDist = 1.80;
		double feetY = 0.0;
		double vy = 0.0;

		for (int tick = 0; tick < 8; tick++) {
			double progress = tick * 0.34;
			boolean openAirBelow = progress > barEndDist;
			vy = DiveVaultAction.computeDiveFunnelVy(
				feetY, vy, sillTopY, lintelBottomY, progress, barEndDist, tick, openAirBelow
			);
			feetY += vy;
			if (progress < barEndDist + 0.15) {
				assertTrue(feetY + 0.85 < lintelBottomY,
					"Compact hitbox top (" + (feetY + 0.85) + ") must stay strictly below lintel (" + lintelBottomY + ") at tick " + tick);
			}
		}
		assertTrue(feetY >= sillTopY - 0.10, "Funnel must lift feet over the sill cleanly");
	}

	@Test
	void diveCommittedUnlocksShallowDiveRollWhileNormalRollStillRequiresFullDrop() {
		// Shallow 1.0-block drop with Shift armed:
		// 1. Normal roll (diveCommitted = false) MUST reject (< 2.8 blocks)
		assertFalse(RollAction.canTriggerRoll(true, false, false, false, false, 1.0, 0.34, true, false),
			"Normal roll must still reject 1.0-block drop");
		assertFalse(RollAction.canTriggerRoll(true, false, false, false, false, 1.0, 0.34, true),
			"Legacy 8-arg canTriggerRoll must still reject 1.0-block drop");

		// 2. Committed Dive-Vault (diveCommitted = true) MUST auto-roll on shallow 1.0-block drop even without Shift when holding forward
		assertTrue(RollAction.canTriggerRoll(false, false, false, false, false, 1.0, 0.34, true, true),
			"Committed Dive-Vault must auto-trigger Dive Roll on 1.0-block drop when holding forward");
		assertTrue(RollAction.canTriggerRoll(true, false, false, false, false, 0.70, 0.34, true, true),
			"Committed Dive-Vault must unlock Dive Roll at 0.70-block threshold");
		assertFalse(RollAction.canTriggerRoll(false, false, false, false, false, 1.0, 0.34, false, true),
			"Releasing W without Shift after Dive-Vault does not auto-roll (falls through to Pitch-Debt Stumble)");

		// 3. Flat tunnel (drop < 0.70) must NOT trigger Dive Roll
		assertFalse(RollAction.canTriggerRoll(true, false, false, false, false, 0.30, 0.34, true, true),
			"Flat 1-block tunnel exit (< 0.70 drop) must not trigger Dive Roll");
	}

	@Test
	void pitchDebtStumbleAppliesDeterministicSpeedAndFlowPenalty() {
		double landingSpeed = 0.36;
		double penalizedSpeed = DiveVaultAction.computeStumbleSpeedBpt(landingSpeed);
		assertEquals(landingSpeed * 0.58, penalizedSpeed, 1.0e-5,
			"Pitch-Debt Stumble must scale horizontal landing speed by 0.58");

		float flow = 0.80f;
		float penalizedFlow = DiveVaultAction.computeStumbleFlow(flow);
		assertEquals(0.80f * 0.55f - 0.12f, penalizedFlow, 1.0e-5f,
			"Pitch-Debt Stumble must reduce flow deterministically (flow * 0.55 - 0.12)");
		assertEquals(0.0f, DiveVaultAction.computeStumbleFlow(0.10f), 1.0e-5f,
			"Stumble flow must never drop below 0.0");
	}

	@Test
	void flowMotorEnforcesHeadroomHysteresisAndKeepsCompactWithoutDrySwimming() {
		// Standing height is 1.80; hysteresis >= 0.15 requires >= 1.96 blocks of headroom
		assertFalse(FlowMotor.hasStandUpHeadroom(1.85),
			"hd=0.05 (1.85 total headroom) must NOT allow snapping to Posture.STANDING");
		assertFalse(FlowMotor.hasStandUpHeadroom(1.00),
			"1-block tunnel (1.00 headroom) must stay in Posture.COMPACT");
		assertTrue(FlowMotor.hasStandUpHeadroom(2.00),
			"Standard 2-block hallway (2.00 headroom) must allow standing up");

		// Stand-up AABB check box must extend vertically by STAND_UP_HEADROOM_HYSTERESIS (>= 0.15)
		AABB checkBox = FlowMotor.buildStandUpCheckBox(new Vec3(0.0, 56.146, 0.0));
		assertTrue(checkBox.maxY > 58.0,
			"At y=56.146 under ceiling y=58.00 (hd=0.054), stand-up check box must intersect ceiling");

		// Permanence in COMPACT when !canStandUp and not bypassed; never allow dry-land Pose.SWIMMING
		assertTrue(FlowMotor.shouldRemainCompact(false, false),
			"Must remain in Posture.COMPACT when headroom is insufficient");
		assertFalse(FlowMotor.shouldRemainCompact(true, false),
			"May restore Posture.STANDING once sufficient headroom exists");
		assertFalse(FlowMotor.shouldAllowDrySwimmingPose(false, false),
			"Pose.SWIMMING must never be allowed on dry land");
		assertTrue(FlowMotor.shouldAllowDrySwimmingPose(true, false),
			"Pose.SWIMMING remains valid in water");
	}

	@Test
	void obliqueCornerGrazeNudgesTowardApertureCenterAndExtendsUntilPastExitEdge() {
		// Player approaching along +Z (dir=(0, 1)) through window centered at anchorX=2.5,
		// grazing right corner at px=2.22 (offset +0.28 toward center) while horizontalCollision=true
		double[] nudge = new double[2];
		DiveVaultAction.computeCornerNudge(2.22, 1.80, 2.50, 2.10, 0.0, 1.0, true, 0.60, 1.50, nudge);
		assertTrue(nudge[0] > 0.05, "Corner collision must nudge player laterally toward open aperture center (+X), got " + nudge[0]);
		assertEquals(0.0, nudge[1], 1.0e-6, "Lateral nudge must be strictly perpendicular to travel direction");

		// Past exit edge (progressDist >= barEndDist + 0.15) -> zero nudge
		DiveVaultAction.computeCornerNudge(2.22, 3.80, 2.50, 2.10, 0.0, 1.0, true, 1.75, 1.50, nudge);
		assertEquals(0.0, nudge[0], 1.0e-6, "No corner nudge after exiting aperture");

		// Must NOT finish UNDERBAR / DIVE_VAULT prematurely while still inside the window (progressDist < barEndDist)
		assertFalse(DiveVaultAction.shouldFinishTraversal(8, 8, 12, 1.10, 1.50),
			"Must not end traversal at tick 8 while still overlapping window (progress=1.10 < end=1.50)");
		assertTrue(DiveVaultAction.shouldFinishTraversal(8, 8, 12, 1.60, 1.50),
			"Must finish cleanly once past exit edge");
		assertTrue(DiveVaultAction.shouldFinishTraversal(12, 8, 12, 1.10, 1.50),
			"Safety cap maxDurationTicks must always terminate traversal");
	}

	@Test
	void serverMoveValidationRelaxesDuringDiveVaultAndCompactPosture() {
		ParkourState state = new ParkourState();
		assertFalse(FlowMotor.isMoveValidationRelaxed(state),
			"Idle standing player must not relax server move validation");

		state.dive.active = true;
		assertTrue(FlowMotor.isMoveValidationRelaxed(state),
			"Active DIVE_VAULT must relax server move validation to prevent corner rubberbanding");

		state.dive.active = false;
		state.posture = Posture.COMPACT;
		assertTrue(FlowMotor.isMoveValidationRelaxed(state),
			"Posture.COMPACT must relax server move validation during tight aperture/sill transitions");
	}
}
