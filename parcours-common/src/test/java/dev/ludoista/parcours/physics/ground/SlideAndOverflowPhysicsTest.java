package dev.ludoista.parcours.physics.ground;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import dev.ludoista.parcours.physics.FlowMotor;

class SlideAndOverflowPhysicsTest {
	@Test
	void overflowGainAndElasticDecayReturnSmoothlyToOne() {
		assertEquals(1.40f, FlowMotor.MAX_OVERFLOW, 1.0e-5f);
		float multAtOne = FlowMotor.computeSpeedMultiplier(1.0f);
		float multAtOverflow = FlowMotor.computeSpeedMultiplier(FlowMotor.MAX_OVERFLOW);
		assertTrue(multAtOverflow > multAtOne, "Over-Flow must produce higher speed multiplier than flow=1.0");
		assertEquals(multAtOverflow, FlowMotor.computeSpeedMultiplier(2.0f), 1.0e-5f, "Multiplier must clamp at MAX_OVERFLOW");

		// While actively on downhill slope, Over-Flow does not decay
		assertEquals(1.40f, FlowMotor.stepOverflowDecay(1.40f, true), 1.0e-5f);

		// Off downhill slope, Over-Flow decays elastically (never hard-clamping straight to 1.0)
		float flow = FlowMotor.MAX_OVERFLOW;
		int ticks = 0;
		while (flow > 1.0f + 1.0e-5f && ticks < 100) {
			float prev = flow;
			flow = FlowMotor.stepOverflowDecay(flow, false);
			assertTrue(flow < prev, "Over-Flow must decay strictly each tick off slope");
			assertTrue(flow >= 1.0f, "Over-Flow elastic decay must floor at 1.0");
			ticks++;
		}
		assertEquals(1.0f, flow, 1.0e-5f);
		assertTrue(ticks >= 30 && ticks <= 40, "Elastic decay 1.40 -> 1.0 at 0.012/tick should take ~34 ticks, got " + ticks);
	}

	@Test
	void slideEntryGateRequiresHighGroundSpeed() {
		assertTrue(SlideAction.shouldEnterSlide(true, false, false, false, 0, 5.5f));
		assertFalse(SlideAction.shouldEnterSlide(true, false, false, false, 0, 4.8f));
		assertFalse(SlideAction.shouldEnterSlide(false, false, false, false, 0, 7.0f));
		assertFalse(SlideAction.shouldEnterSlide(true, true, false, false, 0, 7.0f));
		assertFalse(SlideAction.shouldEnterSlide(true, false, true, false, 0, 7.0f));
		assertFalse(SlideAction.shouldEnterSlide(true, false, false, true, 0, 7.0f));
		assertFalse(SlideAction.shouldEnterSlide(true, false, false, false, 2, 7.0f));
	}

	@Test
	void flatDecelerationVsDownhillSlopeAccelerationVsSurfaceFriction() {
		// Standard flat ground (friction 0.6): Mirror's Edge slide from ~7.4 b/s lasts ~15-19 ticks
		float speedBpt = 0.37f; // 7.4 b/s
		int flatTicks = 0;
		while (speedBpt * 20.0f >= SlideAction.MIN_SLIDE_SPEED_BPS && flatTicks < 60) {
			float prev = speedBpt;
			speedBpt = SlideAction.computeSlideStepVelocity(speedBpt, 0.6f, 1.0f, 0.0, 0.35, false);
			assertTrue(speedBpt < prev, "Flat slide must decelerate each tick");
			flatTicks++;
		}
		assertTrue(flatTicks >= 15 && flatTicks <= 19, "Flat slide from 7.4 b/s should last 15-19 ticks, got " + flatTicks);

		// Blue ice (friction 0.989): minimal drag compared to standard ground
		float iceAfter1 = SlideAction.computeSlideStepVelocity(0.35f, 0.989f, 1.0f, 0.0, 0.35, false);
		float stoneAfter1 = SlideAction.computeSlideStepVelocity(0.35f, 0.6f, 1.0f, 0.0, 0.35, false);
		float honeyAfter1 = SlideAction.computeSlideStepVelocity(0.35f, 0.6f, 0.4f, 0.0, 0.35, false);
		assertTrue(iceAfter1 > stoneAfter1, "Ice must retain more slide velocity than stone");
		assertTrue(honeyAfter1 < stoneAfter1, "Honey / Soul Sand must brake harder than stone");

		// Continuous downhill slope (0.50 block stair step): gravitational acceleration overcomes friction
		float downhillNext = SlideAction.computeSlideStepVelocity(0.35f, 0.6f, 1.0f, 0.50, 0.35, false);
		assertTrue(downhillNext > 0.35f, "Downhill slope <= 0.75 must accelerate slide speed");
		assertTrue(SlideAction.computeSlopeAcceleration(0.50, 0.35) > 0.0f);
		assertEquals(0.0f, SlideAction.computeSlopeAcceleration(1.00, 0.35), 1.0e-5f, "Drop-off > 0.75 must not add slope accel");
	}

	@Test
	void slopeProbeClassifiesContinuousSlopesStepsWallsAndDropOffs() {
		assertEquals(SlopeProbe.Kind.FLAT, SlopeProbe.classifyDeltaY(10.0, 10.0));
		assertEquals(SlopeProbe.Kind.DOWNHILL_SLOPE, SlopeProbe.classifyDeltaY(10.0, 9.50));
		assertEquals(SlopeProbe.Kind.DOWNHILL_SLOPE, SlopeProbe.classifyDeltaY(10.0, 9.25));
		assertEquals(SlopeProbe.Kind.DROP_OFF, SlopeProbe.classifyDeltaY(10.0, 9.00));
		assertEquals(SlopeProbe.Kind.DROP_OFF, SlopeProbe.classifyDeltaY(10.0, Double.NaN));
		assertEquals(SlopeProbe.Kind.UPHILL_STEP, SlopeProbe.classifyDeltaY(10.0, 10.50));
		assertEquals(SlopeProbe.Kind.WALL_BLOCK, SlopeProbe.classifyDeltaY(10.0, 11.00));
	}

