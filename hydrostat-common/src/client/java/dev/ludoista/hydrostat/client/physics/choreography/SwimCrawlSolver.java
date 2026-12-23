package dev.ludoista.hydrostat.client.physics.choreography;

import dev.ludoista.hydrostat.client.physics.math.HydrostatMath;
import dev.ludoista.hydrostat.client.physics.probe.EnvironmentContextProbe;
import dev.ludoista.hydrostat.client.physics.probe.FootGroundProbe;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;

/**
 * Zero-allocation underwater wall-upright / seafloor / ceiling pitch and surface/crawl
 * body orientation solver.
 */
public final class SwimCrawlSolver {
	private static final float DEG_TO_RAD = Mth.PI / 180.0f;

	public float smoothSwimBlend;
	public float smoothSwimPitchDeg;
	public float swimBankRollDeg;
	public float swimWallUpright;
	private float swimFloorFlatten;
	public float swimCeilingDropBlocks;
	private float smoothCrawlWeight;
	public float activeCrawlBlend;

	// Derived per-frame convenience outputs
	public float swimBlend;
	public float nonSwimWeight = 1.0f;
	public float crawlBlend;
	public float waterSwimBlend;
	public float nonWaterSwimWeight = 1.0f;
	public boolean isCrawling;

	public void reset() {
		this.smoothSwimBlend = 0.0f;
		this.smoothSwimPitchDeg = 0.0f;
		this.swimBankRollDeg = 0.0f;
		this.swimWallUpright = 0.0f;
		this.swimFloorFlatten = 0.0f;
		this.swimCeilingDropBlocks = 0.0f;
		this.smoothCrawlWeight = 0.0f;
		this.activeCrawlBlend = 0.0f;
		this.swimBlend = 0.0f;
		this.nonSwimWeight = 1.0f;
		this.crawlBlend = 0.0f;
		this.waterSwimBlend = 0.0f;
		this.nonWaterSwimWeight = 1.0f;
		this.isCrawling = false;
	}

