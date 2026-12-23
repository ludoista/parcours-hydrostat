package dev.ludoista.parcours.client.debug;

import dev.ludoista.parcours.physics.bar.CeilingGripProbe;
import dev.ludoista.parcours.physics.bar.PoleProbe;
import dev.ludoista.parcours.physics.vault.DiveVaultProbe;
import dev.ludoista.parcours.physics.ledge.LedgeProbe;
import dev.ludoista.parcours.physics.vault.ObstacleProbe;
import dev.ludoista.parcours.physics.ground.UnderApertureProbe;
import dev.ludoista.parcours.physics.wall.WallRunProbe;
import dev.ludoista.parcours.state.ParkourState;
import java.util.Locale;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Modular, zero-side-effect diagnostic probe runner for the F8 telemetry analyzer.
 * Owns dedicated pre-allocated result buffers so live {@link ParkourState} probe state is never mutated.
 * Add new future probes here to automatically surface them in F8 logs without changing the core recorder.
 */
final class TelemetryProbeSuite {
	final UnderApertureProbe.Result under = new UnderApertureProbe.Result();
	final DiveVaultProbe.Result dive = new DiveVaultProbe.Result();
	final PoleProbe.Result pole = new PoleProbe.Result();
	final CeilingGripProbe.Result ceiling = new CeilingGripProbe.Result();
	final ObstacleProbe.Result obstacle = new ObstacleProbe.Result();
	final LedgeProbe.Result ledge = new LedgeProbe.Result();
	final WallRunProbe.Result wallRun = new WallRunProbe.Result();

	boolean underHit;
	boolean diveHit;
	boolean poleHit;
	boolean ceilingHit;
	boolean obstacleHit;
	boolean ledgeHit;
	boolean wallRunHit;

	private final StringBuilder sb = new StringBuilder(384);

	void sampleAll(LocalPlayer player, ParkourState state, double dirX, double dirZ) {
		Level level = player.level();
		double px = player.getX();
		double py = player.getY();
		double pz = player.getZ();
		double bodyH = player.getBbHeight();
		Vec3 vel = player.getDeltaMovement();
		boolean airborneAboveGround = !player.onGround() && state.coyoteTicks <= 0;

		this.underHit = UnderApertureProbe.probe(level, px, py, pz, dirX, dirZ, player.onGround(), this.under);
		this.diveHit = DiveVaultProbe.probe(level, px, py, pz, dirX, dirZ, false, this.dive);
		this.poleHit = PoleProbe.probe(level, px, py, pz, bodyH, airborneAboveGround, this.pole);
		this.ceilingHit = CeilingGripProbe.probe(level, px, py, pz, bodyH, this.ceiling);
		this.obstacleHit = ObstacleProbe.probe(
			level, px, py, pz, dirX, dirZ, state.vault.nextHandSide,
			player.isSprinting(), state.currentHorizontalSpeed, state.flow, this.obstacle
		);
		this.ledgeHit = !player.onGround() && LedgeProbe.probe(
			level, px, py, pz, dirX, dirZ, vel.y, false,
			state.vault.airborneFromVault, state.vault.vaultAirTicks, state.cat.cooldownTicks, this.ledge
		);
		this.wallRunHit = !player.onGround() && WallRunProbe.probe(
			level, px, py, pz, dirX, dirZ,
			state.wallRun.hasLastWallNormal, state.wallRun.lastWallNormalX, state.wallRun.lastWallNormalZ,
			this.wallRun
		);
	}

	String formatCompactSummary() {
		this.sb.setLength(0);
		if (this.underHit) {
			appendSep();
			this.sb.append(String.format(
				Locale.ROOT, "under=OK(lin=%.2f sill=%s/%.2f win=%.2f d=%.2f..%.2f)",
				this.under.lintelBottomY, this.under.hasSill, this.under.sillTopY,
				this.under.windowHeight, this.under.barStartDist, this.under.barEndDist
			));
		} else if (!"NO_LINTEL".equals(this.under.diagReason) && !this.under.diagReason.isEmpty()) {
			appendSep();
			this.sb.append(String.format(
				Locale.ROOT, "under=FAIL(%s lin=%.2f sill=%s/%.2f)",
				this.under.diagReason, this.under.lintelBottomY, this.under.hasSill, this.under.sillTopY
			));
		}

		if (this.diveHit) {
			appendSep();
			this.sb.append(String.format(
				Locale.ROOT, "dive=OK(sillH=%.2f win=%.2f depth=%.2f dot=%.2f d=%.2f..%.2f)",
				this.dive.sillHeight, this.dive.windowHeight, this.dive.sillDepth,
				this.dive.approachDot, this.dive.barStartDist, this.dive.barEndDist
			));
		}

		if (this.poleHit) {
			appendSep();
			this.sb.append(String.format(
				Locale.ROOT, "pole=OK(pos=(%d,%d,%d) d=%.2f y=[%.2f..%.2f] orbClr=%s)",
				this.pole.blockX, this.pole.blockY, this.pole.blockZ,
				this.pole.dist, this.pole.bottomY, this.pole.topY, this.pole.orbitalClearance
			));
		}

		if (this.ceilingHit) {
			appendSep();
			this.sb.append(String.format(
				Locale.ROOT, "ceil=OK(pos=(%d,%d,%d) gripY=%.2f)",
				this.ceiling.blockX, this.ceiling.blockY, this.ceiling.blockZ, this.ceiling.gripBottomY
			));
		}

		if (this.obstacleHit) {
			appendSep();
			this.sb.append(String.format(
				Locale.ROOT, "vault=%s(h=%.2f d=%.2f depth=%.2f pt=%s dot=%.2f standClr=%s)",
				this.obstacle.vaultType, this.obstacle.obstacleHeight, this.obstacle.distToFace,
				this.obstacle.obstacleDepth, this.obstacle.passThrough, this.obstacle.approachDot,
				this.obstacle.hasStandingClearance
			));
		}

		if (this.ledgeHit) {
			appendSep();
			this.sb.append(String.format(
				Locale.ROOT, "ledge=OK(topY=%.2f n=(%.1f,%.1f) standClr=%s)",
				this.ledge.ledgeTopY, this.ledge.faceNormalX, this.ledge.faceNormalZ, this.ledge.hasStandingClearance
			));
		}

		if (this.wallRunHit) {
			appendSep();
			this.sb.append(String.format(
				Locale.ROOT, "wrun=OK(side=%d d=%.2f n=(%.1f,%.1f))",
				this.wallRun.wallSide, this.wallRun.distToWall,
				this.wallRun.wallNormalX, this.wallRun.wallNormalZ
			));
		}

		return this.sb.length() == 0 ? "NONE" : this.sb.toString();
	}

	String formatHudTag() {
		if (this.poleHit && this.ceilingHit) {
			return "POLE+CEIL";
		}
		if (this.poleHit) {
			return this.pole.orbitalClearance ? "POLE(ORB)" : "POLE(HOLD)";
		}
		if (this.ceilingHit) {
			return "CEIL";
		}
		if (this.diveHit) {
			return "DIVE";
		}
		if (this.underHit) {
			return "UNDER";
		}
		if (this.obstacleHit) {
			return "V:" + this.obstacle.vaultType;
		}
		if (this.ledgeHit) {
			return "LEDGE";
		}
		if (this.wallRunHit) {
			return "WRUN";
		}
		return this.under.diagReason.isEmpty() ? "-" : this.under.diagReason;
	}

	private void appendSep() {
		if (this.sb.length() > 0) {
			this.sb.append(' ');
		}
	}
}
