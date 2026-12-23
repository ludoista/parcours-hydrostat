package dev.ludoista.hydrostat.client.compat.bettercombat;

import dev.ludoista.hydrostat.client.HydrostatClient;
import dev.ludoista.hydrostat.client.physics.math.HydrostatMath;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.item.ItemStack;

/**
 * Zero-allocation runtime bridge to Better Combat (3.2.x+26.3) and PlayerAnimationLib (PAL 1.2.x+26.3).
 *
 * <p>All {@link MethodHandle}s are resolved and adapted to erased {@code Object}-based signatures once
 * during initialization so the per-frame {@link #sample} hot loop performs zero reflection lookups
 * and zero heap allocations, while keeping the build 100% portable without external Maven or local JARs.
 */
final class BetterCombatPalCompat implements BetterCombatCompat {
	private static final Identifier ATTACK_ID = Identifier.fromNamespaceAndPath("bettercombat", "attack");
	private static final Identifier POSE_MAIN_BODY_ID = Identifier.fromNamespaceAndPath("bettercombat", "pose_main_hand_body");
	private static final Identifier POSE_MAIN_ITEM_ID = Identifier.fromNamespaceAndPath("bettercombat", "pose_main_hand_item");
	private static final Identifier POSE_OFF_BODY_ID = Identifier.fromNamespaceAndPath("bettercombat", "pose_off_hand_body");
	private static final Identifier POSE_OFF_ITEM_ID = Identifier.fromNamespaceAndPath("bettercombat", "pose_off_hand_item");

	private static final String BONE_RIGHT_ARM = "right_arm";
	private static final String BONE_LEFT_ARM = "left_arm";
	private static final String BONE_TORSO = "torso";
	private static final String BONE_BODY = "body";
	private static final String BONE_HEAD = "head";
	private static final String BONE_RIGHT_LEG = "right_leg";
	private static final String BONE_LEFT_LEG = "left_leg";
	private static final String KEY_BEGIN_TICK = "beginTick";
	private static final String KEY_END_TICK = "endTick";

	private final PalHandles pal;
	private final BcAttackHandles bc;

	// Pre-allocated scratch for zero-allocation controller sampling (render thread only)
	private float sampledTicks;
	private float sampledLength;
	private float sampledSpeed;
	private boolean sampledMirrored;
	private boolean degraded;

	private BetterCombatPalCompat(PalHandles pal, BcAttackHandles bc) {
		this.pal = pal;
		this.bc = bc;
	}

	static BetterCombatCompat tryCreate() {
		try {
			MethodHandles.Lookup lookup = MethodHandles.publicLookup();
			PalHandles pal = PalHandles.resolve(lookup);
			BcAttackHandles bc = BcAttackHandles.resolve(lookup);
			HydrostatClient.LOGGER.info("[Hydrostat] Better Combat + PlayerAnimationLib detected: enabling universal per-bone compatibility & combat synergy");
			return new BetterCombatPalCompat(pal, bc);
		} catch (Exception | LinkageError ex) {
			HydrostatClient.LOGGER.warn("[Hydrostat] Better Combat detected but failed to bind PAL/BC MethodHandles; falling back to NO_OP", ex);
			return NO_OP;
		}
	}