	@Test
	void footprintScannerPreventsPrematureEdgeSnapAndSupportsFast45DegStairs() {
		// 1. Rear of 0.6-wide AABB still overlapping upper block [z=0..1, y=10] while center is at z=1.05:
		//    maxSupportY must stay at 10.0 (FLAT), NEVER snapping early into y=9.5!
		SlopeProbe.BoxScanner sc = new SlopeProbe.BoxScanner();
		sc.beginSupport(0.5, 1.05, 8.75, 10.04);
		sc.curBx = 0;
		sc.curBy = 9;
		sc.curBz = 0;
		sc.consume(0.0, 0.0, 0.0, 1.0, 1.0, 1.0); // upper block top y=10.0
		sc.curBz = 1;
		sc.consume(0.0, 0.0, 0.0, 1.0, 0.5, 1.0); // lower step top y=9.5
		assertEquals(10.0, sc.maxSupportY, 1.0e-5, "Footprint still overlapping upper block must keep support at 10.0");
		assertEquals(SlopeProbe.Kind.FLAT, SlopeProbe.classifyFootprintStep(10.0, 10.0, sc.maxSupportY));

		// Once rear edge clears z=1.0 (center at z=1.31 -> footprint [1.011, 1.609]), support drops cleanly to 9.5
		sc.beginSupport(0.5, 1.31, 8.75, 10.04);
		sc.curBx = 0;
		sc.curBy = 9;
		sc.curBz = 0;
		sc.consume(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
		sc.curBz = 1;
		sc.consume(0.0, 0.0, 0.0, 1.0, 0.5, 1.0);
		assertEquals(9.5, sc.maxSupportY, 1.0e-5, "Footprint past upper block edge must snap cleanly to 9.5");
		assertEquals(SlopeProbe.Kind.DOWNHILL_SLOPE, SlopeProbe.classifyFootprintStep(10.0, 10.0, sc.maxSupportY));

		// 2. High-speed Over-Flow crossing two 0.50-block treads in 1 tick (10.0 -> mid 9.5 -> end 9.0):
		//    must stay DOWNHILL_SLOPE, whereas a sheer 1.0-block cliff (10.0 -> mid 10.0 -> end 9.0) is DROP_OFF!
		assertEquals(SlopeProbe.Kind.DOWNHILL_SLOPE, SlopeProbe.classifyFootprintStep(10.0, 9.5, 9.0));
		assertEquals(SlopeProbe.Kind.DROP_OFF, SlopeProbe.classifyFootprintStep(10.0, 10.0, 9.0));
		assertEquals(SlopeProbe.Kind.DROP_OFF, SlopeProbe.classifyFootprintStep(10.0, Double.NaN, 9.0));
	}

	@Test
	void northDropFromTallFenceToFullBlockIsSymmetricAndNeverBuriesHitbox() {
		// Regression: Fence at (bx=0, by=63, bz=0) has VoxelShape height 1.50 (worldTop = 64.50).
		// Full block to the North at (bx=0, by=63, bz=-1) has worldTop = 64.00.
		// When sliding North (-Z), bz=-1 is scanned BEFORE bz=0: maxSupportY=64.0 must NOT skip by=63 fence!
		SlopeProbe.BoxScanner sc = new SlopeProbe.BoxScanner();
		// Player center at z = -0.05 -> footprint z in [-0.349, +0.249] overlaps BOTH block (bz=-1) and fence (bz=0)
		sc.beginSupport(0.5, -0.05, 63.25, 64.54);
		// Simulate bz=-1 (North full block) scanned first
		sc.curBx = 0;
		sc.curBy = 63;
		sc.curBz = -1;
		sc.consume(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
		assertEquals(64.0, sc.maxSupportY, 1.0e-5);
		// Early-out guard (by + 1.55 <= maxSupportY) must stay FALSE for by=63 so fence is still scanned!
		assertFalse(63 + 1.55 <= sc.maxSupportY, "Tall fence cell by=63 must not be skipped when maxSupportY=64.0");
		sc.curBz = 0;
		sc.consume(0.375, 0.0, 0.0, 0.625, 1.5, 1.0); // fence post + north arm extending to 64.5
		assertEquals(64.5, sc.maxSupportY, 1.0e-5, "Fence top 64.5 must win even when North block is scanned first");

		// Clearance scan at bottomY=64.001 (minBy = floor(64.001) - 1 = 63) must detect fence protruding from by=63!
		sc.beginClearance(0.5, -0.05, 64.001, 64.85);
		sc.curBx = 0;
		sc.curBy = 63;
		sc.curBz = 0;
		sc.consume(0.375, 0.0, 0.0, 0.625, 1.5, 1.0);
		assertTrue(sc.clearanceBlocked, "Fence protruding from by=63 into y=64.0..64.5 must block downward snap");
	}

	@Test
	void slideSteeringIsBoundedByMaxAngularRate() {
		float[] out = new float[2];
		// Attempt a 90-degree turn in a single tick
		SlideAction.steerDirection(0.0f, 1.0f, 1.0f, 0.0f, SlideAction.MAX_STEER_RAD_PER_TICK, out);
		double turnedAngle = Math.acos(Math.max(-1.0, Math.min(1.0, out[1])));
		assertEquals(SlideAction.MAX_STEER_RAD_PER_TICK, turnedAngle, 1.0e-4);
		assertEquals(1.0, Math.hypot(out[0], out[1]), 1.0e-5);
	}
}
