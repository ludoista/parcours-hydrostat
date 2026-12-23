package dev.ludoista.parcours.physics.ground;

import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourMode;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.SlideState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.physics.ParkourMath2D;
import dev.ludoista.parcours.physics.VoxelColumnProbe;

/**
 * Hybrid Shift Slide and continuous slope ({@code <= 0.75} blocks) physics solver.
 * Pure static math helpers are separated for deterministic unit testing.
 */
public final class SlideAction {
	public static final float MIN_ENTRY_SPEED_BPS = 5.35f;
	public static final float MIN_SLIDE_SPEED_BPS = 3.35f;
	public static final float MIN_POPUP_SPRINT_BPS = 4.40f;
	public static final int SLIDE_COMMIT_TICKS = 7;
	public static final float ENTRY_BOOST_MULT = 1.04f;
	/** Over-Flow slide speed ceiling (~10.2 b/s). */
	public static final float MAX_SLIDE_SPEED_BPT = 0.51f;
	/** Maximum angular steering rate while sliding: 28 deg/s (~0.02443 rad/tick). */
	public static final float MAX_STEER_RAD_PER_TICK = (float) Math.toRadians(28.0 / 20.0);

	private SlideAction() {
	}

	/**
	 * Pure entry predicate for the hybrid Shift Slide.
	 */
	public static boolean shouldEnterSlide(
		boolean onGround,
		boolean bypassed,
		boolean inCat,
		boolean slideActive,
		int slideCooldown,
		float horizSpeedBps
	) {
		return onGround
			&& !bypassed
			&& !inCat
			&& !slideActive
			&& slideCooldown <= 0
			&& horizSpeedBps >= MIN_ENTRY_SPEED_BPS;
	}

	/**
	 * Pure tangential gravitational acceleration (blocks/tick) when descending a continuous slope
	 * ({@code 0.03 <= dropY <= 0.75} blocks). Overcomes standard ground friction to build Over-Flow.
	 */
	public static float computeSlopeAcceleration(double dropY, double horizStep) {
		if (dropY < SlopeProbe.MIN_SLOPE_DELTA || dropY > SlopeProbe.MAX_SLOPE_DROP) {
			return 0.0f;
		}
		double slopeRatio = Math.min(dropY / Math.max(horizStep, 0.25), 2.2);
		return (float) (0.0125 + 0.0155 * slopeRatio);
	}

	/**
	 * Pure per-tick horizontal speed update (blocks/tick) accounting for block friction, speed factor
	 * (Soul Sand / Honey), continuous downhill slope acceleration, and uphill step penalty.
	 */
	public static float computeSlideStepVelocity(
		float currentSpeedBpt,
		float blockFriction,
		float blockSpeedFactor,
		double dropY,
		double horizStep,
		boolean uphillStep
	) {
		if (!Float.isFinite(currentSpeedBpt) || currentSpeedBpt <= 0.0f) {
			return 0.0f;
		}
		float fric = Float.isFinite(blockFriction) ? blockFriction : 0.6f;
		float spdFactor = Float.isFinite(blockSpeedFactor) ? blockSpeedFactor : 1.0f;

		// Standard ground (friction 0.6): Mirror's Edge flat slide (~15-19 ticks from 6.5-8.0 b/s down to 3.35 b/s)
		// Ice / Blue Ice (friction >= 0.95): minimal drag for long smooth glides
		float dragMult;
		if (fric >= 0.95f) {
			dragMult = 0.12f;
		} else {
			float fricT = Mth.clamp((fric - 0.6f) / 0.35f, 0.0f, 1.0f);
			dragMult = Mth.lerp(fricT, 1.0f, 0.16f);
		}
		if (spdFactor < 0.8f) {
			// Honey / Soul Sand: strong rapid braking
			dragMult *= 2.65f;
		}

		float baseDrag = (0.0072f + 0.0135f * currentSpeedBpt) * dragMult;
		float nextSpeed = currentSpeedBpt - baseDrag;

		if (dropY >= SlopeProbe.MIN_SLOPE_DELTA && dropY <= SlopeProbe.MAX_SLOPE_DROP) {
			nextSpeed += computeSlopeAcceleration(dropY, horizStep);
		} else if (uphillStep) {
			nextSpeed = nextSpeed * 0.80f - 0.025f;
		}

		return Mth.clamp(nextSpeed, 0.0f, MAX_SLIDE_SPEED_BPT);
	}

