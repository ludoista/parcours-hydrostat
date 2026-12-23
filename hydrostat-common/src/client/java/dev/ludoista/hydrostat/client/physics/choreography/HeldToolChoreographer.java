package dev.ludoista.hydrostat.client.physics.choreography;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SwingAnimationType;
import dev.ludoista.hydrostat.client.physics.math.HydrostatMath;
import dev.ludoista.hydrostat.client.physics.math.MuscleJoint;

/**
 * Zero-allocation held-tool &amp; weapon procedural choreographer.
 * Models physical weight, sprint carry stabilization (trailing blades/axes/polearms behind the hip),
 * active fishing-rod stance, raised torch/lantern carry, torso counterweight pull (yaw/roll/pitch),
 * distinct per-tool biomechanical swing animations (sword alternating slashes, axe heavy chop,
 * mace overhead slam, pickaxe mining strike, shovel scoop-and-flick, hoe rake-pull, polearm linear thrust,
 * fishing rod whip-cast), and look-directed procedural block placement.
 */
public final class HeldToolChoreographer {
	public static final int CAT_NONE = 0;
	public static final int CAT_LIGHT = 1;
	public static final int CAT_SWORD = 2;
	public static final int CAT_AXE = 3;
	public static final int CAT_PICKAXE = 4;
	public static final int CAT_POLEARM = 5;
	public static final int CAT_FISHING_ROD = 6;
	public static final int CAT_TORCH_LANTERN = 7;
	public static final int CAT_UTILITY = 8;
	public static final int CAT_SHIELD = 9;
	public static final int CAT_LOCKED = 10;
	public static final int CAT_MACE = 11;
	public static final int CAT_SHOVEL = 12;
	public static final int CAT_HOE = 13;
	public static final int CAT_BLOCK = 14;

	public static final float VANILLA_ITEM_HOLD_LIFT = Mth.PI / 10.0f;

	// Per-arm resolved posture outputs (zero allocation)
	public float rightArmXRot;
	public float rightArmYRot;
	public float rightArmZRot;
	public float rightArmXOff;
	public float rightArmZOff;
	public float rightLiftCancel;

	public float leftArmXRot;
	public float leftArmYRot;
	public float leftArmZRot;
	public float leftArmXOff;
	public float leftArmZOff;
	public float leftLiftCancel;

	// Weight, action & interaction torso/head coupling outputs
	public float torsoPitchBonus;
	public float torsoYawBonus;
	public float torsoRollBonus;
	public float torsoSquashBonus;
	public float torsoZOffBonus;
	public float headPitchBonus;
	public float headRollBonus;

	// One-frame spring impulses on fresh swing initiation or charge release (bow/trident/spear)
	public float swingPitchImpulse;
	public float swingYawImpulse;
	public float swingRollImpulse;

	// Track previous use-item state for clean release follow-through impulses & continuous procedural action sequencer
	private ItemUseAnimation prevUseAnim = ItemUseAnimation.NONE;
	private float prevUseTicks;
	private HumanoidArm prevUseArm;
	private boolean swordComboBackhand;

	// Continuous procedural swing/action state (outlives Vanilla's abrupt 6-tick swing for natural follow-through & chaining)
	private boolean actionActive;
	private float actionTime;
	private float actionDuration = 0.52f;
	private int actionCategory = CAT_NONE;
	private HumanoidArm actionArm;
	private boolean actionBlockPlace;
	private boolean actionTargetingMob;
	private boolean actionTargetingBlock;
	private float actionImpactWeight = 1.0f;
	private float timeSinceLastSwing = 99.0f;
	private boolean actionChained;

	public void reset() {
		this.prevUseAnim = ItemUseAnimation.NONE;
		this.prevUseTicks = 0.0f;
		this.prevUseArm = null;
		this.swordComboBackhand = false;
		this.actionActive = false;
		this.actionTime = 0.0f;
		this.actionDuration = 0.52f;
		this.actionCategory = CAT_NONE;
		this.actionArm = null;
		this.actionBlockPlace = false;
		this.actionTargetingMob = false;
		this.actionTargetingBlock = false;
		this.actionImpactWeight = 1.0f;
		this.timeSinceLastSwing = 99.0f;
		this.actionChained = false;
	}

	public boolean isActionActive(HumanoidArm arm) {
		return this.actionActive && this.actionArm == arm;
	}

	/**
	 * Classifies the held item/pose on {@code arm} without heap allocations.
	 */
	public static int classifyArm(
		Avatar avatar,
		HumanoidModel.ArmPose pose,
		HumanoidModel.ArmPose otherPose,
		HumanoidArm mainArm,
		HumanoidArm usingArm,
		HumanoidArm swingArm,
		HumanoidArm arm
	) {
		if (otherPose != null && (otherPose.isTwoHanded() || otherPose.affectsOffhandPose())) {
			return CAT_LOCKED;
		}
		if (usingArm == arm || swingArm == arm) {
			return CAT_LOCKED;
		}
		if (pose == HumanoidModel.ArmPose.EMPTY || pose == null) {
			return CAT_NONE;
		}
		if (pose != HumanoidModel.ArmPose.ITEM) {
			// BOW_AND_ARROW, CROSSBOW_HOLD, CROSSBOW_CHARGE, BLOCK, THROW_TRIDENT, SPYGLASS, TOOT_HORN, BRUSH, SPEAR
			return CAT_LOCKED;
		}
		if (avatar == null) {
			return CAT_LIGHT;
		}
		ItemStack stack = (arm == mainArm) ? avatar.getMainHandItem() : avatar.getOffhandItem();
		if (stack == null || stack.isEmpty()) {
			return CAT_NONE;
		}
		return classifyItemStack(stack);
	}

