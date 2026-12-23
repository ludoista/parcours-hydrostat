package dev.ludoista.parcours.physics.impact;

import dev.ludoista.parcours.state.ParkourState;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BasePressurePlateBlock;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.RedstoneWireBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.TorchBlock;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Pure, zero-allocation geometric and safety detector for high-speed kinetic breaches
 * against wooden doors, fence gates, and glass blocks/panes.
 */
public final class ImpactBreachDetector {
	public static final float MIN_FLOW_FOR_IMPACT = 0.65f;
	public static final float MIN_HORIZONTAL_SPEED_BPS = 6.8f;
	public static final double MIN_FRONTAL_ALIGNMENT_DOT = 0.72;
	public static final int MAX_GLASS_TARGETS = 4;
	public static final int MAX_DOOR_TARGETS = 2;

	private static final Direction[] CARDINALS = Direction.values();

	private ImpactBreachDetector() {
	}

	/**
	 * Pre-allocated scan result buffer stored per player in {@link ParkourState}.
	 */
	public static final class Result {
		public final long[] targetPosLongs = new long[MAX_GLASS_TARGETS];
		public int targetCount;
		public boolean isGlass;
		public float dirX;
		public float dirZ;
		public final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
		public final BlockPos.MutableBlockPos neighborScratch = new BlockPos.MutableBlockPos();

		public void clear() {
			this.targetCount = 0;
			this.isGlass = false;
			this.dirX = 0.0f;
			this.dirZ = 0.0f;
		}

		public boolean addTarget(long posLong, int maxCount) {
			for (int i = 0; i < this.targetCount; i++) {
				if (this.targetPosLongs[i] == posLong) {
					return false;
				}
			}
			if (this.targetCount >= maxCount) {
				return false;
			}
			this.targetPosLongs[this.targetCount++] = posLong;
			return true;
		}
	}

	/**
	 * Pure kinetic eligibility gate: requires horizontal speed {@code >= 6.8 b/s} AND either
	 * {@code flow >= 0.65f} (including Over-Flow) or an active high-speed maneuver (Slide, Roll, Underbar).
	 */
	public static boolean meetsKineticThreshold(float flow, boolean highSpeedManeuver, float horizontalSpeedBps) {
		if (!Float.isFinite(flow) || !Float.isFinite(horizontalSpeedBps)) {
			return false;
		}
		return horizontalSpeedBps >= MIN_HORIZONTAL_SPEED_BPS && (flow >= MIN_FLOW_FOR_IMPACT || highSpeedManeuver);
	}

	/**
	 * Pure frontal alignment test: {@code dot(moveDir, -faceNormal) >= 0.72}.
	 * Rejects lateral wall-grazing and oblique scrapes.
	 */
	public static boolean isFrontalImpact(double moveDirX, double moveDirZ, double faceNormalX, double faceNormalZ) {
		double mLenSq = moveDirX * moveDirX + moveDirZ * moveDirZ;
		double nLenSq = faceNormalX * faceNormalX + faceNormalZ * faceNormalZ;
		if (mLenSq < 1.0e-8 || nLenSq < 1.0e-8) {
			return false;
		}
		double invMLen = 1.0 / Math.sqrt(mLenSq);
		double invNLen = 1.0 / Math.sqrt(nLenSq);
		double dot = -((moveDirX * invMLen) * (faceNormalX * invNLen) + (moveDirZ * invMLen) * (faceNormalZ * invNLen));
		return dot >= MIN_FRONTAL_ALIGNMENT_DOT;
	}

	/**
	 * Computes the horizontal offset direction from a door leaf to its potential double-door partner leaf.
	 * When facing {@code facing}, a {@link DoorHingeSide#LEFT} hinge sits on {@code facing.getCounterClockWise()},
	 * so its partner leaf sits on {@code facing.getClockWise()}, and vice versa.
	 */
	public static Direction computeDoubleDoorPartnerOffset(Direction facing, DoorHingeSide hinge) {
		if (facing == null || !facing.getAxis().isHorizontal() || hinge == null) {
			return null;
		}
		return hinge == DoorHingeSide.LEFT ? facing.getClockWise() : facing.getCounterClockWise();
	}

	/**
	 * Pure glass neighborhood safety predicate used by both runtime detection and unit tests.
	 */
	public static boolean isSafeGlassNeighborhood(boolean anyAdjacentFluid, boolean anyFragileDependent) {
		return !anyAdjacentFluid && !anyFragileDependent;
	}

