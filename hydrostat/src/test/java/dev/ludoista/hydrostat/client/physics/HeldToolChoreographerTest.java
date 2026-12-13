package dev.ludoista.hydrostat.client.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.SwingAnimationType;
import org.junit.jupiter.api.Test;

class HeldToolChoreographerTest {
	@Test
	void heldToolChoreographerWeightsSprintCarryAndFishing() {
		HeldToolChoreographer sword = new HeldToolChoreographer();
		HeldToolChoreographer axe = new HeldToolChoreographer();
		HeldToolChoreographer rod = new HeldToolChoreographer();

		// Sprinting with sword on right hand: trails stably behind (+xRot > 0.5), pulls torso yaw/roll toward right (+), cancels vanilla lift
		sword.evaluate(
			HeldToolChoreographer.CAT_SWORD, HeldToolChoreographer.CAT_NONE,
			HeldToolChoreographer.CAT_SWORD, HeldToolChoreographer.CAT_NONE,
			true, false, 1.0f, 1.0f,
			-0.8f, 0.0f, 0.0f, 0.0f, 0.0f,
			0.8f, 0.0f, 0.0f, 0.0f, 0.0f,
			1.0f, 1.0f, 0.0f, 1.0f,
			1.0f, 0.5f, false, HumanoidArm.RIGHT, null, 0.0f, false, SwingAnimationType.NONE,
			null, ItemUseAnimation.NONE, 0.0f, 1.0f, false, false, 0.0f, 0.0f, 0.02f
		);
		assertTrue(sword.rightArmXRot > 0.50f, "Sword should trail behind hip in sprint, got " + sword.rightArmXRot);
		assertTrue(sword.torsoYawBonus > 0.08f, "Sword should pull torso yaw in sprint, got " + sword.torsoYawBonus);
		assertTrue(sword.torsoRollBonus > 0.03f, "Sword should pull torso roll in sprint, got " + sword.torsoRollBonus);
		assertEquals(HeldToolChoreographer.VANILLA_ITEM_HOLD_LIFT, sword.rightLiftCancel, 1.0e-4f);

		// Heavy axe/mace should pull the torso even harder than a sword
		axe.evaluate(
			HeldToolChoreographer.CAT_AXE, HeldToolChoreographer.CAT_NONE,
			HeldToolChoreographer.CAT_AXE, HeldToolChoreographer.CAT_NONE,
			true, false, 1.0f, 1.0f,
			-0.8f, 0.0f, 0.0f, 0.0f, 0.0f,
			0.8f, 0.0f, 0.0f, 0.0f, 0.0f,
			1.0f, 1.0f, 0.0f, 1.0f,
			1.0f, 0.5f, false, HumanoidArm.RIGHT, null, 0.0f, false, SwingAnimationType.NONE,
			null, ItemUseAnimation.NONE, 0.0f, 1.0f, false, false, 0.0f, 0.0f, 0.02f
		);
		assertTrue(axe.rightArmXRot > sword.rightArmXRot);
		assertTrue(axe.torsoRollBonus > sword.torsoRollBonus);

		// Active cast fishing rod holds arm forward (-xRot) steadily
		rod.evaluate(
			HeldToolChoreographer.CAT_FISHING_ROD, HeldToolChoreographer.CAT_NONE,
			HeldToolChoreographer.CAT_FISHING_ROD, HeldToolChoreographer.CAT_NONE,
			true, false, 1.0f, 1.0f,
			0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
			0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
			0.0f, 0.0f, 1.0f, 1.0f,
			1.0f, 0.0f, true, HumanoidArm.RIGHT, null, 0.0f, false, SwingAnimationType.NONE,
			null, ItemUseAnimation.NONE, 0.0f, 1.0f, false, false, 0.0f, 0.0f, 0.02f
		);
		assertTrue(rod.rightArmXRot < -0.35f, "Active cast fishing rod should hold forward, got " + rod.rightArmXRot);

		// Verify continuous procedural per-tool swing motions (pickaxe vertical lift, axe block-chop vs mob-cleave, shovel scoop up, polearm thrust)
		HeldToolChoreographer pick = new HeldToolChoreographer();
		HeldToolChoreographer axeBlockChop = new HeldToolChoreographer();
		HeldToolChoreographer axeMobCleave = new HeldToolChoreographer();
		HeldToolChoreographer shovel = new HeldToolChoreographer();
		HeldToolChoreographer polearm = new HeldToolChoreographer();

		pick.evaluate(HeldToolChoreographer.CAT_LOCKED, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_PICKAXE, HeldToolChoreographer.CAT_NONE,
			true, false, 0.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
			HumanoidArm.RIGHT, HumanoidArm.RIGHT, 0.05f, true, SwingAnimationType.WHACK, null, ItemUseAnimation.NONE, 0, 1.2f, false, true, 0, 0, 0.02f);
		for (int i = 0; i < 6; i++) {
			pick.evaluate(HeldToolChoreographer.CAT_LOCKED, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_PICKAXE, HeldToolChoreographer.CAT_NONE,
				true, false, 0.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
				HumanoidArm.RIGHT, HumanoidArm.RIGHT, 0.25f, false, SwingAnimationType.WHACK, null, ItemUseAnimation.NONE, 0, 1.2f, false, true, 0, 0, 0.02f);
		}
		assertTrue(pick.isActionActive(HumanoidArm.RIGHT));
		assertTrue(pick.rightArmXRot < -1.8f, "Pickaxe wind-up should lift high overhead, got " + pick.rightArmXRot);

		// Axe breaking a block -> flat horizontal sideways chop (zRot ~ -1.6)
		axeBlockChop.evaluate(HeldToolChoreographer.CAT_LOCKED, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_AXE, HeldToolChoreographer.CAT_NONE,
			true, false, 0.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
			HumanoidArm.RIGHT, HumanoidArm.RIGHT, 0.05f, true, SwingAnimationType.WHACK, null, ItemUseAnimation.NONE, 0, 1.2f, false, true, 0, 0, 0.02f);
		for (int i = 0; i < 8; i++) {
			axeBlockChop.evaluate(HeldToolChoreographer.CAT_LOCKED, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_AXE, HeldToolChoreographer.CAT_NONE,
				true, false, 0.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
				HumanoidArm.RIGHT, HumanoidArm.RIGHT, 0.25f, false, SwingAnimationType.WHACK, null, ItemUseAnimation.NONE, 0, 1.2f, false, true, 0, 0, 0.02f);
		}
		assertTrue(axeBlockChop.rightArmZRot < -1.25f, "Axe chopping block should lay blade horizontal inward, got " + axeBlockChop.rightArmZRot);

		// Axe attacking mob/air -> heavy top-down overhead cleave (high -xRot wind-up, upright zRot)
		axeMobCleave.evaluate(HeldToolChoreographer.CAT_LOCKED, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_AXE, HeldToolChoreographer.CAT_NONE,
			true, false, 0.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
			HumanoidArm.RIGHT, HumanoidArm.RIGHT, 0.05f, true, SwingAnimationType.WHACK, null, ItemUseAnimation.NONE, 0, 1.2f, true, false, 0, 0, 0.02f);
		for (int i = 0; i < 8; i++) {
			axeMobCleave.evaluate(HeldToolChoreographer.CAT_LOCKED, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_AXE, HeldToolChoreographer.CAT_NONE,
				true, false, 0.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
				HumanoidArm.RIGHT, HumanoidArm.RIGHT, 0.25f, false, SwingAnimationType.WHACK, null, ItemUseAnimation.NONE, 0, 1.2f, true, false, 0, 0, 0.02f);
		}
		assertTrue(axeMobCleave.rightArmXRot < -2.1f, "Axe combat cleave should lift high overhead, got " + axeMobCleave.rightArmXRot);

		shovel.evaluate(HeldToolChoreographer.CAT_LOCKED, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_SHOVEL, HeldToolChoreographer.CAT_NONE,
			true, false, 0.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
			HumanoidArm.RIGHT, HumanoidArm.RIGHT, 0.05f, true, SwingAnimationType.WHACK, null, ItemUseAnimation.NONE, 0, 1.0f, false, true, 0, 0, 0.02f);
		for (int i = 0; i < 15; i++) {
			shovel.evaluate(HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_SHOVEL, HeldToolChoreographer.CAT_NONE,
				true, false, 1.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
				HumanoidArm.RIGHT, null, 0.0f, false, SwingAnimationType.NONE, null, ItemUseAnimation.NONE, 0, 1.0f, false, true, 0, 0, 0.02f);
		}
		assertTrue(shovel.isActionActive(HumanoidArm.RIGHT), "Shovel action should outlive Vanilla's 6-tick swing smoothly");
		assertTrue(shovel.rightArmXRot < -1.2f && shovel.rightArmZRot > 0.40f,
			"Shovel should scoop from ground up into air/side, got X=" + shovel.rightArmXRot + " Z=" + shovel.rightArmZRot);

		polearm.evaluate(HeldToolChoreographer.CAT_LOCKED, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_POLEARM, HeldToolChoreographer.CAT_NONE,
			true, false, 0.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
			HumanoidArm.RIGHT, HumanoidArm.RIGHT, 0.05f, true, SwingAnimationType.WHACK, null, ItemUseAnimation.NONE, 0, 1.1f, true, false, 0, 0, 0.02f);
		for (int i = 0; i < 9; i++) {
			polearm.evaluate(HeldToolChoreographer.CAT_LOCKED, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_POLEARM, HeldToolChoreographer.CAT_NONE,
				true, false, 0.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
				HumanoidArm.RIGHT, HumanoidArm.RIGHT, 0.35f, false, SwingAnimationType.WHACK, null, ItemUseAnimation.NONE, 0, 1.1f, true, false, 0, 0, 0.02f);
		}
		assertTrue(polearm.rightArmZOff < -1.5f, "Polearm thrust should project strongly forward (-Z), got " + polearm.rightArmZOff);

		// Verify look-directed procedural block placement: looking up reaches higher (-xRot) than looking down
		HeldToolChoreographer placeUp = new HeldToolChoreographer();
		HeldToolChoreographer placeDown = new HeldToolChoreographer();
		placeUp.evaluate(HeldToolChoreographer.CAT_LOCKED, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_BLOCK, HeldToolChoreographer.CAT_NONE,
			true, false, 0.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
			HumanoidArm.RIGHT, HumanoidArm.RIGHT, 0.05f, true, SwingAnimationType.WHACK, null, ItemUseAnimation.NONE, 0, 1.0f, false, true, -0.85f, 0.0f, 0.02f);
		placeDown.evaluate(HeldToolChoreographer.CAT_LOCKED, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_BLOCK, HeldToolChoreographer.CAT_NONE,
			true, false, 0.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
			HumanoidArm.RIGHT, HumanoidArm.RIGHT, 0.05f, true, SwingAnimationType.WHACK, null, ItemUseAnimation.NONE, 0, 1.0f, false, true, 0.85f, 0.0f, 0.02f);
		for (int i = 0; i < 7; i++) {
			placeUp.evaluate(HeldToolChoreographer.CAT_LOCKED, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_BLOCK, HeldToolChoreographer.CAT_NONE,
				true, false, 0.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
				HumanoidArm.RIGHT, HumanoidArm.RIGHT, 0.35f, false, SwingAnimationType.WHACK, null, ItemUseAnimation.NONE, 0, 1.0f, false, true, -0.85f, 0.0f, 0.02f);
			placeDown.evaluate(HeldToolChoreographer.CAT_LOCKED, HeldToolChoreographer.CAT_NONE, HeldToolChoreographer.CAT_BLOCK, HeldToolChoreographer.CAT_NONE,
				true, false, 0.0f, 1.0f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1.0f, 0, false,
				HumanoidArm.RIGHT, HumanoidArm.RIGHT, 0.35f, false, SwingAnimationType.WHACK, null, ItemUseAnimation.NONE, 0, 1.0f, false, true, 0.85f, 0.0f, 0.02f);
		}
		assertTrue(placeUp.rightArmXRot < placeDown.rightArmXRot - 1.0f,
			"Placing block while looking up must reach higher than looking down: up=" + placeUp.rightArmXRot + " down=" + placeDown.rightArmXRot);
		assertTrue(placeUp.rightArmZOff < -1.0f && placeDown.rightArmZOff < -1.0f, "Block placement should reach forward along gaze");
	}
}