	public void update(
		EnvironmentContextProbe envProbe,
		FootGroundProbe footProbe,
		Level level,
		boolean isMounted,
		boolean inWater,
		boolean isVisuallySwimming,
		boolean poseIsSwimming,
		float swimAmount,
		float lookPitchDeg,
		double curX,
		double curY,
		double curZ,
		float forwardX,
		float forwardZ,
		float yawRateRad,
		float turnLeanIntensity,
		float globalIntensity,
		float dt
	) {
		boolean exitingWaterToLand = !inWater && !isVisuallySwimming;
		float rawSwimTarget = (isMounted || exitingWaterToLand)
			? 0.0f
			: (isVisuallySwimming ? Math.max(swimAmount, 0.25f) : swimAmount);
		float swimLerpRate = exitingWaterToLand
			? 22.0f
			: (rawSwimTarget > this.smoothSwimBlend ? 6.5f : 11.0f);
		this.smoothSwimBlend += (rawSwimTarget - this.smoothSwimBlend) * clamp(dt * swimLerpRate, 0.0f, 1.0f);
		if (rawSwimTarget <= 1.0e-4f && this.smoothSwimBlend < 0.004f) {
			this.smoothSwimBlend = 0.0f;
		}
		this.swimBlend = HydrostatMath.smoothstep(0.08f, 0.88f, this.smoothSwimBlend);
		this.nonSwimWeight = 1.0f - this.swimBlend;
		this.isCrawling = !isMounted && !inWater && (isVisuallySwimming || poseIsSwimming);
		float targetCrawlWeight = this.isCrawling ? 1.0f : 0.0f;
		this.smoothCrawlWeight += (targetCrawlWeight - this.smoothCrawlWeight) * clamp(dt * (this.isCrawling ? 12.0f : 10.0f), 0.0f, 1.0f);
		if (!this.isCrawling && this.smoothCrawlWeight < 0.004f) {
			this.smoothCrawlWeight = 0.0f;
		}
		this.crawlBlend = this.swimBlend * this.smoothCrawlWeight;
		this.waterSwimBlend = this.swimBlend * (1.0f - this.smoothCrawlWeight);
		this.nonWaterSwimWeight = 1.0f - this.waterSwimBlend;
		this.activeCrawlBlend = this.crawlBlend;

		// Content-aware swimming against walls, seafloor & ceilings (replaces old ball-tuck):
		// 1. Facing a solid wall underwater -> smoothly rise upright (~-18 deg), ready to resume swimming without clipping the wall.
		// 2. Close to the seafloor or ceiling -> flatten horizontally (-90 deg) parallel to the surface and keep clearance so head/feet never clip.
		float targetSwimWallUpright = 0.0f;
		float targetSwimFloorFlatten = 0.0f;
		float targetSwimCeilingDrop = 0.0f;
		if (inWater && this.swimBlend > 0.05f && level != null) {
			float ceilDist = envProbe.measureSwimCeilingClearance(level, curX, curY, curZ, forwardX, forwardZ);
			if (lookPitchDeg < 42.0f) {
				float lookPitchRad = clamp(lookPitchDeg, -45.0f, 25.0f) * DEG_TO_RAD;
				float cosLookP = Mth.cos(lookPitchRad);
				float look3DX = forwardX * cosLookP;
				float look3DY = -Mth.sin(lookPitchRad);
				float look3DZ = forwardZ * cosLookP;
				double waistY = curY + 0.34;
				if (envProbe.isPointInsideSolid(level, curX + look3DX * 0.48, waistY + look3DY * 0.48, curZ + look3DZ * 0.48)) {
					targetSwimWallUpright = 1.0f;
				} else if (envProbe.isPointInsideSolid(level, curX + look3DX * 0.82, waistY + look3DY * 0.82, curZ + look3DZ * 0.82)) {
					targetSwimWallUpright = 0.78f;
				} else if (envProbe.isPointInsideSolid(level, curX + look3DX * 1.15, waistY + look3DY * 1.15, curZ + look3DZ * 1.15)) {
					targetSwimWallUpright = 0.40f;
				}
				targetSwimWallUpright *= this.swimBlend * (1.0f - HydrostatMath.smoothstep(26.0f, 42.0f, lookPitchDeg));
				if (ceilDist < 1.35f) {
					// Low ceiling above a wall (e.g. underwater tunnel dead-end): prevent rising upright into the ceiling
					targetSwimWallUpright *= 1.0f - HydrostatMath.smoothstep(1.35f, 0.78f, ceilDist) * 0.90f;
				}
			}

			double floorY = footProbe.sampleGroundY(level, curX, curY, curZ, 0.25, 1.35);
			if (!Double.isNaN(floorY)) {
				float floorDist = (float) (curY - floorY);
				if (floorDist < 1.15f) {
					float floorProx = HydrostatMath.smoothstep(1.15f, 0.25f, floorDist);
					float tiltRisk = Math.max(
						HydrostatMath.smoothstep(4.0f, 34.0f, lookPitchDeg),
						HydrostatMath.smoothstep(0.65f, 0.20f, floorDist) * HydrostatMath.smoothstep(-6.0f, -32.0f, lookPitchDeg)
					);
					targetSwimFloorFlatten = floorProx * tiltRisk * this.swimBlend * (1.0f - targetSwimWallUpright);
				}
			}

			if (ceilDist < 1.30f) {
				float ceilProx = HydrostatMath.smoothstep(1.30f, 0.55f, ceilDist);
				float ceilTiltRisk = Math.max(
					HydrostatMath.smoothstep(-2.0f, -26.0f, lookPitchDeg),
					HydrostatMath.smoothstep(0.95f, 0.52f, ceilDist) * HydrostatMath.smoothstep(4.0f, 28.0f, lookPitchDeg)
				);
				float targetSwimCeilingFlatten = ceilProx * ceilTiltRisk * this.swimBlend;
				targetSwimFloorFlatten = Math.max(targetSwimFloorFlatten, targetSwimCeilingFlatten);
				if (ceilDist < 0.88f) {
					targetSwimCeilingDrop = clamp((0.88f - ceilDist) * 0.45f, 0.0f, 0.22f) * this.swimBlend;
				}
			}
		}
		this.swimWallUpright += (targetSwimWallUpright - this.swimWallUpright) * clamp(dt * 8.0f, 0.0f, 1.0f);
		if (targetSwimWallUpright <= 1.0e-4f && this.swimWallUpright < 0.004f) {
			this.swimWallUpright = 0.0f;
		}
		this.swimFloorFlatten += (targetSwimFloorFlatten - this.swimFloorFlatten) * clamp(dt * 9.0f, 0.0f, 1.0f);
		if (targetSwimFloorFlatten <= 1.0e-4f && this.swimFloorFlatten < 0.004f) {
			this.swimFloorFlatten = 0.0f;
		}
		this.swimCeilingDropBlocks += (targetSwimCeilingDrop - this.swimCeilingDropBlocks) * clamp(dt * 12.0f, 0.0f, 1.0f);
		if (targetSwimCeilingDrop <= 1.0e-4f && this.swimCeilingDropBlocks < 0.002f) {
			this.swimCeilingDropBlocks = 0.0f;
		}

		float effectiveSwimLookPitch = Mth.lerp(this.swimFloorFlatten, lookPitchDeg, 0.0f);
		float baseSwimPitch = inWater ? (-90.0f - effectiveSwimLookPitch) : -90.0f;
		float uprightReadyPitch = -18.0f;
		float targetSwimPitch = Mth.lerp(this.swimWallUpright, baseSwimPitch, uprightReadyPitch) * this.smoothSwimBlend;
		float swimPitchRate = exitingWaterToLand ? 26.0f : 10.5f;
		this.smoothSwimPitchDeg += (targetSwimPitch - this.smoothSwimPitchDeg) * clamp(dt * swimPitchRate, 0.0f, 1.0f);
		if (this.smoothSwimBlend <= 1.0e-4f && Math.abs(this.smoothSwimPitchDeg) < 0.05f) {
			this.smoothSwimPitchDeg = 0.0f;
		}
		float targetSwimBank = clamp(yawRateRad * 12.0f, -24.0f, 24.0f)
			* this.smoothSwimBlend
			* (1.0f - this.swimWallUpright * 0.85f)
			* (1.0f - this.smoothCrawlWeight * 0.90f)
			* turnLeanIntensity
			* globalIntensity;
		this.swimBankRollDeg += (targetSwimBank - this.swimBankRollDeg) * clamp(dt * 7.5f, 0.0f, 1.0f);
	}

	private static float clamp(float value, float min, float max) {
		return HydrostatMath.clampFiniteZero(value, min, max);
	}
}