	/**
	 * Pure block classification for glass and glass panes (excludes block entities and non-glass).
	 */
	public static boolean isBreachableGlass(BlockState state) {
		if (state == null || state.isAir() || state.hasBlockEntity()) {
			return false;
		}
		if (state.is(Blocks.IRON_DOOR) || state.is(Blocks.IRON_TRAPDOOR)) {
			return false;
		}
		return state.is(ConventionalBlockTags.GLASS_BLOCKS)
			|| state.is(ConventionalBlockTags.GLASS_PANES)
			|| state.is(BlockTags.IMPERMEABLE);
	}

	/**
	 * Pure block classification for closed wooden doors and closed fence gates.
	 * Strictly excludes iron doors, iron trapdoors, and any block with a {@code BlockEntity}.
	 */
	public static boolean isClosedWoodenDoorOrGate(BlockState state) {
		if (state == null || state.isAir() || state.hasBlockEntity()) {
			return false;
		}
		if (state.is(Blocks.IRON_DOOR) || state.is(Blocks.IRON_TRAPDOOR)) {
			return false;
		}
		if (state.getBlock() instanceof DoorBlock door) {
			return (DoorBlock.isWoodenDoor(state) || state.is(BlockTags.WOODEN_DOORS)) && !door.isOpen(state);
		}
		if (state.getBlock() instanceof FenceGateBlock && state.is(BlockTags.FENCE_GATES)) {
			return !state.getValue(FenceGateBlock.OPEN);
		}
		return false;
	}

	/**
	 * Scans the frontal shell of the player's displaced AABB for closed wooden doors/gates or
	 * safe-to-shatter glass blocks/panes. Populates {@code state.impactProbeResult} with zero heap allocations.
	 */
	public static boolean scanFrontalBreach(
		Player player,
		ParkourState state,
		double moveDirX,
		double moveDirZ,
		double probeDist
	) {
		return scanFrontalBreach(player, state, moveDirX, moveDirZ, probeDist, 0.05);
	}

