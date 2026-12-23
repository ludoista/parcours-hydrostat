package dev.ludoista.parcours.state;

import dev.ludoista.parcours.physics.ground.SlopeProbe;
import dev.ludoista.parcours.physics.ledge.LedgeTraverseProbe;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParkourStateResetTest {
	@Test
	void resetRestoresVaultSubStateToBaseline() {
		ParkourState state = new ParkourState();
		VaultState v = state.vault;
		v.activeVaultType = VaultType.KONG;
		v.lastVaultType = VaultType.SPEED;
		v.airborneFromVault = true;
		v.vaultAirTicks = 7;
		v.stepHeightTicks = 4;
		v.tempStepHeight = 1.6f;
		v.suppressJumpTicks = 3;
		v.vaultActiveTicks = 6;
		v.vaultCooldownTicks = 5;
		v.vaultStepConsumed = true;
		v.handSide = -1;
		v.nextHandSide = -1;
		v.anchorX = 1.5;
		v.anchorY = 2.5;
		v.anchorZ = 3.5;
		v.obstacleTopY = 4.0;
		v.passThrough = true;
		v.faceNormalX = 0.7f;
		v.faceNormalZ = -0.7f;
		v.kongPushPending = true;
		v.vaultEffortEligible = true;
		v.vaultEffortApplied = true;
		v.vaultJumpHoldTicks = 4;
		v.kongObstacleDepth = 2.0f;
		v.kongDirX = 0.6f;
		v.kongDirZ = 0.8f;
		v.kongLaunchFlow = 0.9f;

		state.reset();

		assertEquals(VaultType.NONE, v.activeVaultType);
		assertEquals(VaultType.NONE, v.lastVaultType);
		assertFalse(v.airborneFromVault);
		assertEquals(0, v.vaultAirTicks);
		assertEquals(0, v.stepHeightTicks);
		assertEquals(0.0f, v.tempStepHeight);
		assertEquals(0, v.suppressJumpTicks);
		assertEquals(0, v.vaultActiveTicks);
		assertEquals(0, v.vaultCooldownTicks);
		assertFalse(v.vaultStepConsumed);
		assertEquals(1, v.handSide);
		assertEquals(1, v.nextHandSide);
		assertEquals(0.0, v.anchorX);
		assertEquals(0.0, v.anchorY);
		assertEquals(0.0, v.anchorZ);
		assertEquals(0.0, v.obstacleTopY);
		assertFalse(v.passThrough);
		assertEquals(0.0f, v.faceNormalX);
		assertEquals(0.0f, v.faceNormalZ);
		assertFalse(v.kongPushPending);
		assertFalse(v.vaultEffortEligible);
		assertFalse(v.vaultEffortApplied);
		assertEquals(0, v.vaultJumpHoldTicks);
		assertEquals(0.0f, v.kongObstacleDepth);
		assertEquals(0.0f, v.kongDirX);
		assertEquals(0.0f, v.kongDirZ);
		assertEquals(0.0f, v.kongLaunchFlow);
	}

	@Test
	void resetRestoresCatHangAndAllCornerTurnFields() {
		ParkourState state = new ParkourState();
		CatHangState c = state.cat;
		c.state = CatState.HANGING;
		c.cooldownTicks = 8;
		c.climbTicks = 5;
		c.requireSpaceRelease = true;
		c.requireBackwardRelease = true;
		c.sneakDropArmedTicks = 3;
		c.sneakDropWindowTicks = 6;
		c.climbForwardIntent = true;
		c.ledgeAnchorX = 1.0;
		c.ledgeAnchorY = 2.0;
		c.ledgeAnchorZ = 3.0;
		c.ledgeTopY = 2.5;
		c.hangX = 1.1;
		c.hangY = 0.9;
		c.hangZ = 3.4;
		c.wallNormalX = 0.0f;
		c.wallNormalZ = 1.0f;
		c.impactIntensity = 0.85f;
		c.elasticDropOffset = 0.2f;
		c.elasticTicks = 4;
		c.standingClearance = true;
		c.traverseInput = 1.0f;
		c.traverseSpeed = 2.4f;
		c.traverseDistance = 5.5f;
		c.lastSoundDistance = 4.2f;
		c.traverseSoundAlt = true;
		c.lastSentTraverseInput = 1.0f;
		c.lastSyncedTraverseSpeed = 2.4f;
		c.traverseSyncTicks = 3;
		c.ignoreWallTicks = 6;
		c.ignoreWallNormalX = -1.0f;
		c.ignoreWallNormalZ = 0.0f;
		c.ignoreBlockX = 12;
		c.ignoreBlockZ = -4;

		CornerTurnState ct = c.corner;
		ct.turning = true;
		ct.ticks = 3;
		ct.totalTicks = 5;
		ct.startHangX = 1.0;
		ct.startHangY = 2.0;
		ct.startHangZ = 3.0;
		ct.midHangX = 4.0;
		ct.midHangY = 5.0;
		ct.midHangZ = 6.0;
		ct.endHangX = 7.0;
		ct.endHangY = 8.0;
		ct.endHangZ = 9.0;
		ct.startAnchorX = 10.0;
		ct.startAnchorY = 11.0;
		ct.startAnchorZ = 12.0;
		ct.endAnchorX = 13.0;
		ct.endAnchorY = 14.0;
		ct.endAnchorZ = 15.0;
		ct.startNormalX = 0.0f;
		ct.startNormalZ = 1.0f;
		ct.endNormalX = 1.0f;
		ct.endNormalZ = 0.0f;
		ct.dirSign = -1.0f;

		state.reset();

		assertEquals(CatState.NONE, c.state);
		assertEquals(0, c.cooldownTicks);
		assertEquals(0, c.climbTicks);
		assertFalse(c.requireSpaceRelease);
		assertFalse(c.requireBackwardRelease);
		assertEquals(0, c.sneakDropArmedTicks);
		assertEquals(0, c.sneakDropWindowTicks);
		assertFalse(c.climbForwardIntent);
		assertEquals(0.0, c.ledgeAnchorX);
		assertEquals(0.0, c.ledgeAnchorY);
		assertEquals(0.0, c.ledgeAnchorZ);
		assertEquals(0.0, c.ledgeTopY);
		assertEquals(0.0, c.hangX);
		assertEquals(0.0, c.hangY);
		assertEquals(0.0, c.hangZ);
		assertEquals(0.0f, c.wallNormalX);
		assertEquals(0.0f, c.wallNormalZ);
		assertEquals(0.0f, c.impactIntensity);
		assertEquals(0.0f, c.elasticDropOffset);
		assertEquals(0, c.elasticTicks);
		assertFalse(c.standingClearance);
		assertEquals(0.0f, c.traverseInput);
		assertEquals(0.0f, c.traverseSpeed);
		assertEquals(0.0f, c.traverseDistance);
		assertEquals(0.0f, c.lastSoundDistance);
		assertFalse(c.traverseSoundAlt);
		assertEquals(0.0f, c.lastSentTraverseInput);
		assertEquals(0.0f, c.lastSyncedTraverseSpeed);
		assertEquals(0, c.traverseSyncTicks);
		assertEquals(0, c.ignoreWallTicks);
		assertEquals(0.0f, c.ignoreWallNormalX);
		assertEquals(0.0f, c.ignoreWallNormalZ);
		assertEquals(0, c.ignoreBlockX);
		assertEquals(0, c.ignoreBlockZ);

		assertFalse(ct.turning);
		assertEquals(0, ct.ticks);
		assertEquals(0, ct.totalTicks);
		assertEquals(0.0, ct.startHangX);
		assertEquals(0.0, ct.startHangY);
		assertEquals(0.0, ct.startHangZ);
		assertEquals(0.0, ct.midHangX);
		assertEquals(0.0, ct.midHangY);
		assertEquals(0.0, ct.midHangZ);
		assertEquals(0.0, ct.endHangX);
		assertEquals(0.0, ct.endHangY);
		assertEquals(0.0, ct.endHangZ);
		assertEquals(0.0, ct.startAnchorX);
		assertEquals(0.0, ct.startAnchorY);
		assertEquals(0.0, ct.startAnchorZ);
		assertEquals(0.0, ct.endAnchorX);
		assertEquals(0.0, ct.endAnchorY);
		assertEquals(0.0, ct.endAnchorZ);
		assertEquals(0.0f, ct.startNormalX);
		assertEquals(0.0f, ct.startNormalZ);
		assertEquals(0.0f, ct.endNormalX);
		assertEquals(0.0f, ct.endNormalZ);
		assertEquals(0.0f, ct.dirSign);
	}

	@Test
	void resetRestoresWallKickOtherSubStatesTopLevelFieldsAndAllProbeResults() {
		ParkourState state = new ParkourState();

		// WallKick sub-state
		state.wallKick.count = 2;
		state.wallKick.cooldownTicks = 4;
		state.wallKick.lastNormalX = 1.0f;
		state.wallKick.lastNormalZ = -1.0f;
		state.wallKick.legSide = -1;
		state.wallKick.contactX = 5.0;
		state.wallKick.contactY = 6.0;
		state.wallKick.contactZ = 7.0;
		state.wallKick.eventPending = true;

		// Top-level & other sub-states
		state.flow = 0.8f;
		state.currentHorizontalSpeed = 7.2f;
		state.posture = Posture.COMPACT;
		state.activeMode = ParkourMode.SLIDE;
		state.wasOnGround = false;
		state.preMoveY = 64.5;
		state.slide.active = true;
		state.rollUnder.rollActive = true;
		state.bar.poleHoldActive = true;
		state.wallRun.active = true;
		state.dive.active = true;
		state.scratchVel3[0] = 1.0;
		state.scratchVel3[1] = 2.0;
		state.scratchVel3[2] = 3.0;
		state.scratchSteer2[0] = 0.5f;
		state.scratchSteer2[1] = -0.5f;

		// Dirty all 10 pre-allocated probe results
		state.probeResult.found = true;
		state.probeResult.vaultType = VaultType.KONG;
		state.ledgeProbeResult.found = true;
		state.ledgeProbeResult.cornerResult.cornerType = LedgeTraverseProbe.CORNER_OUTER;
		state.wallProbeResult.found = true;
		state.slopeProbeResult.kind = SlopeProbe.Kind.DOWNHILL_SLOPE;
		state.slopeProbeResult.dropY = 0.5;
		state.underProbeResult.found = true;
		state.impactProbeResult.targetCount = 2;
		state.impactProbeResult.isGlass = true;
		state.poleProbeResult.found = true;
		state.ceilingProbeResult.found = true;
		state.wallRunProbeResult.found = true;
		state.diveProbeResult.found = true;

		state.reset();

		// Verify WallKick
		assertEquals(0, state.wallKick.count);
		assertEquals(0, state.wallKick.cooldownTicks);
		assertEquals(0.0f, state.wallKick.lastNormalX);
		assertEquals(0.0f, state.wallKick.lastNormalZ);
		assertEquals(1, state.wallKick.legSide);
		assertEquals(0.0, state.wallKick.contactX);
		assertEquals(0.0, state.wallKick.contactY);
		assertEquals(0.0, state.wallKick.contactZ);
		assertFalse(state.wallKick.eventPending);

		// Verify top-level & delegated sub-states
		assertEquals(0.0f, state.flow);
		assertEquals(0.0f, state.currentHorizontalSpeed);
		assertEquals(Posture.STANDING, state.posture);
		assertEquals(ParkourMode.NONE, state.activeMode);
		assertTrue(state.wasOnGround);
		assertEquals(0.0, state.preMoveY);
		assertFalse(state.slide.active);
		assertFalse(state.rollUnder.rollActive);
		assertFalse(state.bar.poleHoldActive);
		assertFalse(state.wallRun.active);
		assertFalse(state.dive.active);
		assertEquals(0.0, state.scratchVel3[0]);
		assertEquals(0.0, state.scratchVel3[1]);
		assertEquals(0.0, state.scratchVel3[2]);
		assertEquals(0.0f, state.scratchSteer2[0]);
		assertEquals(0.0f, state.scratchSteer2[1]);

		// Verify all 10 probe results cleared
		assertFalse(state.probeResult.found);
		assertEquals(VaultType.NONE, state.probeResult.vaultType);
		assertFalse(state.ledgeProbeResult.found);
		assertEquals(LedgeTraverseProbe.CORNER_NONE, state.ledgeProbeResult.cornerResult.cornerType);
		assertFalse(state.wallProbeResult.found);
		assertEquals(SlopeProbe.Kind.FLAT, state.slopeProbeResult.kind);
		assertEquals(0.0, state.slopeProbeResult.dropY);
		assertFalse(state.underProbeResult.found);
		assertEquals(0, state.impactProbeResult.targetCount);
		assertFalse(state.impactProbeResult.isGlass);
		assertFalse(state.poleProbeResult.found);
		assertFalse(state.ceilingProbeResult.found);
		assertFalse(state.wallRunProbeResult.found);
		assertFalse(state.diveProbeResult.found);
	}
}
