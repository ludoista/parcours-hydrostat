package dev.ludoista.hydrostat.client.compat.nea;

import dev.ludoista.hydrostat.client.config.HydrostatConfig;
import dev.ludoista.hydrostat.client.physics.math.HydrostatMath;
import dev.ludoista.hydrostat.client.state.HydrostatEntityState;
import dev.ludoista.hydrostat.client.state.HydrostatRenderStateAccess;
import dev.ludoista.hydrostat.client.state.HydrostatStateManager;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;

/**
 * Compatibility bridge with <a href="https://modrinth.com/mod/not-enough-animations">Not Enough Animations</a> (NEA).
 *
 * <p>NEA runs at {@code PlayerModel#setupAnim} {@code RETURN} (priority 1000), i.e. after Vanilla but before
 * Hydrostat's additive {@code TAIL} pass (priority 2000). Hydrostat cancels the Vanilla walk-cycle with the exact
 * Vanilla formula, so any NEA rewrite of limb rotations (limb smoothing, leg poses) would leak straight into
 * Hydrostat's gait. This bridge keeps the two mods cooperating without touching Hydrostat's solver:
 *
 * <ul>
 *   <li><b>Legs:</b> the pre-NEA pose is snapshotted and restored right after NEA, so Hydrostat's legs are
 *   bit-for-bit identical to running without NEA.</li>
 *   <li><b>Arms:</b> when an NEA animation actually rewrites an arm (eating/drinking, maps, compass/clock,
 *   item swap, shield, reins, pets...), the arm eases into NEA's exact final rotation by
 *   pre-compensating Hydrostat's additive arm delta. Otherwise NEA's arm smoothing is discarded so Hydrostat's
 *   gait arm swing and Vanilla cancellation stay exact.</li>
 *   <li><b>Conflicting NEA animations</b> (ladder, boat, elytra, swim, crawling, falling, naruto run) yield to Hydrostat's
 *   own choreography via {@code NeaConflictingAnimationMixin}.</li>
 * </ul>
 *
 * <p>Only active for world-rendered avatars that Hydrostat is currently driving; GUI previews, disabled config,
 * sleeping/dead avatars without Hydrostat deltas keep NEA's output untouched. All per-call data is primitive
 * scratch (written and consumed within the same {@code setupAnim} invocation on the render thread); persistent
 * per-entity blend weights live in an {@link Int2ObjectOpenHashMap} keyed by entity id, never in the singleton model.
 */
public final class NeaCompatBridge {
	public static final String MOD_ID = "notenoughanimations";

	/** Exponential ease rate (1/s) for handing an arm over to NEA and back (~85 ms time constant). */
	private static final float ARM_HANDOVER_RATE = 12.0f;
	private static final float OVERRIDE_EPSILON = 1.0e-5f;
	private static final int SWEEP_INTERVAL = 1200;

	private static final Int2ObjectOpenHashMap<ArmHandover> HANDOVERS = new Int2ObjectOpenHashMap<>();
	private static int sweepCounter = 0;

	/** Render state of the current {@code PlayerModel#setupAnim} call (render thread only). */
	private static AvatarRenderState currentRenderState;

	// Call-scoped scratch (valid between NEA's updateModel HEAD and RETURN)
	private static boolean callActive;
	private static HydrostatEntityState callState;
	private static boolean rightArmOverridden;
	private static boolean leftArmOverridden;
	private static float rightLegX, rightLegY, rightLegZ;
	private static float leftLegX, leftLegY, leftLegZ;
	private static float rightArmX, rightArmY, rightArmZ;
	private static float leftArmX, leftArmY, leftArmZ;

	private NeaCompatBridge() {
	}

