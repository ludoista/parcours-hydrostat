package dev.ludoista.hydrostat.client.compat.bettercombat;

import dev.ludoista.hydrostat.client.HydrostatClient;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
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

	// Verified class references for fast instanceof checks
	private final Class<?> animatedAvatarClass;
	private final Class<?> animControllerClass;
	private final Class<?> attackStackClass;
	private final Class<?> poseStackClass;
	private final Class<?> playerBetterCombatClass;
	private final Class<?> mcBetterCombatClass;

	// PAL MethodHandles (erased to Object/primitives for zero-alloc invokeExact)
	private final MethodHandle getAnimationById;        // (Object, Identifier) -> Object
	private final MethodHandle controllerIsActive;      // (Object) -> boolean
	private final MethodHandle controllerGetCurrent;    // (Object) -> Object (QueuedAnimation)
	private final MethodHandle controllerGetTicks;      // (Object) -> float
	private final MethodHandle queuedAnimation;         // (Object) -> Object (Animation)
	private final MethodHandle queuedHasBeginTick;      // (Object) -> boolean
	private final MethodHandle queuedHasEndTick;        // (Object) -> boolean
	private final MethodHandle animLength;              // (Object) -> float
	private final MethodHandle animBoneAnimations;      // (Object) -> Map
	private final MethodHandle animData;                // (Object) -> Object (ExtraAnimationData)
	private final MethodHandle extraDataGetNullable;    // (Object, String) -> Object
	private final MethodHandle mirrorEnabledGetter;     // (Object) -> boolean

	// Better Combat stack & metadata MethodHandles
	private final MethodHandle attackStackMirrorGetter; // (Object) -> Object (MirrorModifier)
	private final MethodHandle attackStackSpeedGetter;  // (Object) -> Object (TransmissionSpeedModifier)
	private final MethodHandle speedFieldGetter;        // (Object) -> float (nullable fallback)
	private final MethodHandle poseStackMirrorGetter;   // (Object) -> Object (MirrorModifier)

	private final MethodHandle playerGetCurrentAttack;  // (Object) -> Object (AttackHand)
	private final MethodHandle handAttack;              // (Object) -> Object (WeaponAttributes$Attack)
	private final MethodHandle handAttributes;          // (Object) -> Object (WeaponAttributes)
	private final MethodHandle handIsOffHand;           // (Object) -> boolean
	private final MethodHandle handUpswingRate;         // (Object) -> double
	private final MethodHandle weaponIsTwoHanded;       // (Object) -> boolean
	private final MethodHandle attackHitbox;            // (Object) -> Object (HitBoxShape)
	private final MethodHandle attackUpswing;           // (Object) -> double
	private final MethodHandle registryGetAttributes;   // (ItemStack) -> Object (WeaponAttributes)

	private final MethodHandle mcGetUpswingTicks;       // (Object) -> int
	private final MethodHandle mcIsSwingInProgress;     // (Object) -> boolean
	private final MethodHandle mcGetCurrentAttackHand;  // (Object) -> Object (AttackHand)

	// Enum constants for fast identity comparison (no String allocation)
	private final Object hitboxHorizontal;
	private final Object hitboxVertical;
	private final Object hitboxForward;

	private boolean loggedRuntimeError;

	private BetterCombatPalCompat(
		Class<?> animatedAvatarClass,
		Class<?> animControllerClass,
		Class<?> attackStackClass,
		Class<?> poseStackClass,
		Class<?> playerBetterCombatClass,
		Class<?> mcBetterCombatClass,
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
		MethodHandle mirrorEnabledGetter,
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
		this.animatedAvatarClass = animatedAvatarClass;
		this.animControllerClass = animControllerClass;
		this.attackStackClass = attackStackClass;
		this.poseStackClass = poseStackClass;
		this.playerBetterCombatClass = playerBetterCombatClass;
		this.mcBetterCombatClass = mcBetterCombatClass;
		this.getAnimationById = getAnimationById;
		this.controllerIsActive = controllerIsActive;
		this.controllerGetCurrent = controllerGetCurrent;
		this.controllerGetTicks = controllerGetTicks;
		this.queuedAnimation = queuedAnimation;
		this.queuedHasBeginTick = queuedHasBeginTick;
		this.queuedHasEndTick = queuedHasEndTick;
		this.animLength = animLength;
		this.animBoneAnimations = animBoneAnimations;
		this.animData = animData;
		this.extraDataGetNullable = extraDataGetNullable;
		this.mirrorEnabledGetter = mirrorEnabledGetter;
		this.attackStackMirrorGetter = attackStackMirrorGetter;
		this.attackStackSpeedGetter = attackStackSpeedGetter;
		this.speedFieldGetter = speedFieldGetter;
		this.poseStackMirrorGetter = poseStackMirrorGetter;
		this.playerGetCurrentAttack = playerGetCurrentAttack;
		this.handAttack = handAttack;
		this.handAttributes = handAttributes;
		this.handIsOffHand = handIsOffHand;
		this.handUpswingRate = handUpswingRate;
		this.weaponIsTwoHanded = weaponIsTwoHanded;
		this.attackHitbox = attackHitbox;
		this.attackUpswing = attackUpswing;
		this.registryGetAttributes = registryGetAttributes;
		this.mcGetUpswingTicks = mcGetUpswingTicks;
		this.mcIsSwingInProgress = mcIsSwingInProgress;
		this.mcGetCurrentAttackHand = mcGetCurrentAttackHand;
		this.hitboxHorizontal = hitboxHorizontal;
		this.hitboxVertical = hitboxVertical;
		this.hitboxForward = hitboxForward;
	}

	static BetterCombatCompat tryCreate() {
		try {
			MethodHandles.Lookup lookup = MethodHandles.publicLookup();

			Class<?> animatedAvatarClass = Class.forName("com.zigythebird.playeranim.accessors.IAnimatedAvatar");
			Class<?> iAnimationClass = Class.forName("com.zigythebird.playeranimcore.animation.layered.IAnimation");
			Class<?> animControllerClass = Class.forName("com.zigythebird.playeranimcore.animation.AnimationController");
			Class<?> queuedAnimClass = Class.forName("com.zigythebird.playeranimcore.animation.QueuedAnimation");
			Class<?> animClass = Class.forName("com.zigythebird.playeranimcore.animation.Animation");
			Class<?> extraDataClass = Class.forName("com.zigythebird.playeranimcore.animation.ExtraAnimationData");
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

			Object hitboxHorizontal = findEnumConstant(hitboxEnumClass, "HORIZONTAL_PLANE");
			Object hitboxVertical = findEnumConstant(hitboxEnumClass, "VERTICAL_PLANE");
			Object hitboxForward = findEnumConstant(hitboxEnumClass, "FORWARD_BOX");

			HydrostatClient.LOGGER.info("[Hydrostat] Better Combat + PlayerAnimationLib detected: enabling universal per-bone compatibility & combat synergy");
			return new BetterCombatPalCompat(
				animatedAvatarClass,
				animControllerClass,
				attackStackClass,
				poseStackClass,
				playerBcClass,
				mcBcClass,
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
				mirrorEnabledGetter,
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
				hitboxHorizontal,
				hitboxVertical,
				hitboxForward
			);
		} catch (Throwable t) {
			HydrostatClient.LOGGER.warn("[Hydrostat] Better Combat detected but failed to bind PAL/BC MethodHandles; falling back to NO_OP", t);
			return NO_OP;
		}
	}

	@Override
	public boolean isAvailable() {
		return true;
	}

	@Override
	public void sample(Avatar avatar, AvatarRenderState renderState, BetterCombatSnapshot out) {
		out.clear();
		if (avatar == null || !this.animatedAvatarClass.isInstance(avatar)) {
			return;
		}

		try {
			// 1. Sample pose stacks (main/off hand body + item channels)
			float poseWeight = 0.0f;
			poseWeight = Math.max(poseWeight, samplePoseStack(avatar, POSE_MAIN_BODY_ID, out));
			poseWeight = Math.max(poseWeight, samplePoseStack(avatar, POSE_MAIN_ITEM_ID, out));
			poseWeight = Math.max(poseWeight, samplePoseStack(avatar, POSE_OFF_BODY_ID, out));
			poseWeight = Math.max(poseWeight, samplePoseStack(avatar, POSE_OFF_ITEM_ID, out));

			// Detect two-handed weapon grip from WeaponRegistry OR both-arm pose ownership
			boolean mainHandTwoHanded = false;
			ItemStack mainStack = avatar.getMainHandItem();
			if (!mainStack.isEmpty()) {
				Object attrs = this.registryGetAttributes.invokeExact(mainStack);
				if (attrs != null) {
					mainHandTwoHanded = (boolean) this.weaponIsTwoHanded.invokeExact(attrs);
				}
			}
			float bothArmPose = Math.min(out.rightArmWeight, out.leftArmWeight);
			if (mainHandTwoHanded && poseWeight > 0.01f) {
				out.twoHandedPoseWeight = Math.max(poseWeight, bothArmPose);
			} else {
				out.twoHandedPoseWeight = bothArmPose;
			}

			// 2. Sample attack stack
			Object attackCtrl = this.getAnimationById.invokeExact((Object) avatar, ATTACK_ID);
			float attackAnimTicks = 0.0f;
			float attackAnimLength = 0.0f;
			float attackSpeed = 1.0f;
			if (attackCtrl != null && this.animControllerClass.isInstance(attackCtrl)
				&& (boolean) this.controllerIsActive.invokeExact(attackCtrl)) {
				Object queued = this.controllerGetCurrent.invokeExact(attackCtrl);
				if (queued != null) {
					Object anim = this.queuedAnimation.invokeExact(queued);
					if (anim != null) {
						attackAnimTicks = (float) this.controllerGetTicks.invokeExact(attackCtrl);
						attackAnimLength = (float) this.animLength.invokeExact(anim);
						float fade = computeFade(queued, anim, attackAnimTicks, attackAnimLength);
						if (fade > 1.0e-4f) {
							boolean mirrored = false;
							if (this.attackStackClass.isInstance(attackCtrl)) {
								Object mirrorMod = this.attackStackMirrorGetter.invokeExact(attackCtrl);
								if (mirrorMod != null) {
									mirrored = (boolean) this.mirrorEnabledGetter.invokeExact(mirrorMod);
								}
								if (this.speedFieldGetter != null) {
									Object speedMod = this.attackStackSpeedGetter.invokeExact(attackCtrl);
									if (speedMod != null) {
										float sp = (float) this.speedFieldGetter.invokeExact(speedMod);
										if (Float.isFinite(sp) && sp > 0.05f) {
											attackSpeed = sp;
										}
									}
								}
							}
							out.attackMirrored = mirrored;
							out.attackingWeight = fade;
							out.attackActive = true;
							accumulateBones(anim, fade, mirrored, out);
						}
					}
				}
			}

			// 3. Read WeaponAttributes.Attack metadata & upswing state (LocalPlayer + RemotePlayer)
			Minecraft mc = Minecraft.getInstance();
			boolean isLocalPlayer = mc != null && avatar == mc.player;
			Object attackHand = null;
			boolean mcUpswingResolved = false;

			if (isLocalPlayer && this.mcBetterCombatClass.isInstance(mc)) {
				int upswingTicks = (int) this.mcGetUpswingTicks.invokeExact((Object) mc);
				boolean swingInProgress = (boolean) this.mcIsSwingInProgress.invokeExact((Object) mc);
				if (swingInProgress || upswingTicks > 0) {
					out.attackActive = true;
					out.inUpswing = upswingTicks > 0;
					mcUpswingResolved = true;
				}
				attackHand = this.mcGetCurrentAttackHand.invokeExact((Object) mc);
			}
			if (attackHand == null && this.playerBetterCombatClass.isInstance(avatar)) {
				attackHand = this.playerGetCurrentAttack.invokeExact((Object) avatar);
			}

			if (attackHand != null) {
				out.attackIsOffHand = (boolean) this.handIsOffHand.invokeExact(attackHand);
				double upswingRate = (double) this.handUpswingRate.invokeExact(attackHand);
				if (Double.isFinite(upswingRate) && upswingRate > 0.0 && upswingRate <= 1.0) {
					out.attackUpswingRate = (float) upswingRate;
				}
				Object attrs = this.handAttributes.invokeExact(attackHand);
				if (attrs != null) {
					out.attackIsTwoHanded = (boolean) this.weaponIsTwoHanded.invokeExact(attrs);
				}
				Object attack = this.handAttack.invokeExact(attackHand);
				if (attack != null) {
					Object shape = this.attackHitbox.invokeExact(attack);
					if (shape == this.hitboxHorizontal) {
						out.attackHitboxShape = BetterCombatSnapshot.HITBOX_HORIZONTAL;
					} else if (shape == this.hitboxVertical) {
						out.attackHitboxShape = BetterCombatSnapshot.HITBOX_VERTICAL;
					} else if (shape == this.hitboxForward) {
						out.attackHitboxShape = BetterCombatSnapshot.HITBOX_FORWARD;
					}
					if (out.attackUpswingRate <= 0.0f) {
						double rawUp = (double) this.attackUpswing.invokeExact(attack);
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
			out.clear();
			if (!this.loggedRuntimeError) {
				this.loggedRuntimeError = true;
				HydrostatClient.LOGGER.warn("[Hydrostat] Error sampling Better Combat state; suppressing further errors", t);
			}
		}
	}

	private float samplePoseStack(Avatar avatar, Identifier id, BetterCombatSnapshot out) throws Throwable {
		Object ctrl = this.getAnimationById.invokeExact((Object) avatar, id);
		if (ctrl == null || !this.animControllerClass.isInstance(ctrl)) {
			return 0.0f;
		}
		if (!(boolean) this.controllerIsActive.invokeExact(ctrl)) {
			return 0.0f;
		}
		Object queued = this.controllerGetCurrent.invokeExact(ctrl);
		if (queued == null) {
			return 0.0f;
		}
		Object anim = this.queuedAnimation.invokeExact(queued);
		if (anim == null) {
			return 0.0f;
		}
		float ticks = (float) this.controllerGetTicks.invokeExact(ctrl);
		float length = (float) this.animLength.invokeExact(anim);
		float fade = computeFade(queued, anim, ticks, length);
		if (fade <= 1.0e-4f) {
			return 0.0f;
		}
		boolean mirrored = false;
		if (this.poseStackClass.isInstance(ctrl)) {
			Object mirrorMod = this.poseStackMirrorGetter.invokeExact(ctrl);
			if (mirrorMod != null) {
				mirrored = (boolean) this.mirrorEnabledGetter.invokeExact(mirrorMod);
			}
		}
		accumulateBones(anim, fade, mirrored, out);
		return fade;
	}

	private float computeFade(Object queued, Object anim, float ticks, float length) throws Throwable {
		float fade = 1.0f;
		Object extraData = null;
		if ((boolean) this.queuedHasBeginTick.invokeExact(queued)) {
			extraData = this.animData.invokeExact(anim);
			Object beginObj = this.extraDataGetNullable.invokeExact(extraData, KEY_BEGIN_TICK);
			if (beginObj instanceof Float beginTick && beginTick > 1.0e-4f && ticks < beginTick) {
				fade = Math.min(fade, clamp(ticks / beginTick, 0.0f, 1.0f));
			}
		}
		if ((boolean) this.queuedHasEndTick.invokeExact(queued)) {
			if (extraData == null) {
				extraData = this.animData.invokeExact(anim);
			}
			Object endObj = this.extraDataGetNullable.invokeExact(extraData, KEY_END_TICK);
			if (endObj instanceof Float endTick && ticks >= endTick && length > endTick + 1.0e-4f) {
				fade = Math.min(fade, clamp(1.0f - (ticks - endTick) / (length - endTick), 0.0f, 1.0f));
			}
		}
		return fade;
	}

	private void accumulateBones(Object anim, float weight, boolean mirrored, BetterCombatSnapshot out) throws Throwable {
		Map<?, ?> bones = (Map<?, ?>) this.animBoneAnimations.invokeExact(anim);
		if (bones == null || bones.isEmpty()) {
			return;
		}
		if (bones.containsKey(BONE_RIGHT_ARM)) {
			if (mirrored) {
				out.leftArmWeight = Math.max(out.leftArmWeight, weight);
			} else {
				out.rightArmWeight = Math.max(out.rightArmWeight, weight);
			}
		}
		if (bones.containsKey(BONE_LEFT_ARM)) {
			if (mirrored) {
				out.rightArmWeight = Math.max(out.rightArmWeight, weight);
			} else {
				out.leftArmWeight = Math.max(out.leftArmWeight, weight);
			}
		}
		if (bones.containsKey(BONE_RIGHT_LEG)) {
			if (mirrored) {
				out.leftLegWeight = Math.max(out.leftLegWeight, weight);
			} else {
				out.rightLegWeight = Math.max(out.rightLegWeight, weight);
			}
		}
		if (bones.containsKey(BONE_LEFT_LEG)) {
			if (mirrored) {
				out.rightLegWeight = Math.max(out.rightLegWeight, weight);
			} else {
				out.leftLegWeight = Math.max(out.leftLegWeight, weight);
			}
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
		if (!Float.isFinite(value)) {
			return min;
		}
		return value < min ? min : (value > max ? max : value);
	}
}