	/**
	 * Overload allowing the server to tolerate 1-tick position phase difference via {@code minAheadDot}
	 * while restricting glass breaches strictly to the nearest struck frontal plane.
	 */
	public static boolean scanFrontalBreach(
		Player player,
		ParkourState state,
		double moveDirX,
		double moveDirZ,
		double probeDist,
		double minAheadDot
	) {
		Result out = state.impactProbeResult;
		out.clear();

		double lenSq = moveDirX * moveDirX + moveDirZ * moveDirZ;
		if (lenSq < 1.0e-6) {
			return false;
		}
		double invLen = 1.0 / Math.sqrt(lenSq);
		double dx = moveDirX * invLen;
		double dz = moveDirZ * invLen;
		out.dirX = (float) dx;
		out.dirZ = (float) dz;

		Level level = player.level();
		AABB box = player.getBoundingBox();
		double shiftX = dx * probeDist;
		double shiftZ = dz * probeDist;

		double scanMinX = box.minX + Math.min(0.0, shiftX) + 0.04;
		double scanMaxX = box.maxX + Math.max(0.0, shiftX) - 0.04;
		double scanMinZ = box.minZ + Math.min(0.0, shiftZ) + 0.04;
		double scanMaxZ = box.maxZ + Math.max(0.0, shiftZ) - 0.04;

		int minBx = Mth.floor(scanMinX);
		int maxBx = Mth.floor(scanMaxX);
		int minBz = Mth.floor(scanMinZ);
		int maxBz = Mth.floor(scanMaxZ);
		int minBy = Mth.floor(box.minY + 0.05);
		int maxBy = Mth.floor(box.maxY - 0.05);

		double centerX = (box.minX + box.maxX) * 0.5;
		double centerZ = (box.minZ + box.maxZ) * 0.5;
		BlockPos.MutableBlockPos pos = out.scratchPos;

		// Pass 1: prioritize closed wooden doors and fence gates in the frontal shell
		for (int by = minBy; by <= maxBy; by++) {
			for (int bx = minBx; bx <= maxBx; bx++) {
				for (int bz = minBz; bz <= maxBz; bz++) {
					pos.set(bx, by, bz);
					BlockState blockState = level.getBlockState(pos);
					if (!isClosedWoodenDoorOrGate(blockState)) {
						continue;
					}
					double proj = forwardProjection(bx, bz, centerX, centerZ, dx, dz);
					if (proj <= minAheadDot) {
						continue;
					}
					if (!isFrontalToDoorOrGate(blockState, box, bx, bz, dx, dz)) {
						continue;
					}
					long baseLong;
					if (blockState.getBlock() instanceof DoorBlock && blockState.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER) {
						baseLong = BlockPos.asLong(bx, by - 1, bz);
					} else {
						baseLong = BlockPos.asLong(bx, by, bz);
					}
					out.isGlass = false;
					out.addTarget(baseLong, MAX_DOOR_TARGETS);
				}
			}
		}
		if (out.targetCount > 0) {
			return true;
		}

		// Pass 2: frontal glass / glass pane breach (nearest plane only, 1x2 or 2x2 frontal window)
		double nearestGlassProj = Double.POSITIVE_INFINITY;
		for (int by = minBy; by <= maxBy; by++) {
			for (int bx = minBx; bx <= maxBx; bx++) {
				for (int bz = minBz; bz <= maxBz; bz++) {
					pos.set(bx, by, bz);
					BlockState blockState = level.getBlockState(pos);
					if (!isBreachableGlass(blockState)) {
						continue;
					}
					double proj = forwardProjection(bx, bz, centerX, centerZ, dx, dz);
					if (proj <= minAheadDot || proj >= nearestGlassProj) {
						continue;
					}
					if (!isFrontalToBlockCell(box, bx, bz, dx, dz)) {
						continue;
					}
					nearestGlassProj = proj;
				}
			}
		}
		if (!Double.isFinite(nearestGlassProj)) {
			return false;
		}

		double maxPlaneProj = nearestGlassProj + 0.55;
		for (int by = minBy; by <= maxBy; by++) {
			for (int bx = minBx; bx <= maxBx; bx++) {
				for (int bz = minBz; bz <= maxBz; bz++) {
					if (out.targetCount >= MAX_GLASS_TARGETS) {
						return true;
					}
					pos.set(bx, by, bz);
					BlockState blockState = level.getBlockState(pos);
					if (!isBreachableGlass(blockState)) {
						continue;
					}
					double proj = forwardProjection(bx, bz, centerX, centerZ, dx, dz);
					if (proj <= minAheadDot || proj > maxPlaneProj) {
						continue;
					}
					if (!isFrontalToBlockCell(box, bx, bz, dx, dz)) {
						continue;
					}
					if (!isSafeToShatterGlass(level, pos, out.neighborScratch)) {
						continue;
					}
					out.isGlass = true;
					out.addTarget(pos.asLong(), MAX_GLASS_TARGETS);
				}
			}
		}
		return out.targetCount > 0;
	}

	/**
	 * Computes horizontal movement direction and probe distance from current velocity (or fallback smoothed dir).
	 */
	public static double computeProbeDistance(Vec3 vel) {
		double step = Math.hypot(vel.x, vel.z);
		return Mth.clamp(step + 0.25, 0.45, 0.85);
	}

	private static double forwardProjection(int bx, int bz, double centerX, double centerZ, double dx, double dz) {
		double relX = (bx + 0.5) - centerX;
		double relZ = (bz + 0.5) - centerZ;
		return relX * dx + relZ * dz;
	}

	private static boolean isFrontalToDoorOrGate(BlockState state, AABB box, int bx, int bz, double dx, double dz) {
		if (state.getBlock() instanceof DoorBlock) {
			Direction facing = state.getValue(DoorBlock.FACING);
			double align = Math.abs(dx * facing.getStepX() + dz * facing.getStepZ());
			return align >= MIN_FRONTAL_ALIGNMENT_DOT;
		}
		if (state.getBlock() instanceof FenceGateBlock) {
			Direction facing = state.getValue(FenceGateBlock.FACING);
			double align = Math.abs(dx * facing.getStepX() + dz * facing.getStepZ());
			return align >= MIN_FRONTAL_ALIGNMENT_DOT;
		}
		return isFrontalToBlockCell(box, bx, bz, dx, dz);
	}