	/**
	 * Pure Slide-Jump vertical impulse: low, fast athletic hop conserving Over-Flow momentum.
	 */
	public static float computeSlideJumpVy(float flow) {
		return 0.40f + 0.03f * Mth.clamp(flow, 0.0f, 1.25f);
	}

	/**
	 * Smoothly rotates unit direction {@code (curX, curZ)} toward unit {@code (targetX, targetZ)}
	 * by at most {@code maxAngleRad}, writing the normalized result to {@code out2[0..1]}.
	 */
	public static void steerDirection(
		float curX,
		float curZ,
		float targetX,
		float targetZ,
		float maxAngleRad,
		float[] out2
	) {
		float curLen = Mth.sqrt(curX * curX + curZ * curZ);
		float tgtLen = Mth.sqrt(targetX * targetX + targetZ * targetZ);
		if (curLen < 1.0e-4f) {
			out2[0] = tgtLen > 1.0e-4f ? targetX / tgtLen : 0.0f;
			out2[1] = tgtLen > 1.0e-4f ? targetZ / tgtLen : 1.0f;
			return;
		}
		float cx = curX / curLen;
		float cz = curZ / curLen;
		if (tgtLen < 1.0e-4f || maxAngleRad <= 0.0f) {
			out2[0] = cx;
			out2[1] = cz;
			return;
		}
		float tx = targetX / tgtLen;
		float tz = targetZ / tgtLen;
		float dot = Mth.clamp(cx * tx + cz * tz, -1.0f, 1.0f);
		float cross = cx * tz - cz * tx;
		float angle = (float) Math.atan2(cross, dot);
		float step = Mth.clamp(angle, -maxAngleRad, maxAngleRad);
		float cosS = Mth.cos(step);
		float sinS = Mth.sin(step);
		float nx = cx * cosS - cz * sinS;
		float nz = cx * sinS + cz * cosS;
		float nLen = Mth.sqrt(nx * nx + nz * nz);
		if (nLen > 1.0e-4f) {
			out2[0] = nx / nLen;
			out2[1] = nz / nLen;
		} else {
			out2[0] = cx;
			out2[1] = cz;
		}
	}

	/**
	 * Attempts to enter a hybrid Shift Slide from sprinting / high-speed ground locomotion.
	 */
	public static boolean tryStartSlide(
		Player player,
		ParkourState state,
		double hintDirX,
		double hintDirZ,
		int preferredTuckSide
	) {
		return tryStartSlide(player, state, hintDirX, hintDirZ, preferredTuckSide, false);
	}

