package dev.ludoista.parcours.physics.impact;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImpactBreachLogicTest {
	@BeforeAll
	static void bootstrapMinecraftRegistries() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@Test
	void frontalAlignmentAcceptsHeadOnAndRejectsLateralWallGraze() {
		// Direct head-on impact into a wall whose outward face normal points -Z (0, -1): moveDir = (0, +1)
		assertTrue(ImpactBreachDetector.isFrontalImpact(0.0, 1.0, 0.0, -1.0));

		// ~40 deg oblique impact: cos(40 deg) = 0.766 >= 0.72 -> accepted
		double rad40 = Math.toRadians(40.0);
		assertTrue(ImpactBreachDetector.isFrontalImpact(Math.sin(rad40), Math.cos(rad40), 0.0, -1.0));

		// ~46 deg graze: cos(46 deg) = 0.695 < 0.72 -> rejected
		double rad46 = Math.toRadians(46.0);
		assertFalse(ImpactBreachDetector.isFrontalImpact(Math.sin(rad46), Math.cos(rad46), 0.0, -1.0));

		// Pure lateral wall-scrape (parallel to glass wall) -> rejected
		assertFalse(ImpactBreachDetector.isFrontalImpact(1.0, 0.0, 0.0, -1.0));
		assertFalse(ImpactBreachDetector.isFrontalImpact(0.25, 0.968, -1.0, 0.0));

		// Moving away from the wall -> rejected
		assertFalse(ImpactBreachDetector.isFrontalImpact(0.0, -1.0, 0.0, -1.0));

		// AABB slab test: player standing at X=[0.2, 0.8], Z=[0.2, 0.8] grazing glass wall at bx=1, bz=1
		AABB playerBox = new AABB(0.2, 0.0, 0.2, 0.8, 1.8, 0.8);
		// Grazing diagonally along +Z (dx=0.25, dz=0.968) into wall at bx=1, bz=0 (face normal -X) -> rejected!
		assertFalse(ImpactBreachDetector.isFrontalToBlockCell(playerBox, 1, 0, 0.25, 0.968));
		// Hitting straight into +X wall at bx=1, bz=0 -> accepted!
		assertTrue(ImpactBreachDetector.isFrontalToBlockCell(playerBox, 1, 0, 0.95, 0.31));
	}

	@Test
	void kineticThresholdEnforcesSpeedAndFlowOrManeuver() {
		assertTrue(ImpactBreachDetector.meetsKineticThreshold(0.65f, false, 6.8f));
		assertTrue(ImpactBreachDetector.meetsKineticThreshold(1.25f, false, 8.5f)); // Over-Flow
		assertTrue(ImpactBreachDetector.meetsKineticThreshold(0.30f, true, 7.2f)); // Fast Slide/Roll/Under
		assertFalse(ImpactBreachDetector.meetsKineticThreshold(0.64f, false, 7.5f)); // Low flow, no maneuver
		assertFalse(ImpactBreachDetector.meetsKineticThreshold(1.00f, true, 6.5f)); // Below 6.8 b/s
	}

	@Test
	void doubleDoorPartnerOffsetIsSymmetricAcrossAllOrientations() {
		for (Direction facing : Direction.Plane.HORIZONTAL) {
			Direction leftPartner = ImpactBreachDetector.computeDoubleDoorPartnerOffset(facing, DoorHingeSide.LEFT);
			Direction rightPartner = ImpactBreachDetector.computeDoubleDoorPartnerOffset(facing, DoorHingeSide.RIGHT);

			assertNotNull(leftPartner);
			assertNotNull(rightPartner);
			assertEquals(facing.getClockWise(), leftPartner);
			assertEquals(facing.getCounterClockWise(), rightPartner);
			assertEquals(leftPartner.getOpposite(), rightPartner);
		}
		assertNull(ImpactBreachDetector.computeDoubleDoorPartnerOffset(Direction.UP, DoorHingeSide.LEFT));
		assertNull(ImpactBreachDetector.computeDoubleDoorPartnerOffset(Direction.NORTH, null));
	}

	@Test
	void glassSafetyStrictlyRejectsAdjacentFluidsAndFragileBlocks() {
		assertTrue(ImpactBreachDetector.isSafeGlassNeighborhood(false, false));
		assertFalse(ImpactBreachDetector.isSafeGlassNeighborhood(true, false));
		assertFalse(ImpactBreachDetector.isSafeGlassNeighborhood(false, true));
		assertFalse(ImpactBreachDetector.isSafeGlassNeighborhood(true, true));
	}

	@Test
	void restorationSavedDataCodecRoundTripPreservesExactBlockStatesAndTimers() {
		assertNotNull(
			ImpactRestorationSavedData.TYPE.dataFixType(),
			"Minecraft 26.3 SavedDataType must have a non-null DataFixTypes"
		);

		ImpactRestorationSavedData original = new ImpactRestorationSavedData();
		BlockPos panePos = new BlockPos(12, 65, -34);
		BlockState paneState = Blocks.GLASS_PANE.defaultBlockState()
			.setValue(IronBarsBlock.NORTH, true)
			.setValue(IronBarsBlock.EAST, true)
			.setValue(IronBarsBlock.WATERLOGGED, false);

		BlockPos glassPos = new BlockPos(13, 66, -34);
		BlockState glassState = Blocks.GLASS.defaultBlockState();

		BlockPos doorPos = new BlockPos(-8, 70, 42);
		BlockState doorState = Blocks.OAK_DOOR.defaultBlockState()
			.setValue(DoorBlock.FACING, Direction.EAST)
			.setValue(DoorBlock.HINGE, DoorHingeSide.RIGHT)
			.setValue(DoorBlock.OPEN, false);

		original.scheduleGlassRestore(panePos, paneState, 100);
		original.scheduleGlassRestore(glassPos, glassState, 73);
		original.scheduleDoorClose(doorPos, doorState, 70);

		Tag encoded = ImpactRestorationSavedData.CODEC.encodeStart(NbtOps.INSTANCE, original)
			.result()
			.orElseThrow(() -> new AssertionError("Failed to encode ImpactRestorationSavedData"));

		ImpactRestorationSavedData decoded = ImpactRestorationSavedData.CODEC.parse(NbtOps.INSTANCE, encoded)
			.result()
			.orElseThrow(() -> new AssertionError("Failed to decode ImpactRestorationSavedData"));

		assertEquals(3, decoded.size());
		Map<BlockPos, ImpactRestorationSavedData.Entry> byPos = decoded.toEntryList().stream()
			.collect(Collectors.toMap(ImpactRestorationSavedData.Entry::pos, Function.identity()));

		ImpactRestorationSavedData.Entry decodedPane = byPos.get(panePos);
		assertNotNull(decodedPane);
		assertEquals(paneState, decodedPane.originalState());
		assertEquals(100, decodedPane.ticksRemaining());
		assertFalse(decodedPane.isDoorClose());

		ImpactRestorationSavedData.Entry decodedGlass = byPos.get(glassPos);
		assertNotNull(decodedGlass);
		assertEquals(glassState, decodedGlass.originalState());
		assertEquals(73, decodedGlass.ticksRemaining());
		assertFalse(decodedGlass.isDoorClose());

		ImpactRestorationSavedData.Entry decodedDoor = byPos.get(doorPos);
		assertNotNull(decodedDoor);
		assertEquals(doorState, decodedDoor.originalState());
		assertEquals(70, decodedDoor.ticksRemaining());
		assertTrue(decodedDoor.isDoorClose());
	}
}