	/**
	 * Determines the outward normal of the block face first struck by the player's AABB
	 * and verifies {@code dot(moveDir, -faceNormal) >= 0.72}.
	 */
	static boolean isFrontalToBlockCell(AABB box, int bx, int bz, double dx, double dz) {
		boolean sepX = (dx > 1.0e-5 && box.maxX <= bx + 1.0e-3) || (dx < -1.0e-5 && box.minX >= bx + 1.0 - 1.0e-3);
		boolean sepZ = (dz > 1.0e-5 && box.maxZ <= bz + 1.0e-3) || (dz < -1.0e-5 && box.minZ >= bz + 1.0 - 1.0e-3);

		double fnX = 0.0;
		double fnZ = 0.0;
		if (sepX && !sepZ) {
			fnX = dx > 0.0 ? -1.0 : 1.0;
		} else if (sepZ && !sepX) {
			fnZ = dz > 0.0 ? -1.0 : 1.0;
		} else if (sepX) {
			double tX = dx > 0.0 ? (bx - box.maxX) / dx : ((bx + 1.0) - box.minX) / dx;
			double tZ = dz > 0.0 ? (bz - box.maxZ) / dz : ((bz + 1.0) - box.minZ) / dz;
			if (tX >= tZ) {
				fnX = dx > 0.0 ? -1.0 : 1.0;
			} else {
				fnZ = dz > 0.0 ? -1.0 : 1.0;
			}
		} else {
			// Already intersecting the cell (e.g. thin glass pane inside the block): test against dominant axis
			double relX = (box.minX + box.maxX) * 0.5 - (bx + 0.5);
			double relZ = (box.minZ + box.maxZ) * 0.5 - (bz + 0.5);
			if (Math.abs(relX) >= Math.abs(relZ)) {
				fnX = relX >= 0.0 ? 1.0 : -1.0;
			} else {
				fnZ = relZ >= 0.0 ? 1.0 : -1.0;
			}
		}
		return isFrontalImpact(dx, dz, fnX, fnZ);
	}

	/**
	 * Verifies that shattering the glass block at {@code pos} cannot cause fluid flooding
	 * or accidental drops of fragile attached blocks or hanging entities (paintings/item frames).
	 */
	public static boolean isSafeToShatterGlass(Level level, BlockPos pos, BlockPos.MutableBlockPos neighborScratch) {
		boolean anyFluid = false;
		boolean anyFragile = false;

		if (!level.getFluidState(pos).isEmpty()) {
			anyFluid = true;
		}

		for (Direction dir : CARDINALS) {
			neighborScratch.setWithOffset(pos, dir);
			if (!level.getFluidState(neighborScratch).isEmpty()) {
				anyFluid = true;
				break;
			}
			BlockState neighborState = level.getBlockState(neighborScratch);
			if (isFragileDependentNeighbor(level, neighborScratch, neighborState, dir)) {
				anyFragile = true;
				break;
			}
		}

		if (!isSafeGlassNeighborhood(anyFluid, anyFragile)) {
			return false;
		}

		// Protect paintings and item frames mounted on the glass block
		List<HangingEntity> hangings = level.getEntitiesOfClass(
			HangingEntity.class,
			new AABB(pos).inflate(0.15)
		);
		return hangings.isEmpty();
	}

	private static boolean isFragileDependentNeighbor(
		Level level,
		BlockPos neighborPos,
		BlockState neighborState,
		Direction dirFromGlass
	) {
		if (neighborState.isAir() || isBreachableGlass(neighborState)) {
			return false;
		}
		if (dirFromGlass == Direction.UP) {
			// Any non-full-cube block resting on top of glass (carpets, torches, redstone, rails, snow, pressure plates)
			if (!neighborState.isCollisionShapeFullBlock(level, neighborPos)) {
				return true;
			}
		}
		if (neighborState.is(BlockTags.WOOL_CARPETS)
			|| neighborState.is(BlockTags.BUTTONS)
			|| neighborState.is(BlockTags.BANNERS)
			|| neighborState.is(BlockTags.ALL_SIGNS)
			|| neighborState.is(BlockTags.RAILS)
			|| neighborState.is(BlockTags.PRESSURE_PLATES)
			|| neighborState.is(BlockTags.WALL_CORALS)) {
			return true;
		}
		var block = neighborState.getBlock();
		return block instanceof TorchBlock
			|| block instanceof RedstoneWireBlock
			|| block instanceof DiodeBlock
			|| block instanceof FaceAttachedHorizontalDirectionalBlock
			|| block instanceof BasePressurePlateBlock
			|| block instanceof CarpetBlock
			|| block instanceof BaseRailBlock
			|| block instanceof LadderBlock
			|| block instanceof SignBlock
			|| block instanceof TripWireHookBlock
			|| block instanceof LanternBlock
			|| block instanceof MultifaceBlock
			|| block instanceof VineBlock
			|| block instanceof BellBlock
			|| block instanceof SnowLayerBlock;
	}
}