	@Override
	public void sample(Avatar avatar, BetterCombatSnapshot out) {
		out.clear();
		if (this.degraded || avatar == null || !this.pal.animatedAvatarClass.isInstance(avatar)) {
			return;
		}

		try {
			// 1. Sample pose stacks (main/off hand body + item channels)
			float poseWeight = 0.0f;
			poseWeight = Math.max(poseWeight, sampleController(avatar, POSE_MAIN_BODY_ID, false, out));
			poseWeight = Math.max(poseWeight, sampleController(avatar, POSE_MAIN_ITEM_ID, false, out));
			poseWeight = Math.max(poseWeight, sampleController(avatar, POSE_OFF_BODY_ID, false, out));
			poseWeight = Math.max(poseWeight, sampleController(avatar, POSE_OFF_ITEM_ID, false, out));

			// Detect two-handed weapon grip from WeaponRegistry OR both-arm pose ownership
			boolean mainHandTwoHanded = false;
			ItemStack mainStack = avatar.getMainHandItem();
			if (!mainStack.isEmpty()) {
				Object attrs = this.bc.registryGetAttributes.invokeExact(mainStack);
				if (attrs != null) {
					mainHandTwoHanded = (boolean) this.bc.weaponIsTwoHanded.invokeExact(attrs);
				}
			}
			float bothArmPose = Math.min(out.rightArmWeight, out.leftArmWeight);
			if (mainHandTwoHanded && poseWeight > 0.01f) {
				out.twoHandedPoseWeight = Math.max(poseWeight, bothArmPose);
			} else {
				out.twoHandedPoseWeight = bothArmPose;
			}

			// 2. Sample attack stack
			float attackFade = sampleController(avatar, ATTACK_ID, true, out);
			float attackAnimTicks = 0.0f;
			float attackAnimLength = 0.0f;
			float attackSpeed = 1.0f;
			if (attackFade > 1.0e-4f) {
				attackAnimTicks = this.sampledTicks;
				attackAnimLength = this.sampledLength;
				attackSpeed = this.sampledSpeed;
				out.attackMirrored = this.sampledMirrored;
				out.attackingWeight = attackFade;
				out.attackActive = true;
			}

			// 3. Read WeaponAttributes.Attack metadata & upswing state (LocalPlayer + RemotePlayer)
			Minecraft mc = Minecraft.getInstance();
			boolean isLocalPlayer = mc != null && avatar == mc.player;
			Object attackHand = null;
			boolean mcUpswingResolved = false;

			if (isLocalPlayer && this.bc.mcBetterCombatClass.isInstance(mc)) {
				int upswingTicks = (int) this.bc.mcGetUpswingTicks.invokeExact((Object) mc);
				boolean swingInProgress = (boolean) this.bc.mcIsSwingInProgress.invokeExact((Object) mc);
				if (swingInProgress || upswingTicks > 0) {
					out.attackActive = true;
					out.inUpswing = upswingTicks > 0;
					mcUpswingResolved = true;
				}
				attackHand = this.bc.mcGetCurrentAttackHand.invokeExact((Object) mc);
			}
			if (attackHand == null && this.bc.playerBetterCombatClass.isInstance(avatar)) {
				attackHand = this.bc.playerGetCurrentAttack.invokeExact((Object) avatar);
			}

			if (attackHand != null) {
				out.attackIsOffHand = (boolean) this.bc.handIsOffHand.invokeExact(attackHand);
				double upswingRate = (double) this.bc.handUpswingRate.invokeExact(attackHand);
				if (Double.isFinite(upswingRate) && upswingRate > 0.0 && upswingRate <= 1.0) {
					out.attackUpswingRate = (float) upswingRate;
				}
				Object attrs = this.bc.handAttributes.invokeExact(attackHand);
				if (attrs != null) {
					out.attackIsTwoHanded = (boolean) this.bc.weaponIsTwoHanded.invokeExact(attrs);
				}
				Object attack = this.bc.handAttack.invokeExact(attackHand);
				if (attack != null) {
					Object shape = this.bc.attackHitbox.invokeExact(attack);
					if (shape == this.bc.hitboxHorizontal) {
						out.attackHitboxShape = BetterCombatSnapshot.HITBOX_HORIZONTAL;
					} else if (shape == this.bc.hitboxVertical) {
						out.attackHitboxShape = BetterCombatSnapshot.HITBOX_VERTICAL;
					} else if (shape == this.bc.hitboxForward) {
						out.attackHitboxShape = BetterCombatSnapshot.HITBOX_FORWARD;
					}
					if (out.attackUpswingRate <= 0.0f) {
						double rawUp = (double) this.bc.attackUpswing.invokeExact(attack);
						if (Double.isFinite(rawUp) && rawUp > 0.0 && rawUp <= 1.0) {
							out.attackUpswingRate = (float) rawUp;
						}
					}
				}
			} else if (mainHandTwoHanded) {
				out.attackIsTwoHanded = true;
			}

			// Estimate attack duration in seconds from animation length & speed modifier
			if (attackAnimLength > 0.5f) {
				out.attackDurationSeconds = clamp((attackAnimLength / 20.0f) / attackSpeed, 0.15f, 2.5f);
			} else {
				out.attackDurationSeconds = out.attackIsTwoHanded ? 0.75f : 0.45f;
			}

			// Fallback upswing detection for RemotePlayer (or when MC upswingTicks is unavailable)
			if (out.attackActive && !mcUpswingResolved && attackAnimLength > 1.0f) {
				float upswingEndTick = attackAnimLength * clamp(out.attackUpswingRate, 0.10f, 0.85f);
				out.inUpswing = attackAnimTicks < upswingEndTick;
			}

			if (out.attackActive && out.attackIsTwoHanded) {
				out.twoHandedPoseWeight = Math.max(out.twoHandedPoseWeight, out.attackingWeight);
			}

			// Full-body regime: any animation driving legs (e.g. two_handed_spin or addon full-body animations)
			out.fullBodyWeight = Math.max(out.fullBodyWeight, Math.max(out.rightLegWeight, out.leftLegWeight));
		} catch (Throwable t) {
			if (t instanceof VirtualMachineError err) {
				throw err;
			}
			out.clear();
			this.degraded = true;
			BetterCombatCompatBridge.degradeToNoOp();
			HydrostatClient.LOGGER.warn(
				"[Hydrostat] Better Combat MethodHandle invocation failed; degrading compatibility bridge to NO_OP",
				t
			);
		}
	}