	/**
	 * Returns {@code true} when Hydrostat is currently producing deltas for this world-rendered entity,
	 * meaning NEA animations that duplicate Hydrostat choreography must yield.
	 */
	public static boolean isHydrostatDriving(int entityId) {
		AvatarRenderState renderState = currentRenderState;
		if (renderState == null || !((HydrostatRenderStateAccess) renderState).hydrostat$isWorldRender()) {
			return false;
		}
		HydrostatConfig config = HydrostatConfig.get();
		if (!config.enabled || config.globalIntensity <= 1.0e-4f) {
			return false;
		}
		HydrostatEntityState state = HydrostatStateManager.getState(entityId);
		return state != null && state.hasActiveDeltas;
	}

	/** {@code PlayerModel#setupAnim} HEAD. */
	public static void onSetupAnimHead(AvatarRenderState renderState) {
		currentRenderState = renderState;
		callActive = false;
		callState = null;
	}

	/** {@code PlayerModel#setupAnim} TAIL: clear per-call render state to avoid retaining stale references. */
	public static void onSetupAnimTail() {
		currentRenderState = null;
		callActive = false;
		callState = null;
	}

	/** NEA {@code PlayerTransformer#updateModel} HEAD: snapshot the pre-NEA pose. */
	public static void onNeaUpdateHead(AbstractClientPlayer entity, PlayerModel model) {
		callActive = false;
		callState = null;
		rightArmOverridden = false;
		leftArmOverridden = false;

		AvatarRenderState renderState = currentRenderState;
		if (entity == null || model == null || renderState == null || renderState.id != entity.getId()) {
			return;
		}
		if (!((HydrostatRenderStateAccess) renderState).hydrostat$isWorldRender()) {
			return;
		}
		if (!isHydrostatDriving(renderState.id)) {
			return;
		}

		callState = HydrostatStateManager.getState(renderState.id);
		callActive = true;

		ModelPart rLeg = model.rightLeg;
		rightLegX = rLeg.xRot;
		rightLegY = rLeg.yRot;
		rightLegZ = rLeg.zRot;
		ModelPart lLeg = model.leftLeg;
		leftLegX = lLeg.xRot;
		leftLegY = lLeg.yRot;
		leftLegZ = lLeg.zRot;
		ModelPart rArm = model.rightArm;
		rightArmX = rArm.xRot;
		rightArmY = rArm.yRot;
		rightArmZ = rArm.zRot;
		ModelPart lArm = model.leftArm;
		leftArmX = lArm.xRot;
		leftArmY = lArm.yRot;
		leftArmZ = lArm.zRot;
	}

	/**
	 * Right after NEA's {@code AnimationProvider#applyAnimations} and before NEA's limb smoothing: an arm whose
	 * rotation differs from the snapshot is genuinely driven by an NEA animation (no-op "blocker" animations such
	 * as Vanilla shield/spyglass or passenger leave it untouched).
	 */
	public static void onNeaAnimationsApplied(PlayerModel model) {
		if (!callActive) {
			return;
		}
		ModelPart rArm = model.rightArm;
		rightArmOverridden = differs(rArm.xRot, rightArmX) || differs(rArm.yRot, rightArmY) || differs(rArm.zRot, rightArmZ);
		ModelPart lArm = model.leftArm;
		leftArmOverridden = differs(lArm.xRot, leftArmX) || differs(lArm.yRot, leftArmY) || differs(lArm.zRot, leftArmZ);
	}