	/**
	 * Classifies an {@link ItemStack} into its physical weight/posture family (pure helper, also used for swing weight).
	 */
	public static int classifyItemStack(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return CAT_NONE;
		}
		if (stack.is(Items.SHIELD)) {
			return CAT_SHIELD;
		}
		if (stack.is(ItemTags.SWORDS)) {
			return CAT_SWORD;
		}
		if (stack.is(ItemTags.MACE_ENCHANTABLE) || stack.is(Items.MACE)) {
			return CAT_MACE;
		}
		if (stack.is(ItemTags.AXES)) {
			return CAT_AXE;
		}
		if (stack.is(ItemTags.PICKAXES)) {
			return CAT_PICKAXE;
		}
		if (stack.is(ItemTags.SHOVELS)) {
			return CAT_SHOVEL;
		}
		if (stack.is(ItemTags.HOES)) {
			return CAT_HOE;
		}
		if (stack.is(Items.TRIDENT) || stack.is(ItemTags.SPEARS)) {
			return CAT_POLEARM;
		}
		if (stack.is(Items.FISHING_ROD) || stack.is(Items.CARROT_ON_A_STICK) || stack.is(Items.WARPED_FUNGUS_ON_A_STICK)) {
			return CAT_FISHING_ROD;
		}
		if (stack.is(Items.TORCH) || stack.is(Items.SOUL_TORCH) || stack.is(Items.LANTERN) || stack.is(Items.SOUL_LANTERN)) {
			return CAT_TORCH_LANTERN;
		}
		if (stack.is(Items.SHEARS) || stack.is(Items.FLINT_AND_STEEL) || stack.is(Items.BRUSH)) {
			return CAT_UTILITY;
		}
		if (stack.getItem() instanceof BlockItem) {
			return CAT_BLOCK;
		}
		return CAT_LIGHT;
	}

	public static float getProceduralWeight(int category) {
		return switch (category) {
			case CAT_NONE -> 1.0f;
			case CAT_LIGHT, CAT_BLOCK -> 0.94f;
			case CAT_UTILITY -> 0.82f;
			case CAT_SWORD, CAT_PICKAXE, CAT_SHOVEL, CAT_HOE, CAT_AXE, CAT_MACE, CAT_POLEARM, CAT_FISHING_ROD, CAT_TORCH_LANTERN -> 1.0f;
			case CAT_SHIELD -> 0.35f;
			default -> 0.0f;
		};
	}

	public static float getInertiaWeight(int category, boolean isSwingingThisArm) {
		if (category == CAT_LOCKED) {
			return isSwingingThisArm ? 0.12f : 0.0f;
		}
		return switch (category) {
			case CAT_NONE -> 1.0f;
			case CAT_LIGHT -> 0.90f;
			case CAT_BLOCK -> 0.82f;
			case CAT_UTILITY -> 0.80f;
			case CAT_SWORD -> 0.65f;
			case CAT_PICKAXE, CAT_SHOVEL, CAT_HOE -> 0.62f;
			case CAT_AXE, CAT_MACE -> 0.55f;
			case CAT_POLEARM -> 0.50f;
			case CAT_FISHING_ROD -> 0.55f;
			case CAT_TORCH_LANTERN -> 0.35f;
			case CAT_SHIELD -> 0.30f;
			default -> 0.0f;
		};
	}

	public static boolean isFishingActive(Avatar avatar) {
		return avatar instanceof Player player && player.fishing != null;
	}

	// Pre-allocated scratch for active procedural action keyframes (zero-allocation)
	private float actArmX;
	private float actArmY;
	private float actArmZ;
	private float actArmXOff;
	private float actArmZOff;
	private float actTorsoPitch;
	private float actTorsoYaw;
	private float actTorsoRoll;
	private float actTorsoZOff;
	private float actTorsoSquash;

	/**
	 * Reusable zero-allocation input container for {@link #evaluate(EvalInput)}.
	 */
	public static final class EvalInput {
		public int rightCat;
		public int leftCat;
		public int rightRawItemCat;
		public int leftRawItemCat;
		public boolean rightIsItemPose;
		public boolean leftIsItemPose;
		public float rightFreeWeight;
		public float leftFreeWeight;
		public float baseRightXRot;
		public float baseRightYRot;
		public float baseRightZRot;
		public float baseRightXOff;
		public float baseRightZOff;
		public float baseLeftXRot;
		public float baseLeftYRot;
		public float baseLeftZRot;
		public float baseLeftXOff;
		public float baseLeftZOff;
		public float walkBlend;
		public float sprintBlend;
		public float idleWeight;
		public float groundedActive;
		public float simTime;
		public float gaitPhaseRad;
		public boolean fishingCast;
		public HumanoidArm mainArm;
		public HumanoidArm swingArm;
		public boolean isNewSwing;
		public SwingAnimationType swingType;
		public HumanoidArm usingArm;
		public ItemUseAnimation useAnim;
		public float useTicks;
		public float targetImpactWeight;
		public boolean targetingMob;
		public boolean targetingBlock;
		public float lookPitchRad;
		public float headYawRelRad;
		public float dt;
	}

	public void evaluate(EvalInput in) {
		evaluate(
			in.rightCat, in.leftCat, in.rightRawItemCat, in.leftRawItemCat,
			in.rightIsItemPose, in.leftIsItemPose, in.rightFreeWeight, in.leftFreeWeight,
			in.baseRightXRot, in.baseRightYRot, in.baseRightZRot, in.baseRightXOff, in.baseRightZOff,
			in.baseLeftXRot, in.baseLeftYRot, in.baseLeftZRot, in.baseLeftXOff, in.baseLeftZOff,
			in.walkBlend, in.sprintBlend, in.idleWeight, in.groundedActive,
			in.simTime, in.gaitPhaseRad, in.fishingCast,
			in.mainArm, in.swingArm, in.isNewSwing, in.swingType,
			in.usingArm, in.useAnim, in.useTicks, in.targetImpactWeight, in.targetingMob, in.targetingBlock,
			in.lookPitchRad, in.headYawRelRad, in.dt
		);
	}

	/**
	 * Applies tool-specific arm shaping, sprint trailing stabilization, idle/walk weight,
	 * torso counterweight pull, and weighty melee/mining swing dynamics.
	 */
	public void evaluate(
		int rightCat,
		int leftCat,
		int rightRawItemCat,
		int leftRawItemCat,
		boolean rightIsItemPose,
		boolean leftIsItemPose,
		float rightFreeWeight,
		float leftFreeWeight,
		float baseRightXRot,
		float baseRightYRot,
		float baseRightZRot,
		float baseRightXOff,
		float baseRightZOff,
		float baseLeftXRot,
		float baseLeftYRot,
		float baseLeftZRot,
		float baseLeftXOff,
		float baseLeftZOff,
		float walkBlend,
		float sprintBlend,
		float idleWeight,
		float groundedActive,
		float simTime,
		float gaitPhaseRad,
		boolean fishingCast,
		HumanoidArm mainArm,
		HumanoidArm swingArm,
		boolean isNewSwing,
		SwingAnimationType swingType,
		HumanoidArm usingArm,
		ItemUseAnimation useAnim,
		float useTicks,
		float targetImpactWeight,
		boolean targetingMob,
		boolean targetingBlock,
		float lookPitchRad,
		float headYawRelRad,
		float dt
	) {
		this.rightArmXRot = baseRightXRot;
		this.rightArmYRot = baseRightYRot;
		this.rightArmZRot = baseRightZRot;
		this.rightArmXOff = baseRightXOff;
		this.rightArmZOff = baseRightZOff;
		this.rightLiftCancel = 0.0f;

		this.leftArmXRot = baseLeftXRot;
		this.leftArmYRot = baseLeftYRot;
		this.leftArmZRot = baseLeftZRot;
		this.leftArmXOff = baseLeftXOff;
		this.leftArmZOff = baseLeftZOff;
		this.leftLiftCancel = 0.0f;

		this.torsoPitchBonus = 0.0f;
		this.torsoYawBonus = 0.0f;
		this.torsoRollBonus = 0.0f;
		this.torsoSquashBonus = 0.0f;
		this.torsoZOffBonus = 0.0f;
		this.headPitchBonus = 0.0f;
		this.headRollBonus = 0.0f;
		this.swingPitchImpulse = 0.0f;
		this.swingYawImpulse = 0.0f;
		this.swingRollImpulse = 0.0f;

		float sprintActive = sprintBlend * groundedActive;
		float moveActive = walkBlend * groundedActive;
		float subtleBob = Mth.sin(gaitPhaseRad * 2.0f);
		float slowBreath = Mth.sin(simTime * 1.85f);

		boolean rightFishing = fishingCast && rightCat == CAT_FISHING_ROD && (mainArm == HumanoidArm.RIGHT || leftCat != CAT_FISHING_ROD);
		applyArmTool(
			true, rightCat, rightIsItemPose, rightFreeWeight,
			walkBlend, sprintBlend, moveActive, sprintActive, idleWeight, groundedActive,
			subtleBob, slowBreath, rightFishing
		);

		boolean leftFishing = fishingCast && leftCat == CAT_FISHING_ROD && !rightFishing;
		applyArmTool(
			false, leftCat, leftIsItemPose, leftFreeWeight,
			walkBlend, sprintBlend, moveActive, sprintActive, idleWeight, groundedActive,
			-subtleBob, slowBreath, leftFishing
		);

		applyContinuousItemUse(rightCat, leftCat, rightFreeWeight, leftFreeWeight, simTime, usingArm, useAnim, useTicks);

		float safeDt = HydrostatMath.sanitizeDt(dt, MuscleJoint.MAX_DT);
		stepActionSequencer(
			rightRawItemCat, leftRawItemCat, swingArm, isNewSwing, swingType,
			usingArm, targetImpactWeight, targetingMob, targetingBlock, safeDt
		);

		if (this.actionActive && this.actionArm != null) {
			applyActiveActionPose(rightIsItemPose, leftIsItemPose, lookPitchRad, headYawRelRad);
		}

		this.torsoPitchBonus = clamp(this.torsoPitchBonus, -0.26f, 0.32f);
		this.torsoYawBonus = clamp(this.torsoYawBonus, -0.36f, 0.36f);
		this.torsoRollBonus = clamp(this.torsoRollBonus, -0.18f, 0.18f);
		this.torsoSquashBonus = clamp(this.torsoSquashBonus, -0.40f, 1.25f);
		this.torsoZOffBonus = clamp(this.torsoZOffBonus, -1.25f, 0.85f);
		this.headPitchBonus = clamp(this.headPitchBonus, -0.18f, 0.18f);
		this.headRollBonus = clamp(this.headRollBonus, -0.14f, 0.14f);
	}

	private void applyContinuousItemUse(
		int rightCat,
		int leftCat,
		float rightFreeWeight,
		float leftFreeWeight,
		float simTime,
		HumanoidArm usingArm,
		ItemUseAnimation useAnim,
		float useTicks
	) {
		ItemUseAnimation safeUseAnim = (usingArm != null && useAnim != null) ? useAnim : ItemUseAnimation.NONE;
		if (usingArm != null && safeUseAnim != ItemUseAnimation.NONE) {
			float useSide = usingArm == HumanoidArm.RIGHT ? 1.0f : -1.0f;
			float ramp = smoothstep(0.0f, 6.0f, useTicks);
			switch (safeUseAnim) {
				case SPYGLASS -> {
					this.headRollBonus += useSide * 0.065f * ramp;
					this.headPitchBonus += -0.040f * ramp;
					this.torsoPitchBonus += 0.045f * ramp;
					this.torsoYawBonus += useSide * 0.075f * ramp;
				}
				case SPEAR, TRIDENT -> {
					float charge = smoothstep(0.0f, 12.0f, useTicks);
					this.torsoYawBonus += useSide * 0.25f * charge;
					this.torsoPitchBonus += -0.095f * charge;
					this.torsoRollBonus += useSide * 0.065f * charge;
					this.torsoZOffBonus += 0.45f * charge;
					if (usingArm == HumanoidArm.RIGHT && leftCat != CAT_LOCKED) {
						this.leftArmXRot = Mth.lerp(charge * leftFreeWeight, this.leftArmXRot, -0.58f);
						this.leftArmZRot = Mth.lerp(charge * leftFreeWeight, this.leftArmZRot, -0.24f);
						this.leftArmYRot = Mth.lerp(charge * leftFreeWeight, this.leftArmYRot, 0.22f);
					} else if (usingArm == HumanoidArm.LEFT && rightCat != CAT_LOCKED) {
						this.rightArmXRot = Mth.lerp(charge * rightFreeWeight, this.rightArmXRot, -0.58f);
						this.rightArmZRot = Mth.lerp(charge * rightFreeWeight, this.rightArmZRot, 0.24f);
						this.rightArmYRot = Mth.lerp(charge * rightFreeWeight, this.rightArmYRot, -0.22f);
					}
				}
				case BOW -> {
					float draw = clamp(useTicks / 20.0f, 0.0f, 1.0f);
					float smoothDraw = HydrostatMath.smooth01(draw);
					float tensionQuiver = draw > 0.90f ? (Mth.sin(simTime * 28.0f) * 0.008f * (draw - 0.90f) * 10.0f) : 0.0f;
					this.torsoYawBonus += useSide * (0.24f * smoothDraw + tensionQuiver);
					this.torsoPitchBonus += -0.055f * smoothDraw;
					this.torsoRollBonus += useSide * 0.045f * smoothDraw;
					this.headRollBonus += -useSide * 0.04f * smoothDraw;
				}
				case CROSSBOW -> {
					float load = smoothstep(0.0f, 16.0f, useTicks);
					this.torsoPitchBonus += 0.13f * load;
					this.torsoSquashBonus += 0.35f * load;
				}
				case BLOCK -> {
					this.torsoYawBonus += -useSide * 0.20f * ramp;
					this.torsoPitchBonus += 0.08f * ramp;
					this.torsoRollBonus += -useSide * 0.035f * ramp;
					this.torsoSquashBonus += 0.55f * ramp;
				}
				case EAT -> {
					float chew = Mth.sin(useTicks * 1.45f) * 0.065f * ramp;
					this.headPitchBonus += 0.04f * ramp + chew;
					this.torsoPitchBonus += 0.03f * ramp + chew * 0.35f;
				}
				case DRINK -> {
					float sip = Mth.sin(useTicks * 0.95f) * 0.035f * ramp;
					this.headPitchBonus += -0.10f * ramp + sip;
					this.torsoPitchBonus += -0.045f * ramp;
				}
				case BRUSH -> {
					float sweep = Mth.sin(useTicks * 1.15f) * 0.055f * ramp;
					this.torsoPitchBonus += 0.11f * ramp;
					this.torsoYawBonus += (-useSide * 0.10f + sweep) * ramp;
					this.headPitchBonus += 0.05f * ramp;
				}
				case TOOT_HORN -> {
					this.torsoPitchBonus += -0.085f * ramp;
					this.headPitchBonus += -0.075f * ramp;
				}
				default -> {
				}
			}
		} else if (this.prevUseAnim != ItemUseAnimation.NONE && this.prevUseArm != null && this.prevUseTicks >= 4.0f) {
			float relSide = this.prevUseArm == HumanoidArm.RIGHT ? 1.0f : -1.0f;
			float relPower = clamp(this.prevUseTicks / 14.0f, 0.35f, 1.0f);
			if (this.prevUseAnim == ItemUseAnimation.SPEAR || this.prevUseAnim == ItemUseAnimation.TRIDENT) {
				this.swingPitchImpulse += 1.10f * relPower;
				this.swingYawImpulse += -1.35f * relSide * relPower;
				this.swingRollImpulse += -0.55f * relSide * relPower;
			} else if (this.prevUseAnim == ItemUseAnimation.BOW) {
				this.swingPitchImpulse += -0.45f * relPower;
				this.swingYawImpulse += -0.55f * relSide * relPower;
			}
		}
		this.prevUseAnim = safeUseAnim;
		this.prevUseTicks = safeUseAnim != ItemUseAnimation.NONE ? useTicks : 0.0f;
		this.prevUseArm = safeUseAnim != ItemUseAnimation.NONE ? usingArm : null;
	}

	private void stepActionSequencer(
		int rightRawItemCat,
		int leftRawItemCat,
		HumanoidArm swingArm,
		boolean isNewSwing,
		SwingAnimationType swingType,
		HumanoidArm usingArm,
		float targetImpactWeight,
		boolean targetingMob,
		boolean targetingBlock,
		float safeDt
	) {
		this.timeSinceLastSwing = Math.min(99.0f, this.timeSinceLastSwing + safeDt);

		if (isNewSwing && swingArm != null && swingArm != usingArm
			&& swingType != SwingAnimationType.NONE && swingType != SwingAnimationType.STAB) {
			int swungItemCat = swingArm == HumanoidArm.RIGHT ? rightRawItemCat : leftRawItemCat;
			boolean isChained = this.actionActive && this.actionArm == swingArm && this.actionCategory == swungItemCat;
			if (swungItemCat == CAT_SWORD) {
				this.swordComboBackhand = this.timeSinceLastSwing < 0.85f && !this.swordComboBackhand;
			}
			this.actionActive = true;
			this.actionChained = isChained;
			this.actionTime = isChained ? 0.04f : 0.0f;
			this.actionCategory = swungItemCat;
			this.actionArm = swingArm;
			this.actionTargetingMob = targetingMob;
			this.actionTargetingBlock = targetingBlock;
			this.actionImpactWeight = clamp(targetImpactWeight, 0.45f, 1.65f);
			this.actionBlockPlace = (swungItemCat == CAT_BLOCK || swungItemCat == CAT_TORCH_LANTERN) && !targetingMob;
			this.actionDuration = getActionDuration(swungItemCat, this.actionBlockPlace);
			this.timeSinceLastSwing = 0.0f;

			float swingSide = swingArm == HumanoidArm.RIGHT ? 1.0f : -1.0f;
			float impScale = getActionImpulseScale(swungItemCat, this.actionBlockPlace) * this.actionImpactWeight * (targetingMob ? 1.18f : 1.0f);
			float yawSign = (swungItemCat == CAT_SWORD && this.swordComboBackhand) ? 1.0f : -1.0f;
			this.swingPitchImpulse += (swungItemCat == CAT_FISHING_ROD ? -0.38f : (this.actionBlockPlace ? 0.24f : 0.48f)) * impScale;
			this.swingYawImpulse += (swungItemCat == CAT_FISHING_ROD ? 0.34f : 0.65f * yawSign) * swingSide * impScale;
			this.swingRollImpulse += (swungItemCat == CAT_FISHING_ROD ? 0.14f : 0.32f * yawSign) * swingSide * impScale;
		} else if (this.actionActive) {
			if (usingArm != null && usingArm == this.actionArm) {
				this.actionActive = false;
			} else {
				this.actionTime += safeDt;
				if (this.actionTime >= this.actionDuration) {
					this.actionActive = false;
					this.actionTime = 0.0f;
				}
			}
		}
	}

	private void applyActiveActionPose(
		boolean rightIsItemPose,
		boolean leftIsItemPose,
		float lookPitchRad,
		float headYawRelRad
	) {
		float p = clamp(this.actionTime / Math.max(0.10f, this.actionDuration), 0.0f, 1.0f);
		float swingSide = this.actionArm == HumanoidArm.RIGHT ? 1.0f : -1.0f;
		int cat = this.actionCategory;
		float impactMult = this.actionImpactWeight;

		float enterW = this.actionChained ? smoothstep(0.0f, 0.08f, p) : smoothstep(0.0f, 0.14f, p);
		float exitW = 1.0f - smoothstep(0.68f, 1.0f, p);
		float actionEnv = enterW * exitW;

		this.actArmX = 0.0f;
		this.actArmY = 0.0f;
		this.actArmZ = 0.0f;
		this.actArmXOff = 0.0f;
		this.actArmZOff = 0.0f;
		this.actTorsoPitch = 0.0f;
		this.actTorsoYaw = 0.0f;
		this.actTorsoRoll = 0.0f;
		this.actTorsoZOff = 0.0f;
		this.actTorsoSquash = 0.0f;

		if (this.actionBlockPlace) {
			float peakP = this.actionChained ? 0.24f : 0.36f;
			float reach = p < peakP ? smoothstep(0.0f, peakP, p) : (1.0f - smoothstep(peakP, 1.0f, p));
			float aimPitch = clamp(lookPitchRad, -1.15f, 1.15f);
			float aimYaw = clamp(headYawRelRad, -0.95f, 0.95f);

			this.actArmX = -1.42f + aimPitch * 0.90f;
			this.actArmY = clamp(-aimYaw * 0.72f - swingSide * 0.15f, -0.82f, 0.82f);
			this.actArmZ = swingSide * (0.14f - Math.max(0.0f, aimPitch) * 0.10f);
			this.actArmXOff = -swingSide * 0.30f - aimYaw * 0.55f;
			this.actArmZOff = -1.75f * Mth.cos(aimPitch * 0.72f);

			this.actTorsoPitch = (0.07f + aimPitch * 0.10f) * reach;
			this.actTorsoYaw = (-0.07f * swingSide + aimYaw * 0.14f) * reach;
			this.actTorsoRoll = -0.03f * swingSide * reach;
			this.actTorsoZOff = -0.45f * reach;
			actionEnv = reach;
		} else {
			actionEnv = sampleToolActionKeyframes(cat, p, swingSide, impactMult, actionEnv);
		}

		if (this.actionArm == HumanoidArm.RIGHT) {
			this.rightArmXRot = Mth.lerp(actionEnv, this.rightArmXRot, this.actArmX);
			this.rightArmYRot = Mth.lerp(actionEnv, this.rightArmYRot, this.actArmY);
			this.rightArmZRot = Mth.lerp(actionEnv, this.rightArmZRot, this.actArmZ);
			this.rightArmXOff = Mth.lerp(actionEnv, this.rightArmXOff, this.actArmXOff);
			this.rightArmZOff = Mth.lerp(actionEnv, this.rightArmZOff, this.actArmZOff);
			if (rightIsItemPose) {
				this.rightLiftCancel = Math.max(this.rightLiftCancel, VANILLA_ITEM_HOLD_LIFT * actionEnv);
			}
		} else {
			this.leftArmXRot = Mth.lerp(actionEnv, this.leftArmXRot, this.actArmX);
			this.leftArmYRot = Mth.lerp(actionEnv, this.leftArmYRot, this.actArmY);
			this.leftArmZRot = Mth.lerp(actionEnv, this.leftArmZRot, this.actArmZ);
			this.leftArmXOff = Mth.lerp(actionEnv, this.leftArmXOff, this.actArmXOff);
			this.leftArmZOff = Mth.lerp(actionEnv, this.leftArmZOff, this.actArmZOff);
			if (leftIsItemPose) {
				this.leftLiftCancel = Math.max(this.leftLiftCancel, VANILLA_ITEM_HOLD_LIFT * actionEnv);
			}
		}

		float mobMult = this.actionTargetingMob ? 1.15f : 1.0f;
		this.torsoPitchBonus += this.actTorsoPitch * mobMult;
		this.torsoYawBonus += this.actTorsoYaw * mobMult;
		this.torsoRollBonus += this.actTorsoRoll * mobMult;
		this.torsoZOffBonus += this.actTorsoZOff * mobMult;
		this.torsoSquashBonus += this.actTorsoSquash * mobMult;
	}

	private float sampleToolActionKeyframes(int cat, float p, float swingSide, float impactMult, float defaultEnv) {
		switch (cat) {
			case CAT_SWORD -> {
				if (!this.swordComboBackhand) {
					if (p < 0.20f) {
						float u = smoothstep(0.0f, 0.20f, p);
						this.actArmX = Mth.lerp(u, -0.35f, -1.78f);
						this.actArmY = Mth.lerp(u, 0.0f, 0.28f) * swingSide;
						this.actArmZ = Mth.lerp(u, 0.15f, 0.62f) * swingSide;
						this.actArmZOff = Mth.lerp(u, 0.0f, 0.45f);
						this.actTorsoYaw = 0.16f * swingSide * u;
						this.actTorsoPitch = -0.05f * u;
					} else if (p < 0.48f) {
						float u = easeOutCubic((p - 0.20f) / 0.28f);
						this.actArmX = Mth.lerp(u, -1.78f, -0.52f);
						this.actArmY = Mth.lerp(u, 0.28f, -0.88f) * swingSide;
						this.actArmZ = Mth.lerp(u, 0.62f, -0.16f) * swingSide;
						this.actArmZOff = Mth.lerp(u, 0.45f, -1.35f);
						this.actTorsoYaw = Mth.lerp(u, 0.16f, -0.28f) * swingSide;
						this.actTorsoPitch = Mth.lerp(u, -0.05f, 0.14f);
						this.actTorsoRoll = -0.10f * swingSide * u;
						this.actTorsoZOff = -0.55f * u;
					} else {
						float u = smoothstep(0.48f, 1.0f, p);
						this.actArmX = Mth.lerp(u, -0.52f, -0.12f);
						this.actArmY = Mth.lerp(u, -0.88f, -0.10f) * swingSide;
						this.actArmZ = Mth.lerp(u, -0.16f, 0.24f) * swingSide;
						this.actArmZOff = Mth.lerp(u, -1.35f, 0.0f);
						this.actTorsoYaw = Mth.lerp(u, -0.28f, 0.0f) * swingSide;
						this.actTorsoPitch = Mth.lerp(u, 0.14f, 0.0f);
						this.actTorsoRoll = Mth.lerp(u, -0.10f, 0.0f) * swingSide;
						this.actTorsoZOff = Mth.lerp(u, -0.55f, 0.0f);
					}
				} else {
					if (p < 0.18f) {
						float u = smoothstep(0.0f, 0.18f, p);
						this.actArmX = Mth.lerp(u, -0.52f, -0.78f);
						this.actArmY = Mth.lerp(u, -0.78f, -0.92f) * swingSide;
						this.actArmZ = Mth.lerp(u, -0.12f, -0.18f) * swingSide;
						this.actTorsoYaw = -0.20f * swingSide * u;
					} else if (p < 0.48f) {
						float u = easeOutCubic((p - 0.18f) / 0.30f);
						this.actArmX = Mth.lerp(u, -0.78f, -1.38f);
						this.actArmY = Mth.lerp(u, -0.92f, 0.62f) * swingSide;
						this.actArmZ = Mth.lerp(u, -0.18f, 0.66f) * swingSide;
						this.actArmZOff = Mth.lerp(u, 0.25f, -1.15f);
						this.actTorsoYaw = Mth.lerp(u, -0.20f, 0.24f) * swingSide;
						this.actTorsoPitch = 0.10f * u;
						this.actTorsoRoll = 0.09f * swingSide * u;
						this.actTorsoZOff = -0.45f * u;
					} else {
						float u = smoothstep(0.48f, 1.0f, p);
						this.actArmX = Mth.lerp(u, -1.38f, -0.15f);
						this.actArmY = Mth.lerp(u, 0.62f, 0.0f) * swingSide;
						this.actArmZ = Mth.lerp(u, 0.66f, 0.18f) * swingSide;
						this.actArmZOff = Mth.lerp(u, -1.15f, 0.0f);
						this.actTorsoYaw = Mth.lerp(u, 0.24f, 0.0f) * swingSide;
						this.actTorsoPitch = Mth.lerp(u, 0.10f, 0.0f);
						this.actTorsoRoll = Mth.lerp(u, 0.09f, 0.0f) * swingSide;
						this.actTorsoZOff = Mth.lerp(u, -0.45f, 0.0f);
					}
				}
			}
			case CAT_PICKAXE -> {
				if (p < 0.28f) {
					float u = smoothstep(0.0f, 0.28f, p);
					this.actArmX = Mth.lerp(u, -0.45f, -2.55f);
					this.actArmZ = 0.08f * swingSide * u;
					this.actArmZOff = 0.55f * u;
					this.actTorsoPitch = -0.11f * u;
					this.actTorsoYaw = 0.08f * swingSide * u;
				} else if (p < 0.52f) {
					float u = easeOutCubic((p - 0.28f) / 0.24f);
					this.actArmX = Mth.lerp(u, -2.55f, -0.35f);
					this.actArmZ = Mth.lerp(u, 0.08f, 0.03f) * swingSide;
					this.actArmZOff = Mth.lerp(u, 0.55f, -1.20f);
					this.actTorsoPitch = Mth.lerp(u, -0.11f, 0.24f * clamp(impactMult, 0.7f, 1.35f));
					this.actTorsoYaw = Mth.lerp(u, 0.08f, -0.12f) * swingSide;
					this.actTorsoSquash = 0.45f * u * impactMult;
					this.actTorsoZOff = -0.45f * u;
				} else {
					float u = smoothstep(0.52f, 1.0f, p);
					float rebound = Mth.sin(clamp((p - 0.52f) / 0.20f, 0.0f, 1.0f) * Mth.PI) * 0.22f * clamp(impactMult - 0.7f, 0.0f, 0.9f);
					this.actArmX = Mth.lerp(u, -0.35f, -0.18f) - rebound;
					this.actArmZ = 0.05f * swingSide * (1.0f - u);
					this.actArmZOff = Mth.lerp(u, -1.20f, 0.0f);
					this.actTorsoPitch = Mth.lerp(u, 0.22f, 0.0f);
					this.actTorsoYaw = Mth.lerp(u, -0.12f, 0.0f) * swingSide;
					this.actTorsoSquash = Mth.lerp(u, 0.40f, 0.0f);
				}
			}
			case CAT_AXE -> {
				if (this.actionTargetingBlock && !this.actionTargetingMob) {
					if (p < 0.28f) {
						float u = smoothstep(0.0f, 0.28f, p);
						this.actArmX = Mth.lerp(u, -0.35f, -1.54f);
						this.actArmY = Mth.lerp(u, 0.0f, 0.76f) * swingSide;
						this.actArmZ = Mth.lerp(u, 0.16f, -1.60f) * swingSide;
						this.actArmXOff = -0.68f * swingSide * u;
						this.actArmZOff = 0.55f * u;
						this.actTorsoYaw = 0.30f * swingSide * u;
						this.actTorsoRoll = 0.12f * swingSide * u;
						this.actTorsoPitch = -0.05f * u;
					} else if (p < 0.56f) {
						float u = easeOutCubic((p - 0.28f) / 0.28f);
						this.actArmX = Mth.lerp(u, -1.54f, -1.42f);
						this.actArmY = Mth.lerp(u, 0.76f, -1.10f) * swingSide;
						this.actArmZ = Mth.lerp(u, -1.60f, -1.64f) * swingSide;
						this.actArmXOff = Mth.lerp(u, -0.68f, 0.78f) * swingSide;
						this.actArmZOff = Mth.lerp(u, 0.55f, -1.35f);
						this.actTorsoYaw = Mth.lerp(u, 0.30f, -0.36f) * swingSide;
						this.actTorsoRoll = Mth.lerp(u, 0.12f, -0.14f) * swingSide;
						this.actTorsoPitch = Mth.lerp(u, -0.05f, 0.15f);
						this.actTorsoSquash = 0.40f * u * impactMult;
						this.actTorsoZOff = -0.55f * u;
					} else {
						float u = smoothstep(0.56f, 1.0f, p);
						this.actArmX = Mth.lerp(u, -1.42f, -0.15f);
						this.actArmY = Mth.lerp(u, -1.10f, 0.0f) * swingSide;
						this.actArmZ = Mth.lerp(u, -1.64f, 0.18f) * swingSide;
						this.actArmXOff = Mth.lerp(u, 0.78f, 0.0f) * swingSide;
						this.actArmZOff = Mth.lerp(u, -1.35f, 0.0f);
						this.actTorsoYaw = Mth.lerp(u, -0.36f, 0.0f) * swingSide;
						this.actTorsoRoll = Mth.lerp(u, -0.14f, 0.0f) * swingSide;
						this.actTorsoPitch = Mth.lerp(u, 0.15f, 0.0f);
					}
				} else {
					if (p < 0.28f) {
						float u = smoothstep(0.0f, 0.28f, p);
						this.actArmX = Mth.lerp(u, -0.35f, -2.65f);
						this.actArmY = 0.12f * swingSide * u;
						this.actArmZ = 0.22f * swingSide * u;
						this.actArmZOff = 0.65f * u;
						this.actTorsoPitch = -0.14f * u;
						this.actTorsoYaw = 0.14f * swingSide * u;
					} else if (p < 0.54f) {
						float u = easeOutCubic((p - 0.28f) / 0.26f);
						this.actArmX = Mth.lerp(u, -2.65f, -0.22f);
						this.actArmY = Mth.lerp(u, 0.12f, -0.24f) * swingSide;
						this.actArmZ = Mth.lerp(u, 0.22f, -0.08f) * swingSide;
						this.actArmZOff = Mth.lerp(u, 0.65f, -1.50f);
						this.actTorsoPitch = Mth.lerp(u, -0.14f, 0.28f);
						this.actTorsoYaw = Mth.lerp(u, 0.14f, -0.20f) * swingSide;
						this.actTorsoRoll = -0.10f * swingSide * u;
						this.actTorsoSquash = 0.78f * u * impactMult;
						this.actTorsoZOff = -0.72f * u;
					} else {
						float u = smoothstep(0.54f, 1.0f, p);
						this.actArmX = Mth.lerp(u, -0.22f, -0.12f);
						this.actArmY = Mth.lerp(u, -0.24f, 0.0f) * swingSide;
						this.actArmZ = Mth.lerp(u, -0.08f, 0.16f) * swingSide;
						this.actArmZOff = Mth.lerp(u, -1.50f, 0.0f);
						this.actTorsoPitch = Mth.lerp(u, 0.28f, 0.0f);
						this.actTorsoYaw = Mth.lerp(u, -0.20f, 0.0f) * swingSide;
						this.actTorsoRoll = Mth.lerp(u, -0.10f, 0.0f) * swingSide;
						this.actTorsoSquash = Mth.lerp(u, 0.72f, 0.0f);
					}
				}
			}
			case CAT_MACE -> {
				if (p < 0.32f) {
					float u = smoothstep(0.0f, 0.32f, p);
					this.actArmX = Mth.lerp(u, -0.30f, -2.72f);
					this.actArmZ = 0.16f * swingSide * u;
					this.actArmZOff = 0.70f * u;
					this.actTorsoPitch = -0.14f * u;
				} else if (p < 0.56f) {
					float u = easeOutCubic((p - 0.32f) / 0.24f);
					this.actArmX = Mth.lerp(u, -2.72f, -0.24f);
					this.actArmZ = Mth.lerp(u, 0.16f, 0.06f) * swingSide;
					this.actArmZOff = Mth.lerp(u, 0.70f, -1.45f);
					this.actTorsoPitch = Mth.lerp(u, -0.14f, 0.28f);
					this.actTorsoSquash = 0.85f * u * impactMult;
					this.actTorsoZOff = -0.65f * u;
				} else {
					float u = smoothstep(0.56f, 1.0f, p);
					this.actArmX = Mth.lerp(u, -0.24f, -0.10f);
					this.actArmZOff = Mth.lerp(u, -1.45f, 0.0f);
					this.actTorsoPitch = Mth.lerp(u, 0.28f, 0.0f);
					this.actTorsoSquash = Mth.lerp(u, 0.80f, 0.0f);
				}
			}
			case CAT_HOE -> {
				if (p < 0.22f) {
					float u = smoothstep(0.0f, 0.22f, p);
					this.actArmX = Mth.lerp(u, -0.35f, -1.88f);
					this.actArmZ = 0.10f * swingSide * u;
					this.actArmZOff = -0.45f * u;
					this.actTorsoPitch = -0.05f * u;
				} else if (p < 0.48f) {
					float u = easeOutCubic((p - 0.22f) / 0.26f);
					this.actArmX = Mth.lerp(u, -1.88f, -0.55f);
					this.actArmZ = 0.12f * swingSide;
					this.actArmZOff = Mth.lerp(u, -0.45f, -1.45f);
					this.actTorsoPitch = Mth.lerp(u, -0.05f, 0.22f);
					this.actTorsoZOff = -0.40f * u;
				} else if (p < 0.78f) {
					float u = smoothstep(0.48f, 0.78f, p);
					this.actArmX = Mth.lerp(u, -0.55f, 0.16f);
					this.actArmY = Mth.lerp(u, 0.0f, -0.22f) * swingSide;
					this.actArmZ = Mth.lerp(u, 0.12f, 0.18f) * swingSide;
					this.actArmZOff = Mth.lerp(u, -1.45f, 0.85f);
					this.actTorsoPitch = Mth.lerp(u, 0.22f, 0.06f);
					this.actTorsoYaw = -0.14f * swingSide * u;
				} else {
					float u = smoothstep(0.78f, 1.0f, p);
					this.actArmX = Mth.lerp(u, 0.16f, 0.0f);
					this.actArmY = Mth.lerp(u, -0.22f, 0.0f) * swingSide;
					this.actArmZOff = Mth.lerp(u, 0.85f, 0.0f);
					this.actTorsoPitch = Mth.lerp(u, 0.06f, 0.0f);
					this.actTorsoYaw = Mth.lerp(u, -0.14f, 0.0f) * swingSide;
				}
			}
			case CAT_SHOVEL -> {
				if (p < 0.24f) {
					float u = smoothstep(0.0f, 0.24f, p);
					this.actArmX = Mth.lerp(u, -0.20f, -0.46f);
					this.actArmY = -0.14f * swingSide * u;
					this.actArmZ = 0.08f * swingSide * u;
					this.actArmZOff = -1.30f * u;
					this.actTorsoPitch = 0.20f * u;
					this.actTorsoYaw = -0.10f * swingSide * u;
				} else if (p < 0.60f) {
					float u = easeOutCubic((p - 0.24f) / 0.36f);
					this.actArmX = Mth.lerp(u, -0.46f, -1.96f);
					this.actArmY = Mth.lerp(u, -0.14f, 0.54f) * swingSide;
					this.actArmZ = Mth.lerp(u, 0.08f, 0.72f) * swingSide;
					this.actArmXOff = -0.58f * swingSide * u;
					this.actArmZOff = Mth.lerp(u, -1.30f, -0.25f);
					this.actTorsoPitch = Mth.lerp(u, 0.20f, -0.08f);
					this.actTorsoYaw = Mth.lerp(u, -0.10f, 0.20f) * swingSide;
					this.actTorsoRoll = 0.10f * swingSide * u;
				} else {
					float u = smoothstep(0.60f, 1.0f, p);
					this.actArmX = Mth.lerp(u, -1.96f, -0.15f);
					this.actArmY = Mth.lerp(u, 0.54f, 0.0f) * swingSide;
					this.actArmZ = Mth.lerp(u, 0.72f, 0.14f) * swingSide;
					this.actArmXOff = Mth.lerp(u, -0.58f, 0.0f) * swingSide;
					this.actArmZOff = Mth.lerp(u, -0.25f, 0.0f);
					this.actTorsoPitch = Mth.lerp(u, -0.08f, 0.0f);
					this.actTorsoYaw = Mth.lerp(u, 0.20f, 0.0f) * swingSide;
					this.actTorsoRoll = Mth.lerp(u, 0.10f, 0.0f) * swingSide;
				}
			}
			case CAT_POLEARM -> {
				if (p < 0.16f) {
					float u = smoothstep(0.0f, 0.16f, p);
					this.actArmX = Mth.lerp(u, -0.40f, -0.82f);
					this.actArmY = 0.24f * swingSide * u;
					this.actArmZ = 0.34f * swingSide * u;
					this.actArmZOff = 1.55f * u;
					this.actTorsoYaw = 0.26f * swingSide * u;
					this.actTorsoPitch = 0.06f * u;
					this.actTorsoRoll = 0.06f * swingSide * u;
				} else if (p < 0.38f) {
					float u = easeOutCubic((p - 0.16f) / 0.22f);
					this.actArmX = Mth.lerp(u, -0.82f, -1.52f);
					this.actArmY = Mth.lerp(u, 0.24f, -0.20f) * swingSide;
					this.actArmZ = Mth.lerp(u, 0.34f, 0.10f) * swingSide;
					this.actArmZOff = Mth.lerp(u, 1.55f, -2.35f);
					this.actTorsoYaw = Mth.lerp(u, 0.26f, -0.24f) * swingSide;
					this.actTorsoPitch = Mth.lerp(u, 0.06f, 0.16f);
					this.actTorsoRoll = Mth.lerp(u, 0.06f, -0.08f) * swingSide;
					this.actTorsoZOff = -0.85f * u;
				} else {
					float u = smoothstep(0.38f, 1.0f, p);
					this.actArmX = Mth.lerp(u, -1.52f, -0.25f);
					this.actArmY = Mth.lerp(u, -0.20f, 0.0f) * swingSide;
					this.actArmZ = Mth.lerp(u, 0.10f, 0.18f) * swingSide;
					this.actArmZOff = Mth.lerp(u, -2.35f, 0.0f);
					this.actTorsoYaw = Mth.lerp(u, -0.24f, 0.0f) * swingSide;
					this.actTorsoPitch = Mth.lerp(u, 0.16f, 0.0f);
					this.actTorsoRoll = Mth.lerp(u, -0.08f, 0.0f) * swingSide;
					this.actTorsoZOff = Mth.lerp(u, -0.85f, 0.0f);
				}
			}
			case CAT_FISHING_ROD -> {
				if (p < 0.24f) {
					float u = smoothstep(0.0f, 0.24f, p);
					this.actArmX = Mth.lerp(u, -0.40f, -2.15f);
					this.actArmZ = 0.16f * swingSide * u;
					this.actArmZOff = 0.55f * u;
					this.actTorsoPitch = -0.10f * u;
				} else if (p < 0.54f) {
					float u = easeOutCubic((p - 0.24f) / 0.30f);
					this.actArmX = Mth.lerp(u, -2.15f, -0.82f);
					this.actArmZ = Mth.lerp(u, 0.16f, 0.08f) * swingSide;
					this.actArmZOff = Mth.lerp(u, 0.55f, -0.90f);
					this.actTorsoPitch = Mth.lerp(u, -0.10f, 0.10f);
				} else {
					float u = smoothstep(0.54f, 1.0f, p);
					this.actArmX = Mth.lerp(u, -0.82f, -0.52f);
					this.actArmZOff = Mth.lerp(u, -0.90f, -0.25f);
					this.actTorsoPitch = Mth.lerp(u, 0.10f, 0.0f);
				}
			}
			case CAT_UTILITY -> {
				float peakP = this.actionChained ? 0.26f : 0.38f;
				float u = p < peakP ? easeOutCubic(p / peakP) : (1.0f - smoothstep(peakP, 1.0f, p));
				this.actArmX = -1.28f;
				this.actArmY = -0.34f * swingSide;
				this.actArmZOff = -0.95f;
				this.actTorsoPitch = 0.08f * u;
				this.actTorsoYaw = -0.10f * swingSide * u;
				return u;
			}
			default -> {
				float peakP = this.actionChained ? 0.22f : 0.34f;
				float u = p < peakP ? easeOutCubic(p / peakP) : (1.0f - smoothstep(peakP, 1.0f, p));
				this.actArmX = -1.42f;
				this.actArmY = -0.24f * swingSide;
				this.actArmZ = 0.08f * swingSide;
				this.actArmZOff = -1.50f;
				this.actTorsoPitch = 0.11f * u;
				this.actTorsoYaw = -0.15f * swingSide * u;
				this.actTorsoZOff = -0.45f * u;
				return u;
			}
		}
		return defaultEnv;
	}

	private static float getActionDuration(int cat, boolean isBlockPlace) {
		if (isBlockPlace) {
			return 0.42f;
		}
		return switch (cat) {
			case CAT_SWORD -> 0.58f;
			case CAT_PICKAXE -> 0.56f;
			case CAT_AXE -> 0.66f;
			case CAT_MACE -> 0.72f;
			case CAT_HOE -> 0.62f;
			case CAT_SHOVEL -> 0.60f;
			case CAT_POLEARM -> 0.54f;
			case CAT_FISHING_ROD -> 0.48f;
			case CAT_UTILITY -> 0.40f;
			default -> 0.44f;
		};
	}

	private static float getActionImpulseScale(int cat, boolean isBlockPlace) {
		if (isBlockPlace) {
			return 0.68f;
		}
		return switch (cat) {
			case CAT_AXE -> 1.45f;
			case CAT_MACE -> 1.60f;
			case CAT_PICKAXE -> 1.30f;
			case CAT_POLEARM -> 1.28f;
			case CAT_SWORD -> 1.18f;
			case CAT_SHOVEL -> 1.12f;
			case CAT_HOE -> 1.08f;
			case CAT_FISHING_ROD, CAT_UTILITY -> 0.85f;
			default -> 0.95f;
		};
	}

	private static float easeOutCubic(float t) {
		float u = 1.0f - clamp(t, 0.0f, 1.0f);
		return 1.0f - u * u * u;
	}

	private static float smoothstep(float edge0, float edge1, float x) {
		return HydrostatMath.smoothstep(edge0, edge1, x);
	}

	private void applyArmTool(
		boolean isRight,
		int cat,
		boolean isItemPose,
		float freeWeight,
		float walkBlend,
		float sprintBlend,
		float moveActive,
		float sprintActive,
		float idleWeight,
		float groundedActive,
		float subtleBob,
		float slowBreath,
		boolean activeFishing
	) {
		if (cat == CAT_NONE || cat == CAT_LOCKED || freeWeight <= 0.01f) {
			return;
		}
		// side = +1 for RIGHT arm (positive body.yRot pulls right shoulder BACK +Z; positive arm.zRot opens RIGHT arm OUTWARD)
		// side = -1 for LEFT arm  (negative body.yRot pulls left shoulder BACK +Z; negative arm.zRot opens LEFT arm OUTWARD)
		float side = isRight ? 1.0f : -1.0f;
		float armX = isRight ? this.rightArmXRot : this.leftArmXRot;
		float armY = isRight ? this.rightArmYRot : this.leftArmYRot;
		float armZ = isRight ? this.rightArmZRot : this.leftArmZRot;
		float armXOff = isRight ? this.rightArmXOff : this.leftArmXOff;
		float armZOff = isRight ? this.rightArmZOff : this.leftArmZOff;
		float liftCancel = 0.0f;

		switch (cat) {
			case CAT_LIGHT, CAT_UTILITY, CAT_BLOCK -> {
				// Follow natural procedural arm swing; release Vanilla's rigid -PI/10 hold lift while moving
				if (isItemPose) {
					liftCancel = VANILLA_ITEM_HOLD_LIFT * 0.65f * walkBlend * freeWeight;
				}
			}
			case CAT_SWORD -> {
				applyWeightedCarry(
					isRight, isItemPose, freeWeight, walkBlend, sprintBlend, moveActive, sprintActive, idleWeight, subtleBob,
					0.62f, 0.18f, 0.08f, 0.16f, 0.45f, 0.0f, 0.10f, 0.14f,
					0.64f, 0.07f, 0.26f, 0.025f, -0.12f, -0.25f, 0.55f,
					0.030f, 0.045f, 0.115f, 0.022f, 0.025f, 0.045f, 0.030f, 0.40f
				);
				return;
			}
			case CAT_AXE, CAT_MACE -> {
				applyWeightedCarry(
					isRight, isItemPose, freeWeight, walkBlend, sprintBlend, moveActive, sprintActive, idleWeight, subtleBob,
					0.48f, 0.14f, 0.16f, 0.22f, 0.35f, 0.0f, 0.14f, 0.18f,
					0.72f, 0.06f, 0.30f, 0.02f, -0.10f, -0.30f, 0.70f,
					0.045f, 0.060f, 0.145f, 0.042f, 0.040f, 0.065f, 0.040f, 0.55f
				);
				return;
			}
			case CAT_PICKAXE, CAT_SHOVEL, CAT_HOE -> {
				applyWeightedCarry(
					isRight, isItemPose, freeWeight, walkBlend, sprintBlend, moveActive, sprintActive, idleWeight, subtleBob,
					0.58f, 0.18f, 0.12f, 0.15f, 0.45f, 0.0f, 0.12f, 0.15f,
					0.56f, 0.07f, 0.24f, 0.025f, -0.10f, 0.0f, 0.45f,
					0.025f, 0.040f, 0.095f, 0.028f, 0.025f, 0.040f, 0.025f, 0.45f
				);
				return;
			}
			case CAT_POLEARM -> {
				applyWeightedCarry(
					isRight, isItemPose, freeWeight, walkBlend, sprintBlend, moveActive, sprintActive, idleWeight, subtleBob,
					0.42f, 0.12f, 0.06f, 0.14f, 0.35f, -0.08f, 0.14f, 0.16f,
					0.78f, 0.05f, 0.28f, 0.0f, -0.16f, 0.0f, 0.65f,
					0.040f, 0.055f, 0.140f, 0.025f, 0.0f, 0.045f, 0.040f, 0.45f
				);
				return;
			}
			case CAT_FISHING_ROD -> {
				// Fishing rod: active cast holds steady forward with subtle bob; uncast carries lightly and angles back in sprint
				float w = freeWeight * groundedActive;
				if (activeFishing) {
					float castX = -0.44f + slowBreath * 0.035f + subtleBob * 0.025f * walkBlend;
					float castZ = side * 0.08f;
					float castY = -side * 0.10f;
					armX = Mth.lerp(w, armX, castX);
					armZ = Mth.lerp(w, armZ, castZ);
					armY = Mth.lerp(w, armY, castY);
					armZOff = Mth.lerp(w, armZOff, -0.55f);
					this.torsoPitchBonus += 0.05f * w;
					this.torsoYawBonus += -side * 0.06f * w;
					if (isItemPose) {
						liftCancel = VANILLA_ITEM_HOLD_LIFT * 0.15f * freeWeight;
					}
				} else {
					float sprW = sprintActive * freeWeight;
					armX = armX * 0.55f - 0.16f * idleWeight * freeWeight;
					armZ += side * (0.08f * idleWeight * freeWeight);
					if (sprW > 0.01f) {
						armX = Mth.lerp(sprW, armX, 0.34f + subtleBob * 0.08f);
						armZ = Mth.lerp(sprW, armZ, side * 0.20f);
					}
					if (isItemPose) {
						liftCancel = VANILLA_ITEM_HOLD_LIFT * Mth.lerp(sprintActive, 0.25f * walkBlend, 0.85f) * freeWeight;
					}
				}
			}
			case CAT_TORCH_LANTERN -> {
				// Torch / Lantern: raised steady ahead to light the path with gentle gait damping
				float w = freeWeight * groundedActive;
				float holdX = -0.44f + armX * 0.20f + slowBreath * 0.020f * idleWeight;
				float holdZ = side * (0.10f + 0.04f * sprintBlend);
				float holdY = -side * 0.08f;
				armX = Mth.lerp(w, armX, holdX);
				armZ = Mth.lerp(w, armZ, holdZ);
				armY = Mth.lerp(w, armY, holdY);
				armZOff = Mth.lerp(w, armZOff, -0.48f);
				if (isItemPose) {
					// Keep Vanilla's -PI/10 lift working with us so torch stays comfortably raised
					liftCancel = 0.0f;
				}
			}
			case CAT_SHIELD -> {
				// Passive shield: compact and steady near the flank
				armX = armX * 0.35f + 0.05f * freeWeight;
				armZ += side * 0.10f * freeWeight;
				armY -= side * 0.12f * freeWeight;
			}
			default -> {
			}
		}

		writeArmToolOutputs(isRight, armX, armY, armZ, armXOff, armZOff, liftCancel);
	}

	private void applyWeightedCarry(
		boolean isRight,
		boolean isItemPose,
		float freeWeight,
		float walkBlend,
		float sprintBlend,
		float moveActive,
		float sprintActive,
		float idleWeight,
		float subtleBob,
		float walkArmXDamp,
		float sprintArmXDamp,
		float idleArmX,
		float walkArmX,
		float armYDamp,
		float idleArmY,
		float idleArmZ,
		float walkArmZ,
		float trailXBase,
		float trailXBob,
		float trailZBase,
		float trailZBob,
		float trailY,
		float trailXOff,
		float trailZOff,
		float idleYaw,
		float walkYaw,
		float sprintYaw,
		float idleRoll,
		float walkRoll,
		float sprintRoll,
		float sprintPitch,
		float walkReleaseBase
	) {
		float side = isRight ? 1.0f : -1.0f;
		float armX = isRight ? this.rightArmXRot : this.leftArmXRot;
		float armY = isRight ? this.rightArmYRot : this.leftArmYRot;
		float armZ = isRight ? this.rightArmZRot : this.leftArmZRot;
		float armXOff = isRight ? this.rightArmXOff : this.leftArmXOff;
		float armZOff = isRight ? this.rightArmZOff : this.leftArmZOff;
		float liftCancel = 0.0f;

		float idleW = idleWeight * freeWeight;
		float walkOnly = moveActive * (1.0f - sprintBlend) * freeWeight;
		float sprW = sprintActive * freeWeight;

		armX = armX * Mth.lerp(sprintBlend, walkArmXDamp, sprintArmXDamp) + (idleArmX * idleW + walkArmX * walkOnly);
		armY = armY * armYDamp + side * idleArmY * idleW;
		armZ += side * (idleArmZ * idleW + walkArmZ * walkOnly);

		if (sprW > 0.01f) {
			float tX = trailXBase + subtleBob * trailXBob;
			float tZ = side * (trailZBase + subtleBob * trailZBob);
			float tY = side * trailY;
			armX = Mth.lerp(sprW, armX, tX);
			armZ = Mth.lerp(sprW, armZ, tZ);
			armY = Mth.lerp(sprW, armY, tY);
			if (trailXOff != 0.0f) {
				armXOff = Mth.lerp(sprW, armXOff, side * trailXOff);
			}
			armZOff = Mth.lerp(sprW, armZOff, trailZOff);
		}

		this.torsoYawBonus += side * (idleYaw * idleW + walkYaw * walkOnly + sprintYaw * sprW);
		this.torsoRollBonus += side * (idleRoll * idleW + walkRoll * walkOnly + sprintRoll * sprW);
		this.torsoPitchBonus += sprintPitch * sprW;

		if (isItemPose) {
			float release = Mth.lerp(sprintActive, walkReleaseBase + 0.25f * walkBlend, 1.0f);
			liftCancel = VANILLA_ITEM_HOLD_LIFT * release * freeWeight;
		}
		writeArmToolOutputs(isRight, armX, armY, armZ, armXOff, armZOff, liftCancel);
	}

	private void writeArmToolOutputs(
		boolean isRight,
		float armX,
		float armY,
		float armZ,
		float armXOff,
		float armZOff,
		float liftCancel
	) {
		if (isRight) {
			this.rightArmXRot = armX;
			this.rightArmYRot = armY;
			this.rightArmZRot = armZ;
			this.rightArmXOff = armXOff;
			this.rightArmZOff = armZOff;
			this.rightLiftCancel = liftCancel;
		} else {
			this.leftArmXRot = armX;
			this.leftArmYRot = armY;
			this.leftArmZRot = armZ;
			this.leftArmXOff = armXOff;
			this.leftArmZOff = armZOff;
			this.leftLiftCancel = liftCancel;
		}
	}

	private static float clamp(float value, float min, float max) {
		return HydrostatMath.clampFiniteZero(value, min, max);
	}
}