	private float sampleController(Avatar avatar, Identifier id, boolean isAttack, BetterCombatSnapshot out) throws Throwable {
		this.sampledTicks = 0.0f;
		this.sampledLength = 0.0f;
		this.sampledSpeed = 1.0f;
		this.sampledMirrored = false;

		Object ctrl = this.pal.getAnimationById.invokeExact((Object) avatar, id);
		if (ctrl == null || !this.pal.animControllerClass.isInstance(ctrl)) {
			return 0.0f;
		}
		if (!(boolean) this.pal.controllerIsActive.invokeExact(ctrl)) {
			return 0.0f;
		}
		Object queued = this.pal.controllerGetCurrent.invokeExact(ctrl);
		if (queued == null) {
			return 0.0f;
		}
		Object anim = this.pal.queuedAnimation.invokeExact(queued);
		if (anim == null) {
			return 0.0f;
		}
		float ticks = (float) this.pal.controllerGetTicks.invokeExact(ctrl);
		float length = (float) this.pal.animLength.invokeExact(anim);
		float fade = computeFade(queued, anim, ticks, length);
		if (fade <= 1.0e-4f) {
			return 0.0f;
		}

		boolean mirrored = false;
		if (isAttack && this.bc.attackStackClass.isInstance(ctrl)) {
			Object mirrorMod = this.bc.attackStackMirrorGetter.invokeExact(ctrl);
			if (mirrorMod != null) {
				mirrored = (boolean) this.pal.mirrorEnabledGetter.invokeExact(mirrorMod);
			}
			if (this.bc.speedFieldGetter != null) {
				Object speedMod = this.bc.attackStackSpeedGetter.invokeExact(ctrl);
				if (speedMod != null) {
					float sp = (float) this.bc.speedFieldGetter.invokeExact(speedMod);
					if (Float.isFinite(sp) && sp > 0.05f) {
						this.sampledSpeed = sp;
					}
				}
			}
		} else if (!isAttack && this.bc.poseStackClass.isInstance(ctrl)) {
			Object mirrorMod = this.bc.poseStackMirrorGetter.invokeExact(ctrl);
			if (mirrorMod != null) {
				mirrored = (boolean) this.pal.mirrorEnabledGetter.invokeExact(mirrorMod);
			}
		}

		this.sampledTicks = ticks;
		this.sampledLength = length;
		this.sampledMirrored = mirrored;
		accumulateBones(anim, fade, mirrored, out);
		return fade;
	}

	private float computeFade(Object queued, Object anim, float ticks, float length) throws Throwable {
		float fade = 1.0f;
		Object extraData = null;
		if ((boolean) this.pal.queuedHasBeginTick.invokeExact(queued)) {
			extraData = this.pal.animData.invokeExact(anim);
			Object beginObj = this.pal.extraDataGetNullable.invokeExact(extraData, KEY_BEGIN_TICK);
			if (beginObj instanceof Float beginTick && beginTick > 1.0e-4f && ticks < beginTick) {
				fade = Math.min(fade, clamp(ticks / beginTick, 0.0f, 1.0f));
			}
		}
		if ((boolean) this.pal.queuedHasEndTick.invokeExact(queued)) {
			if (extraData == null) {
				extraData = this.pal.animData.invokeExact(anim);
			}
			Object endObj = this.pal.extraDataGetNullable.invokeExact(extraData, KEY_END_TICK);
			if (endObj instanceof Float endTick && ticks >= endTick && length > endTick + 1.0e-4f) {
				fade = Math.min(fade, clamp(1.0f - (ticks - endTick) / (length - endTick), 0.0f, 1.0f));
			}
		}
		return fade;
	}

