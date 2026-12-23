package dev.ludoista.parcours.client.mixin;

import dev.ludoista.parcours.client.camera.ParkourCameraController;
import dev.ludoista.parcours.client.compat.FlashbackParcoursCompat;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * First-person camera smoothing & subtle vault roll on {@link Camera} for Minecraft 26.3.
 * Injects at {@code TAIL} of {@code Camera#alignWithEntity(F)V} so both step-up vertical
 * compensation and roll update {@code rotation}, basis vectors, and {@code matrixPropertiesDirty}.
 */
@Mixin(Camera.class)
public abstract class CameraRollMixin {
	@Shadow
	@Final
	private static Vector3fc FORWARDS;

	@Shadow
	@Final
	private static Vector3fc UP;

	@Shadow
	@Final
	private static Vector3fc LEFT;

	@Shadow
	private Vec3 position;

	@Shadow
	@Final
	private Quaternionf rotation;

	@Shadow
	@Final
	private Vector3f forwards;

	@Shadow
	@Final
	private Vector3f up;

	@Shadow
	@Final
	private Vector3f left;

	@Shadow
	private int matrixPropertiesDirty;

	@Shadow
	@Final
	private Minecraft minecraft;

	@Shadow
	protected abstract void setPosition(double x, double y, double z);

	@Inject(method = "alignWithEntity(F)V", at = @At("TAIL"))
	private void parcours$applyFirstPersonCameraEffects(float partialTick, CallbackInfo ci) {
		if (FlashbackParcoursCompat.isInReplay()) {
			return;
		}
		ParkourCameraController.updateFrame();

		if (!this.minecraft.options.getCameraType().isFirstPerson()) {
			return;
		}

		float compY = ParkourCameraController.getStepCompensationY();
		float leanX = ParkourCameraController.getLeanOutOffsetX();
		float leanZ = ParkourCameraController.getLeanOutOffsetZ();
		if (Math.abs(compY) > 1.0e-4f || Math.abs(leanX) > 1.0e-4f || Math.abs(leanZ) > 1.0e-4f) {
			this.setPosition(this.position.x + leanX, this.position.y + compY, this.position.z + leanZ);
		}

		float rollRad = ParkourCameraController.getRollRadians();
		float pitchRad = ParkourCameraController.getPitchRadians();
		float yawRad = ParkourCameraController.getYawRadians();
		if (Math.abs(rollRad) > 1.0e-4f || Math.abs(pitchRad) > 1.0e-4f || Math.abs(yawRad) > 1.0e-4f) {
			if (Math.abs(yawRad) > 1.0e-4f) {
				this.rotation.rotateY(yawRad);
			}
			if (Math.abs(pitchRad) > 1.0e-4f) {
				// Positive pitchDeg dips camera downward (Camera#setRotation uses -xRot * DEG2RAD)
				this.rotation.rotateX(-pitchRad);
			}
			if (Math.abs(rollRad) > 1.0e-4f) {
				this.rotation.rotateZ(rollRad);
			}
			FORWARDS.rotate(this.rotation, this.forwards);
			UP.rotate(this.rotation, this.up);
			LEFT.rotate(this.rotation, this.left);
			this.matrixPropertiesDirty |= 3;
		}
	}
}