	/**
	 * Attempts to enter a hybrid Shift Slide, with 1-tick Shift latency tolerance on the server
	 * so authoritative server state stays locked in sync with the client and never re-enables
	 * {@code maybeBackOffFromEdge} on block edges.
	 */
	public static boolean tryStartSlide(
		Player player,
		ParkourState state,
		double hintDirX,
		double hintDirZ,
		int preferredTuckSide,
		boolean fromServerPacket
	) {
		SlideState slide = state.slide;
		Vec3 vel = player.getDeltaMovement();
		double velHorizBpt = Math.hypot(vel.x, vel.z);
		double dispHorizBpt = Math.hypot(player.getX() - player.xo, player.getZ() - player.zo);
		// Note: inside aiStep(), Entity#baseTick() already set xo=getX() and deltaMovement is post-friction (x0.546),
		// so state.currentHorizontalSpeed / 20.0 carries the true pre-friction sprint speed.
		float stateBpt = state.currentHorizontalSpeed / 20.0f;
		float horizBpt = (float) Math.max(Math.max(velHorizBpt, dispHorizBpt), stateBpt);
		float horizBps = horizBpt * 20.0f;

		if (fromServerPacket && horizBps < MIN_ENTRY_SPEED_BPS
			&& (player.isSprinting() || state.flow >= 0.12f || state.currentHorizontalSpeed >= 2.6f)) {
			float estBps = (float) (FlowMotor.VANILLA_SPRINT_BLOCKS_PER_TICK * 20.0 * FlowMotor.computeSpeedMultiplier(state.flow));
			horizBps = Math.max(horizBps, estBps);
			horizBpt = Math.max(horizBpt, horizBps / 20.0f);
		}

		if (!shouldEnterSlide(
			player.onGround(),
			FlowMotor.isBypassed(player),
			state.cat.state != CatState.NONE,
			slide.active,
			slide.cooldownTicks,
			horizBps
		)) {
			return false;
		}

		// Determine unit slide heading from actual velocity, falling back to input/look hint
		double rawX = velHorizBpt > 0.05 ? vel.x : (dispHorizBpt > 0.05 ? (player.getX() - player.xo) : hintDirX);
		double rawZ = velHorizBpt > 0.05 ? vel.z : (dispHorizBpt > 0.05 ? (player.getZ() - player.zo) : hintDirZ);
		ParkourMath2D.normalizeOrDefault(rawX, rawZ, hintDirX, hintDirZ, state.scratchVel3);
		float dirX = (float) state.scratchVel3[0];
		float dirZ = (float) state.scratchVel3[1];
		if (dirX * dirX + dirZ * dirZ < 1.0e-4f) {
			float yawRad = player.getYRot() * Mth.DEG_TO_RAD;
			dirX = -Mth.sin(yawRad);
			dirZ = Mth.cos(yawRad);
		}

		int defaultNonDominantTuck = player.getMainArm() == HumanoidArm.RIGHT ? -1 : 1;
		int tuckSide = preferredTuckSide != 0 ? (preferredTuckSide < 0 ? -1 : 1) : defaultNonDominantTuck;
		slide.nextTuckSide = defaultNonDominantTuck;

		slide.active = true;
		slide.commitTicks = SLIDE_COMMIT_TICKS;
		slide.slideTicks = 0;
		slide.tuckSide = tuckSide;
		slide.dirX = dirX;
		slide.dirZ = dirZ;
		slide.speedBpt = Mth.clamp(Math.max(horizBpt, MIN_ENTRY_SPEED_BPS / 20.0f) * ENTRY_BOOST_MULT, 0.0f, MAX_SLIDE_SPEED_BPT);
		slide.slopePitchRad = 0.0f;
		slide.onDownhillSlope = false;
		slide.lastSyncedPitch = 0.0f;
		slide.slideStartEventPending = true;

		state.activeMode = ParkourMode.SLIDE;
		FlowMotor.enterCompact(player, state, SLIDE_COMMIT_TICKS);
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 8);
		state.maneuverSyncDirty = true;
		state.syncDirty = true;