	private void accumulateBones(Object anim, float weight, boolean mirrored, BetterCombatSnapshot out) throws Throwable {
		Map<?, ?> bones = (Map<?, ?>) this.pal.animBoneAnimations.invokeExact(anim);
		if (bones == null || bones.isEmpty()) {
			return;
		}
		boolean rightArmHit = bones.containsKey(mirrored ? BONE_LEFT_ARM : BONE_RIGHT_ARM);
		boolean leftArmHit = bones.containsKey(mirrored ? BONE_RIGHT_ARM : BONE_LEFT_ARM);
		if (rightArmHit) {
			out.rightArmWeight = Math.max(out.rightArmWeight, weight);
		}
		if (leftArmHit) {
			out.leftArmWeight = Math.max(out.leftArmWeight, weight);
		}

		boolean rightLegHit = bones.containsKey(mirrored ? BONE_LEFT_LEG : BONE_RIGHT_LEG);
		boolean leftLegHit = bones.containsKey(mirrored ? BONE_RIGHT_LEG : BONE_LEFT_LEG);
		if (rightLegHit) {
			out.rightLegWeight = Math.max(out.rightLegWeight, weight);
		}
		if (leftLegHit) {
			out.leftLegWeight = Math.max(out.leftLegWeight, weight);
		}

		if (bones.containsKey(BONE_TORSO)) {
			out.bodyWeight = Math.max(out.bodyWeight, weight);
		}
		if (bones.containsKey(BONE_BODY)) {
			// PAL's "body" bone transforms the whole root/pelvis (e.g. full-body spins or flips)
			out.bodyWeight = Math.max(out.bodyWeight, weight);
			out.fullBodyWeight = Math.max(out.fullBodyWeight, weight);
		}
		if (bones.containsKey(BONE_HEAD)) {
			out.headWeight = Math.max(out.headWeight, weight);
		}
	}

	private static Object findEnumConstant(Class<?> enumClass, String name) {
		Object[] constants = enumClass.getEnumConstants();
		if (constants != null) {
			for (Object constant : constants) {
				if (constant instanceof Enum<?> e && name.equals(e.name())) {
					return constant;
				}
			}
		}
		return null;
	}

	private static float clamp(float value, float min, float max) {
		return HydrostatMath.clampFiniteMin(value, min, max);
	}

	private record PalHandles(
		Class<?> animatedAvatarClass,
		Class<?> animControllerClass,
		MethodHandle getAnimationById,
		MethodHandle controllerIsActive,
		MethodHandle controllerGetCurrent,
		MethodHandle controllerGetTicks,
		MethodHandle queuedAnimation,
		MethodHandle queuedHasBeginTick,
		MethodHandle queuedHasEndTick,
		MethodHandle animLength,
		MethodHandle animBoneAnimations,
		MethodHandle animData,
		MethodHandle extraDataGetNullable,
		MethodHandle mirrorEnabledGetter
	) {
		static PalHandles resolve(MethodHandles.Lookup lookup) throws ReflectiveOperationException {
			Class<?> animatedAvatarClass = Class.forName("com.zigythebird.playeranim.accessors.IAnimatedAvatar");
			Class<?> iAnimationClass = Class.forName("com.zigythebird.playeranimcore.animation.layered.IAnimation");
			Class<?> animControllerClass = Class.forName("com.zigythebird.playeranimcore.animation.AnimationController");
			Class<?> queuedAnimClass = Class.forName("com.zigythebird.playeranimcore.animation.QueuedAnimation");
			Class<?> animClass = Class.forName("com.zigythebird.playeranimcore.animation.Animation");
			Class<?> extraDataClass = Class.forName("com.zigythebird.playeranimcore.animation.ExtraAnimationData");
			Class<?> mirrorModClass = Class.forName("com.zigythebird.playeranimcore.animation.layered.modifier.MirrorModifier");

			MethodHandle getAnimationById = lookup.findVirtual(
				animatedAvatarClass, "playerAnimLib$getAnimation", MethodType.methodType(iAnimationClass, Identifier.class)
			).asType(MethodType.methodType(Object.class, Object.class, Identifier.class));
			MethodHandle controllerIsActive = lookup.findVirtual(
				animControllerClass, "isActive", MethodType.methodType(boolean.class)
			).asType(MethodType.methodType(boolean.class, Object.class));
			MethodHandle controllerGetCurrent = lookup.findVirtual(
				animControllerClass, "getCurrentAnimation", MethodType.methodType(queuedAnimClass)
			).asType(MethodType.methodType(Object.class, Object.class));
			MethodHandle controllerGetTicks = lookup.findVirtual(
				animControllerClass, "getAnimationTicks", MethodType.methodType(float.class)
			).asType(MethodType.methodType(float.class, Object.class));
			MethodHandle queuedAnimation = lookup.findVirtual(
				queuedAnimClass, "animation", MethodType.methodType(animClass)
			).asType(MethodType.methodType(Object.class, Object.class));
			MethodHandle queuedHasBeginTick = lookup.findVirtual(
				queuedAnimClass, "hasBeginTick", MethodType.methodType(boolean.class)
			).asType(MethodType.methodType(boolean.class, Object.class));
			MethodHandle queuedHasEndTick = lookup.findVirtual(
				queuedAnimClass, "hasEndTick", MethodType.methodType(boolean.class)
			).asType(MethodType.methodType(boolean.class, Object.class));
			MethodHandle animLength = lookup.findVirtual(
				animClass, "length", MethodType.methodType(float.class)
			).asType(MethodType.methodType(float.class, Object.class));
			MethodHandle animBoneAnimations = lookup.findVirtual(
				animClass, "boneAnimations", MethodType.methodType(Map.class)
			).asType(MethodType.methodType(Map.class, Object.class));
			MethodHandle animData = lookup.findVirtual(
				animClass, "data", MethodType.methodType(extraDataClass)
			).asType(MethodType.methodType(Object.class, Object.class));
			MethodHandle extraDataGetNullable = lookup.findVirtual(
				extraDataClass, "getNullable", MethodType.methodType(Object.class, String.class)
			).asType(MethodType.methodType(Object.class, Object.class, String.class));
			MethodHandle mirrorEnabledGetter = lookup.findGetter(
				mirrorModClass, "enabled", boolean.class
			).asType(MethodType.methodType(boolean.class, Object.class));

			return new PalHandles(
				animatedAvatarClass,
				animControllerClass,
				getAnimationById,
				controllerIsActive,
				controllerGetCurrent,
				controllerGetTicks,
				queuedAnimation,
				queuedHasBeginTick,
				queuedHasEndTick,
				animLength,
				animBoneAnimations,
				animData,
				extraDataGetNullable,
				mirrorEnabledGetter
			);
		}
	}