	/** NEA {@code PlayerTransformer#updateModel} RETURN: restore legs and hand arms over (runs before Hydrostat's TAIL). */
	public static void onNeaUpdateReturn(AbstractClientPlayer entity, PlayerModel model) {
		if (!callActive) {
			return;
		}
		callActive = false;
		HydrostatEntityState state = callState;
		callState = null;
		if (state == null || model == null) {
			return;
		}

		// 1) Legs: exact pre-NEA rotations -> Hydrostat's additive leg deltas land on the pose they were solved for
		ModelPart rLeg = model.rightLeg;
		rLeg.xRot = rightLegX;
		rLeg.yRot = rightLegY;
		rLeg.zRot = rightLegZ;
		ModelPart lLeg = model.leftLeg;
		lLeg.xRot = leftLegX;
		lLeg.yRot = leftLegY;
		lLeg.zRot = leftLegZ;

		// 2) Arms: ease between Hydrostat (pre-NEA pose + Hydrostat delta) and NEA's exact final rotation
		ArmHandover handover = resolveHandover(entity.getId(), state);
		float wR = handover.right;
		float wL = handover.left;

		// Mirror of PlayerModelMixin's additive arm rotation deltas (applied right after this hook)
		float hRX = state.rightArmXRot + state.rightArmPoseTransX;
		float hRY = state.rightArmYRot + state.rightArmPoseTransY;
		float hRZ = state.rightArmZRot + state.rightArmPoseTransZ;
		float hLX = state.leftArmXRot + state.leftArmPoseTransX;
		float hLY = state.leftArmYRot + state.leftArmPoseTransY;
		float hLZ = state.leftArmZRot + state.leftArmPoseTransZ;

		ModelPart rArm = model.rightArm;
		rArm.xRot = lerp(wR, rightArmX, rArm.xRot - hRX);
		rArm.yRot = lerp(wR, rightArmY, rArm.yRot - hRY);
		rArm.zRot = lerp(wR, rightArmZ, rArm.zRot - hRZ);
		ModelPart lArm = model.leftArm;
		lArm.xRot = lerp(wL, leftArmX, lArm.xRot - hLX);
		lArm.yRot = lerp(wL, leftArmY, lArm.yRot - hLY);
		lArm.zRot = lerp(wL, leftArmZ, lArm.zRot - hLZ);
	}

	private static ArmHandover resolveHandover(int entityId, HydrostatEntityState state) {
		ArmHandover handover = HANDOVERS.get(entityId);
		if (handover == null) {
			handover = new ArmHandover();
			HANDOVERS.put(entityId, handover);
		}

		long frame = state.lastSimulatedFrame();
		if (handover.frame == frame) {
			return handover;
		}
		float dt = HydrostatStateManager.getCurrentFrameDt();
		handover.frame = frame;

		float alpha = HydrostatMath.expAlpha(ARM_HANDOVER_RATE, dt);
		handover.right = approach(handover.right, rightArmOverridden ? 1.0f : 0.0f, alpha);
		handover.left = approach(handover.left, leftArmOverridden ? 1.0f : 0.0f, alpha);

		if ((++sweepCounter) >= SWEEP_INTERVAL) {
			sweepCounter = 0;
			sweepOrphans();
		}
		return handover;
	}

	/** Drops handover weights of entities Hydrostat has already evicted (zero-alloc per frame, rare sweep). */
	private static void sweepOrphans() {
		if (HANDOVERS.isEmpty()) {
			return;
		}
		ObjectIterator<Int2ObjectMap.Entry<ArmHandover>> it = HANDOVERS.int2ObjectEntrySet().fastIterator();
		while (it.hasNext()) {
			if (HydrostatStateManager.getState(it.next().getIntKey()) == null) {
				it.remove();
			}
		}
	}

	/** Clears all cached handover weights (invoked on server disconnect). */
	public static void clearAll() {
		HANDOVERS.clear();
		currentRenderState = null;
		callActive = false;
		callState = null;
		sweepCounter = 0;
	}

	private static float approach(float current, float target, float alpha) {
		float next = current + (target - current) * alpha;
		return Math.abs(target - next) < 1.0e-3f ? target : next;
	}

	private static boolean differs(float a, float b) {
		return Math.abs(a - b) > OVERRIDE_EPSILON;
	}

	private static float lerp(float t, float a, float b) {
		if (t <= 0.0f) {
			return a;
		}
		if (t >= 1.0f) {
			return b;
		}
		return a + (b - a) * t;
	}

	private static final class ArmHandover {
		long frame = -1L;
		float right;
		float left;
	}
}