		player.setDeltaMovement(dirX * slide.speedBpt, vel.y, dirZ * slide.speedBpt);
		return true;
	}

	/**
	 * Cleanly exits the Slide, optionally popping back up into Sprint if clearance & speed allow.
	 */
	public static void stopSlide(Player player, ParkourState state, boolean popUpToSprint) {
		SlideState slide = state.slide;
		if (!slide.active) {
			return;
		}
		float exitSpeedBps = slide.speedBpt * 20.0f;
		slide.active = false;
		slide.commitTicks = 0;
		slide.onDownhillSlope = false;
		slide.slopePitchRad = 0.0f;
		slide.cooldownTicks = 4;
		slide.slideStopEventPending = true;

		if (state.activeMode == ParkourMode.SLIDE) {
			state.activeMode = ParkourMode.NONE;
		}

		state.compactMinTicks = 0;
		if (popUpToSprint && exitSpeedBps >= MIN_POPUP_SPRINT_BPS && FlowMotor.canStandUp(player)) {
			FlowMotor.preserveSprint(player);
		}

		state.maneuverSyncDirty = true;
		state.syncDirty = true;
	}

	/**
	 * Executes a low, fast Slide-Jump conserving horizontal momentum and Over-Flow.
	 */
	public static boolean trySlideJump(Player player, ParkourState state) {
		SlideState slide = state.slide;
		if (!slide.active) {
			return false;
		}
		boolean canStand = FlowMotor.canStandUp(player);
		boolean lowClearanceAhead = !canStand && VoxelColumnProbe.hasClearance(
			player.level(),
			state.slopeProbeResult.scratchPos,
			player.getX() + slide.dirX * 0.45,
			player.getY(),
			player.getZ() + slide.dirZ * 0.45,
			-slide.dirZ,
			slide.dirX,
			1.35
		);
		if (!canStand && !lowClearanceAhead) {
			return false;
		}

		float dirX = slide.dirX;
		float dirZ = slide.dirZ;
		float speedBpt = slide.speedBpt;
		float jumpVy = computeSlideJumpVy(state.flow);

		stopSlide(player, state, true);
		Vec3 vel = player.getDeltaMovement();
		double keepSpeed = Math.max(Math.hypot(vel.x, vel.z), speedBpt * 0.98);
		player.setDeltaMovement(dirX * keepSpeed, jumpVy, dirZ * keepSpeed);
		player.setOnGround(false);
		state.vault.suppressJumpTicks = 2;
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);
		slide.slideJumpEventPending = true;
		return true;
	}

	/**
	 * Applies gentle angular steering and projects the slide velocity before {@code LivingEntity#travelInAir}.
	 */
	public static void beforeTravelInAir(Player player, ParkourState state) {
		SlideState slide = state.slide;
		if (!slide.active) {
			return;
		}
		if (FlowMotor.isBypassed(player) || state.cat.state != CatState.NONE) {
			stopSlide(player, state, false);
			return;
		}

		// Gentle angular steering (<= 28 deg/s) toward the player's horizontal look heading
		float yawRad = player.getYRot() * Mth.DEG_TO_RAD;
		float lookX = -Mth.sin(yawRad);
		float lookZ = Mth.cos(yawRad);
		float[] steered = state.scratchSteer2;
		steerDirection(slide.dirX, slide.dirZ, lookX, lookZ, MAX_STEER_RAD_PER_TICK, steered);
		slide.dirX = steered[0];
		slide.dirZ = steered[1];

		Vec3 vel = player.getDeltaMovement();
		player.setDeltaMovement(slide.dirX * slide.speedBpt, vel.y, slide.dirZ * slide.speedBpt);
	}

	/**
	 * Resolves continuous slopes ({@code <= 0.75} blocks), ground-snap anti-stair-bounce, uphill steps,
	 * drop-offs ({@code > 0.75}), friction deceleration, and automatic return to Sneak/Crawl below 3.35 b/s.
	 */
	public static void afterTravelInAir(Player player, ParkourState state) {
		SlideState slide = state.slide;
		if (!slide.active) {
			return;
		}
		if (slide.commitTicks > 0) {
			slide.commitTicks--;
		}
		slide.slideTicks++;

		SlopeProbe.Result probe = state.slopeProbeResult;
		SlopeProbe.probe(
			player.level(),
			player.xo,
			state.preMoveY,
			player.zo,
			player.getX(),
			player.getZ(),
			slide.dirX,
			slide.dirZ,
			probe
		);
		slide.lastSurfaceFriction = probe.friction;

		double horizStep = Math.hypot(player.getX() - player.xo, player.getZ() - player.zo);

		// Only abort on genuine frontal wall stops (> 0.50 blocks); ignore harmless stair-corner grazes
		if (player.horizontalCollision
			&& !player.minorHorizontalCollision
			&& probe.kind != SlopeProbe.Kind.UPHILL_STEP
			&& probe.kind != SlopeProbe.Kind.DOWNHILL_SLOPE
			&& horizStep < slide.speedBpt * 0.45) {
			stopSlide(player, state, false);
			return;
		}

		Vec3 vel = player.getDeltaMovement();

		switch (probe.kind) {
			case DOWNHILL_SLOPE -> {
				// Smooth ground-snap onto stairs / slabs / snow layers (<= 0.75 blocks) eliminating stair bounce
				player.setPos(player.getX(), probe.floorTopY, player.getZ());
				player.setOnGround(true);
				slide.onDownhillSlope = true;

				float targetPitch = (float) Math.atan2(probe.dropY, Math.max(horizStep, 0.35));
				slide.slopePitchRad = Mth.lerp(0.45f, slide.slopePitchRad, Mth.clamp(targetPitch, 0.0f, 0.85f));
				slide.speedBpt = computeSlideStepVelocity(
					slide.speedBpt, probe.friction, probe.speedFactor, probe.dropY, horizStep, false
				);

				// Feed Over-Flow (up to 1.40) from gravitational slope acceleration
				double slopeRatio = Math.min(probe.dropY / Math.max(horizStep, 0.25), 2.2);
				float flowGain = (float) (0.022 + 0.032 * slopeRatio);
				state.flow = Math.min(FlowMotor.MAX_OVERFLOW, state.flow + flowGain);

				// Signed negative step delta triggers reverse spring absorption (smooth cinematic ramp!)
				state.lastStepUpDeltaY = -(float) probe.dropY;
				state.stepUpEventPending = true;
				state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);
				player.setDeltaMovement(slide.dirX * slide.speedBpt, 0.0, slide.dirZ * slide.speedBpt);
			}
			case UPHILL_STEP -> {
				slide.onDownhillSlope = false;
				if (slide.speedBpt * 20.0f >= 4.2f) {
					state.vault.tempStepHeight = 0.52f;
					state.vault.stepHeightTicks = 1;
					state.vault.obstacleTopY = probe.floorTopY;
					slide.slopePitchRad = Mth.lerp(0.45f, slide.slopePitchRad, -0.35f);
					slide.speedBpt = computeSlideStepVelocity(
						slide.speedBpt, probe.friction, probe.speedFactor, 0.0, horizStep, true
					);
					player.setDeltaMovement(slide.dirX * slide.speedBpt, vel.y, slide.dirZ * slide.speedBpt);
				} else {
					stopSlide(player, state, false);
					return;
				}
			}
			case WALL_BLOCK -> {
				stopSlide(player, state, false);
				return;
			}
			case DROP_OFF -> {
				// > 0.75 block drop: do NOT snap — launch cleanly off the edge conserving 100% horizontal vector
				float keepX = slide.dirX * slide.speedBpt;
				float keepZ = slide.dirZ * slide.speedBpt;
				stopSlide(player, state, false);
				player.setDeltaMovement(keepX, Math.min(vel.y, 0.0), keepZ);
				state.preLandingHorizSpeed = Math.hypot(keepX, keepZ);
				return;
			}
			case FLAT -> {
				slide.onDownhillSlope = false;
				slide.slopePitchRad = Mth.lerp(0.35f, slide.slopePitchRad, 0.0f);
				if (Math.abs(slide.slopePitchRad) < 0.01f) {
					slide.slopePitchRad = 0.0f;
				}
				slide.speedBpt = computeSlideStepVelocity(
					slide.speedBpt, probe.friction, probe.speedFactor, 0.0, horizStep, false
				);
				player.setDeltaMovement(slide.dirX * slide.speedBpt, vel.y, slide.dirZ * slide.speedBpt);
			}
		}

		// Automatic procedural return to Sneak / Crawl when speed drops below 3.35 b/s
		if (slide.speedBpt * 20.0f < MIN_SLIDE_SPEED_BPS) {
			stopSlide(player, state, false);
			return;
		}

		FlowMotor.enterCompact(player, state, 2);
		state.moveValidationGraceTicks = Math.max(state.moveValidationGraceTicks, 6);

		if (Math.abs(slide.slopePitchRad - slide.lastSyncedPitch) >= 0.08f) {
			slide.lastSyncedPitch = slide.slopePitchRad;
			state.maneuverSyncDirty = true;
		}
	}
}