	private record BcAttackHandles(
		Class<?> attackStackClass,
		Class<?> poseStackClass,
		Class<?> playerBetterCombatClass,
		Class<?> mcBetterCombatClass,
		MethodHandle attackStackMirrorGetter,
		MethodHandle attackStackSpeedGetter,
		MethodHandle speedFieldGetter,
		MethodHandle poseStackMirrorGetter,
		MethodHandle playerGetCurrentAttack,
		MethodHandle handAttack,
		MethodHandle handAttributes,
		MethodHandle handIsOffHand,
		MethodHandle handUpswingRate,
		MethodHandle weaponIsTwoHanded,
		MethodHandle attackHitbox,
		MethodHandle attackUpswing,
		MethodHandle registryGetAttributes,
		MethodHandle mcGetUpswingTicks,
		MethodHandle mcIsSwingInProgress,
		MethodHandle mcGetCurrentAttackHand,
		Object hitboxHorizontal,
		Object hitboxVertical,
		Object hitboxForward
	) {
		static BcAttackHandles resolve(MethodHandles.Lookup lookup) throws ReflectiveOperationException {
			Class<?> mirrorModClass = Class.forName("com.zigythebird.playeranimcore.animation.layered.modifier.MirrorModifier");
			Class<?> speedModClass = Class.forName("com.zigythebird.playeranimcore.animation.layered.modifier.SpeedModifier");
			Class<?> attackStackClass = Class.forName("net.bettercombat.client.animation.AttackAnimationStack");
			Class<?> poseStackClass = Class.forName("net.bettercombat.client.animation.PoseAnimationStack");
			Class<?> transSpeedClass = Class.forName("net.bettercombat.client.animation.TransmissionSpeedModifier");
			Class<?> playerBcClass = Class.forName("net.bettercombat.api.EntityPlayer_BetterCombat");
			Class<?> mcBcClass = Class.forName("net.bettercombat.api.MinecraftClient_BetterCombat");
			Class<?> attackHandClass = Class.forName("net.bettercombat.api.AttackHand");
			Class<?> weaponAttrsClass = Class.forName("net.bettercombat.api.WeaponAttributes");
			Class<?> attackClass = Class.forName("net.bettercombat.api.WeaponAttributes$Attack");
			Class<?> hitboxEnumClass = Class.forName("net.bettercombat.api.WeaponAttributes$HitBoxShape");
			Class<?> weaponRegistryClass = Class.forName("net.bettercombat.logic.WeaponRegistry");

			MethodHandle attackStackMirrorGetter = lookup.findGetter(
				attackStackClass, "mirror", mirrorModClass
			).asType(MethodType.methodType(Object.class, Object.class));
			MethodHandle attackStackSpeedGetter = lookup.findGetter(
				attackStackClass, "speed", transSpeedClass
			).asType(MethodType.methodType(Object.class, Object.class));

			MethodHandle speedFieldGetter = null;
			try {
				speedFieldGetter = lookup.findGetter(speedModClass, "speed", float.class)
					.asType(MethodType.methodType(float.class, Object.class));
			} catch (ReflectiveOperationException ignored) {
				// Optional speed field; fallback duration remains safe
			}

			MethodHandle poseStackMirrorGetter = lookup.findGetter(
				poseStackClass, "mirror", mirrorModClass
			).asType(MethodType.methodType(Object.class, Object.class));
			MethodHandle playerGetCurrentAttack = lookup.findVirtual(
				playerBcClass, "getCurrentAttack", MethodType.methodType(attackHandClass)
			).asType(MethodType.methodType(Object.class, Object.class));
			MethodHandle handAttack = lookup.findVirtual(
				attackHandClass, "attack", MethodType.methodType(attackClass)
			).asType(MethodType.methodType(Object.class, Object.class));
			MethodHandle handAttributes = lookup.findVirtual(
				attackHandClass, "attributes", MethodType.methodType(weaponAttrsClass)
			).asType(MethodType.methodType(Object.class, Object.class));
			MethodHandle handIsOffHand = lookup.findVirtual(
				attackHandClass, "isOffHand", MethodType.methodType(boolean.class)
			).asType(MethodType.methodType(boolean.class, Object.class));
			MethodHandle handUpswingRate = lookup.findVirtual(
				attackHandClass, "upswingRate", MethodType.methodType(double.class)
			).asType(MethodType.methodType(double.class, Object.class));
			MethodHandle weaponIsTwoHanded = lookup.findVirtual(
				weaponAttrsClass, "isTwoHanded", MethodType.methodType(boolean.class)
			).asType(MethodType.methodType(boolean.class, Object.class));
			MethodHandle attackHitbox = lookup.findVirtual(
				attackClass, "hitbox", MethodType.methodType(hitboxEnumClass)
			).asType(MethodType.methodType(Object.class, Object.class));
			MethodHandle attackUpswing = lookup.findVirtual(
				attackClass, "upswing", MethodType.methodType(double.class)
			).asType(MethodType.methodType(double.class, Object.class));
			MethodHandle registryGetAttributes = lookup.findStatic(
				weaponRegistryClass, "getAttributes", MethodType.methodType(weaponAttrsClass, ItemStack.class)
			).asType(MethodType.methodType(Object.class, ItemStack.class));
			MethodHandle mcGetUpswingTicks = lookup.findVirtual(
				mcBcClass, "getUpswingTicks", MethodType.methodType(int.class)
			).asType(MethodType.methodType(int.class, Object.class));
			MethodHandle mcIsSwingInProgress = lookup.findVirtual(
				mcBcClass, "isWeaponSwingInProgress", MethodType.methodType(boolean.class)
			).asType(MethodType.methodType(boolean.class, Object.class));
			MethodHandle mcGetCurrentAttackHand = lookup.findVirtual(
				mcBcClass, "getCurrentAttackHand", MethodType.methodType(attackHandClass)
			).asType(MethodType.methodType(Object.class, Object.class));

			return new BcAttackHandles(
				attackStackClass,
				poseStackClass,
				playerBcClass,
				mcBcClass,
				attackStackMirrorGetter,
				attackStackSpeedGetter,
				speedFieldGetter,
				poseStackMirrorGetter,
				playerGetCurrentAttack,
				handAttack,
				handAttributes,
				handIsOffHand,
				handUpswingRate,
				weaponIsTwoHanded,
				attackHitbox,
				attackUpswing,
				registryGetAttributes,
				mcGetUpswingTicks,
				mcIsSwingInProgress,
				mcGetCurrentAttackHand,
				findEnumConstant(hitboxEnumClass, "HORIZONTAL_PLANE"),
				findEnumConstant(hitboxEnumClass, "VERTICAL_PLANE"),
				findEnumConstant(hitboxEnumClass, "FORWARD_BOX")
			);
		}
	}
}
