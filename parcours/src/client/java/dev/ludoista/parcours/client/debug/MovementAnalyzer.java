package dev.ludoista.parcours.client.debug;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ludoista.hydrostat.api.HydrostatApi;
import dev.ludoista.hydrostat.api.HydrostatProvider;
import dev.ludoista.parcours.ParcoursMod;
import dev.ludoista.parcours.registry.ParcoursBlockTags;
import dev.ludoista.parcours.physics.FlowMotor;
import dev.ludoista.parcours.state.CatState;
import dev.ludoista.parcours.state.ParkourActor;
import dev.ludoista.parcours.state.ParkourMode;
import dev.ludoista.parcours.state.ParkourState;
import dev.ludoista.parcours.state.Posture;
import dev.ludoista.parcours.state.VaultType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * General-purpose, versioned (schema v2) in-game F8 telemetry & diagnostic analyzer for Parcours + Hydrostat.
 * Records per-tick kinematics, full modular {@link ParkourState} sub-blocks, multi-probe environment hits
 * ({@link TelemetryProbeSuite}), 64-float Hydrostat pose snapshots + 3D hand/anchor errors + snap detection
 * ({@link TelemetryPoseEvaluator}), automatic state-transition and anomaly events, tagged 3D block grids
 * ({@code Y-1..Y+3}), and a {@link TelemetrySummary} footer.
 */
public final class MovementAnalyzer {
	public static final int SCHEMA_VERSION = 2;
	private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
	private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(
		Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "debug")
	);

	private static KeyMapping f8ToggleKey;
	private static boolean recording;
	private static int recordedTicks;
	private static String lastHudDiag = "";
	private static boolean lastHudAlert;

	private static final StringBuilder LOG_BUFFER = new StringBuilder(65536);
	private static final float[] POSE_BUF = new float[HydrostatApi.DEBUG_SNAPSHOT_EXTENDED_LEN];
	private static final BlockPos.MutableBlockPos SCAN_POS = new BlockPos.MutableBlockPos();
	private static final StringBuilder CLIP_SB = new StringBuilder(256);
	private static final StringBuilder SUB_SB = new StringBuilder(256);

	private static final TelemetryProbeSuite PROBES = new TelemetryProbeSuite();
	private static final TelemetryPoseEvaluator POSE_EVAL = new TelemetryPoseEvaluator();
	private static final TelemetrySummary SUMMARY = new TelemetrySummary();

	// Previous tick tracking for transition & anomaly detection
	private static boolean hasPrevTick;
	private static double prevX, prevY, prevZ;
	private static double prevVx, prevVz;
	private static ParkourMode prevMode = ParkourMode.NONE;
	private static Posture prevPosture = Posture.STANDING;
	private static Pose prevEntityPose = Pose.STANDING;
	private static CatState prevCatState = CatState.NONE;
	private static VaultType prevVaultType = VaultType.NONE;
	private static String prevBarSub = "NONE";
	private static boolean prevInertActive;

	private static int lastGridBx = Integer.MIN_VALUE;
	private static int lastGridBy = Integer.MIN_VALUE;
	private static int lastGridBz = Integer.MIN_VALUE;
	private static ParkourMode lastGridMode = ParkourMode.NONE;

	private MovementAnalyzer() {
	}

	public static void register() {
		f8ToggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
			"key.parcours.f8_analyzer",
			InputConstants.Type.KEYBOARD,
			InputConstants.KEY_F8,
			CATEGORY
		));

		ClientTickEvents.END_CLIENT_TICK.register(MovementAnalyzer::onEndClientTick);
		HudElementRegistry.addLast(
			Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "f8_analyzer_hud"),
			(guiGraphics, deltaTracker) -> {
				if (!recording) {
					return;
				}
				Minecraft mc = Minecraft.getInstance();
				String text = "[REC F8 v" + SCHEMA_VERSION + " | " + recordedTicks + "t] " + lastHudDiag;
				int width = mc.font.width(text) + 10;
				guiGraphics.fill(6, 6, 6 + width, 20, 0xAA10141A);
				guiGraphics.text(mc.font, text, 11, 9, lastHudAlert ? 0xFFFF5555 : 0xFF55FF88, true);
			}
		);
	}

	/** Zero-overhead gate for callers constructing diagnostic event strings. */
	public static boolean isRecording() {
		return recording;
	}

	public static void logEvent(String event) {
		if (!recording) {
			return;
		}
		SUMMARY.recordEvent(event);
		LOG_BUFFER.append("  EVENT t=").append(recordedTicks).append(' ').append(event).append('\n');
		ParcoursMod.LOGGER.info("[Parcours-F8] EVENT t={} {}", recordedTicks, event);
	}

	public static void stopOnDisconnect() {
		if (recording) {
			flushAndStop(Minecraft.getInstance(), null);
		}
	}

	private static void onEndClientTick(Minecraft mc) {
		LocalPlayer player = mc.player;
		while (f8ToggleKey != null && f8ToggleKey.consumeClick()) {
			if (!recording) {
				startRecording(player);
			} else {
				flushAndStop(mc, player);
			}
		}

		if (!recording || player == null || mc.isPaused()) {
			return;
		}

		recordTick(player);
	}

	private static void startRecording(LocalPlayer player) {
		recording = true;
		recordedTicks = 0;
		lastHudDiag = "waiting...";
		lastHudAlert = false;
		hasPrevTick = false;
		prevMode = ParkourMode.NONE;
		prevPosture = Posture.STANDING;
		prevEntityPose = Pose.STANDING;
		prevCatState = CatState.NONE;
		prevVaultType = VaultType.NONE;
		prevBarSub = "NONE";
		prevInertActive = false;
		lastGridBx = Integer.MIN_VALUE;
		lastGridBy = Integer.MIN_VALUE;
		lastGridBz = Integer.MIN_VALUE;
		lastGridMode = ParkourMode.NONE;
		POSE_EVAL.reset();
		SUMMARY.reset();

		LOG_BUFFER.setLength(0);
		LOG_BUFFER.append("# Parcours + Hydrostat F8 Deep Telemetry Log\n");
		LOG_BUFFER.append("# schema_version=").append(SCHEMA_VERSION)
			.append(" hydrostat_api=").append(HydrostatProvider.get().apiVersion())
			.append(" started=").append(LocalDateTime.now().format(FILE_TS)).append('\n');
		LOG_BUFFER.append("# Sections per tick: CORE(pos/aabb/pose/vel/env/col/in/st) | SUB(active maneuver state) | PROBES(all active hits) | ANIM(64-float Hydrostat + 3D hands/anchorErr/snap/clip) | GRID(Y-1..Y+3 with tags: P=pole G=ceil B=both #=full ==partial ~=noCol @=player)\n");
		if (player != null) {
			player.sendSystemMessage(Component.literal("[Parcours F8 v" + SCHEMA_VERSION + "] Gravacao iniciada (telemetria geral + probes + animacao 3D + anomalias). Aperte F8 para salvar."));
		}
		ParcoursMod.LOGGER.info("[Parcours-F8] Recording started (schema v{}).", SCHEMA_VERSION);
	}

	private static void flushAndStop(Minecraft mc, LocalPlayer player) {
		recording = false;
		SUMMARY.appendTo(LOG_BUFFER);
		Path logsDir = mc.gameDirectory.toPath().resolve("logs");
		Path outFile = logsDir.resolve("parcours_f8_" + LocalDateTime.now().format(FILE_TS) + ".log");
		try {
			Files.createDirectories(logsDir);
			Files.writeString(outFile, LOG_BUFFER.toString(), StandardCharsets.UTF_8);
			String absPath = outFile.toAbsolutePath().toString();
			ParcoursMod.LOGGER.info("[Parcours-F8] Saved {} ticks ({} anomalies) to {}", recordedTicks, SUMMARY.getTotalAnomalies(), absPath);
			if (player != null) {
				player.sendSystemMessage(Component.literal(
					"[Parcours F8] Log salvo (" + recordedTicks + "t, " + SUMMARY.getTotalAnomalies() + " anomalias): " + absPath
				));
			}
		} catch (IOException ex) {
			ParcoursMod.LOGGER.error("[Parcours-F8] Failed to save log", ex);
			if (player != null) {
				player.sendSystemMessage(Component.literal("[Parcours F8] Erro ao salvar log: " + ex.getMessage()));
			}
		}
		LOG_BUFFER.setLength(0);
		lastHudDiag = "";
		lastHudAlert = false;
	}

	private static void recordTick(LocalPlayer player) {
		ParkourState state = ((ParkourActor) player).parcours$getState();
		Level level = player.level();
		Vec3 vel = player.getDeltaMovement();
		Vec2 moveVec = player.input.getMoveVector();
		boolean jump = player.input.keyPresses.jump();
		boolean shift = player.input.keyPresses.shift();
		boolean sprint = player.isSprinting();

		float yawRad = player.getYRot() * Mth.DEG_TO_RAD;
		float sinY = Mth.sin(yawRad);
		float cosY = Mth.cos(yawRad);
		double dirX = moveVec.y > 0.1f ? (moveVec.x * cosY - moveVec.y * sinY) : (-sinY);
		double dirZ = moveVec.y > 0.1f ? (moveVec.y * cosY + moveVec.x * sinY) : (cosY);

		PROBES.sampleAll(player, state, dirX, dirZ);

		AABB box = player.getBoundingBox();
		double boxH = box.maxY - box.minY;
		double floorY = sampleNearestFloorY(level, player.getX(), box.minY, player.getZ());
		double ceilY = sampleNearestCeilingY(level, player.getX(), box.minY + 0.10, player.getZ());
		double headroom = Double.isNaN(ceilY) ? Double.POSITIVE_INFINITY : (ceilY - box.maxY);
		boolean canStand = FlowMotor.canStandUp(player);

		String aabbClip = scanAabbCollisions(level, box);
		boolean aabbClipped = !aabbClip.isEmpty();
		boolean hasPose = HydrostatProvider.get().copyDebugPoseSnapshot(player.getId(), POSE_BUF);
		boolean inertActive = hasPose && POSE_BUF[46] > 0.5f;

		// 1. Automatic state transition logging
		String barSub = classifyBarSubState(state);
		if (hasPrevTick) {
			logTransitionsIfChanged(state, player.getPose(), barSub, inertActive);
		}

		// 2. Core tick line
		LOG_BUFFER.append(String.format(
			Locale.ROOT,
			"t=%04d pos=(%.3f,%.3f,%.3f) aabbY=[%.3f..%.3f](h=%.2f) pose=%s crouch=%s yBody=%.1f yHead=%.1f pitch=%.1f "
				+ "vel=(%.3f,%.3f,%.3f) hBps=%.2f gnd=%s fall=%.2f "
				+ "col=(h=%s,v=%s,minH=%s,canStand=%s,grace=%d) "
				+ "env=(flr=%.2f ceil=%s hd=%.2f) "
				+ "in=(f=%.2f,s=%.2f,jmp=%s,shf=%s,spr=%s) "
				+ "st=(mode=%s,post=%s,flow=%.2f,cmpMin=%d,coy=%d,stepH=%.2f/%d,supJmp=%d)%n",
			recordedTicks,
			player.getX(), player.getY(), player.getZ(),
			box.minY, box.maxY, boxH,
			player.getPose(), player.isCrouching(), player.yBodyRot, player.yHeadRot, player.getXRot(),
			vel.x, vel.y, vel.z,
			state.currentHorizontalSpeed,
			player.onGround(), player.fallDistance,
			player.horizontalCollision, player.verticalCollision, player.minorHorizontalCollision, canStand, state.moveValidationGraceTicks,
			floorY, Double.isNaN(ceilY) ? "INF" : String.format(Locale.ROOT, "%.2f", ceilY),
			Double.isInfinite(headroom) ? 99.0 : headroom,
			moveVec.y, moveVec.x, jump, shift, sprint,
			state.activeMode, state.posture, state.flow,
			state.compactMinTicks, state.coyoteTicks, state.vault.tempStepHeight, state.vault.stepHeightTicks, state.vault.suppressJumpTicks
		));

		// 3. Modular active maneuver sub-blocks (only prints active / non-idle subsystems)
		String subBlocks = formatActiveSubStates(player, state);
		if (!subBlocks.isEmpty()) {
			LOG_BUFFER.append("  sub: ").append(subBlocks).append('\n');
		}

		// 4. Multi-probe diagnostics
		String probeStr = PROBES.formatCompactSummary();
		if (!"NONE".equals(probeStr)) {
			LOG_BUFFER.append("  probes: ").append(probeStr).append('\n');
		}

		// 5. Hydrostat 64-float pose snapshot + 3D FK hands/anchor error + snap detection
		boolean visClip = false;
		boolean tickAnomaly = false;
		if (hasPose) {
			POSE_EVAL.evaluate(player, state, POSE_BUF);
			visClip = !POSE_EVAL.visClipStr.isEmpty();

			LOG_BUFFER.append(String.format(
				Locale.ROOT,
				"  anim: act=%s inert=%s(rem=%.2fs) pkW=%.2f cmpB=%.2f stepPx=%.2f legW=%.2f rArmW=%.2f lArmW=%.2f ceilClr=%.2f bodyRot=%.1f%n"
					+ "    weights=(under=%.2f[spin=%s] rollPh=%.2f dive=%.2f bar=%.2f[m=%d,ph=%.2f,pend=%.2f/%.2f] wrun=%.2f slide=%.2f cat=%.2f wk=%.2f)%n"
					+ "    body=(off=[%.2f,%.2f,%.2f] rot=[%.2f,%.2f,%.2f]) head=(off=[%.2f,%.2f,%.2f] rot=[%.2f,%.2f,%.2f])%n"
					+ "    rArm=(off=[%.2f,%.2f,%.2f] rot=[%.2f,%.2f,%.2f]) lArm=(off=[%.2f,%.2f,%.2f] rot=[%.2f,%.2f,%.2f])%n"
					+ "    rLeg=(off=[%.2f,%.2f,%.2f] rot=[%.2f,%.2f,%.2f]) lLeg=(off=[%.2f,%.2f,%.2f] rot=[%.2f,%.2f,%.2f])%n"
					+ "    visWorld=(headTopY=%.2f neckY=%.2f waistY=%.2f footRY=%.2f footLY=%.2f handR=(%.2f,%.2f,%.2f) handL=(%.2f,%.2f,%.2f))",
				POSE_BUF[45] > 0.5f, inertActive, POSE_BUF[HydrostatApi.IDX_INERTIALIZER_REMAINING_SEC],
				POSE_BUF[36], POSE_BUF[39], POSE_BUF[40], POSE_BUF[41],
				POSE_BUF[HydrostatApi.IDX_RIGHT_ARM_OVERRIDE_W], POSE_BUF[HydrostatApi.IDX_LEFT_ARM_OVERRIDE_W],
				POSE_BUF[HydrostatApi.IDX_LIVE_CEILING_CLEARANCE], POSE_BUF[47],
				POSE_BUF[37], POSE_BUF[HydrostatApi.IDX_UNDER_AXIAL_SPIN_ACTIVE] > 0.5f, POSE_BUF[38],
				POSE_BUF[HydrostatApi.IDX_DIVE_VAULT_WEIGHT], POSE_BUF[HydrostatApi.IDX_BAR_POLE_WEIGHT],
				(int) POSE_BUF[HydrostatApi.IDX_BAR_POLE_RENDER_MODE], POSE_BUF[HydrostatApi.IDX_BAR_POLE_CLIMB_PHASE],
				POSE_BUF[HydrostatApi.IDX_BAR_POLE_PENDULUM_PITCH], POSE_BUF[HydrostatApi.IDX_BAR_POLE_PENDULUM_ROLL],
				POSE_BUF[HydrostatApi.IDX_WALL_RUN_WEIGHT], POSE_BUF[HydrostatApi.IDX_SLIDE_WEIGHT],
				POSE_BUF[HydrostatApi.IDX_CAT_WEIGHT], POSE_BUF[HydrostatApi.IDX_WALL_KICK_WEIGHT],
				POSE_BUF[0], POSE_BUF[1], POSE_BUF[2], POSE_BUF[3], POSE_BUF[4], POSE_BUF[5],
				POSE_BUF[6], POSE_BUF[7], POSE_BUF[8], POSE_BUF[9], POSE_BUF[10], POSE_BUF[11],
				POSE_BUF[12], POSE_BUF[13], POSE_BUF[14], POSE_BUF[15], POSE_BUF[16], POSE_BUF[17],
				POSE_BUF[18], POSE_BUF[19], POSE_BUF[20], POSE_BUF[21], POSE_BUF[22], POSE_BUF[23],
				POSE_BUF[24], POSE_BUF[25], POSE_BUF[26], POSE_BUF[27], POSE_BUF[28], POSE_BUF[29],
				POSE_BUF[30], POSE_BUF[31], POSE_BUF[32], POSE_BUF[33], POSE_BUF[34], POSE_BUF[35],
				POSE_EVAL.headTopY, POSE_EVAL.neckY, POSE_EVAL.waistY, POSE_EVAL.footRY, POSE_EVAL.footLY,
				POSE_EVAL.handRX, POSE_EVAL.handRY, POSE_EVAL.handRZ,
				POSE_EVAL.handLX, POSE_EVAL.handLY, POSE_EVAL.handLZ
			));
			if (!POSE_EVAL.activeAnchorLabel.isEmpty()) {
				LOG_BUFFER.append(String.format(
					Locale.ROOT, " anchorErr[%s]=(R=%s,L=%s)",
					POSE_EVAL.activeAnchorLabel,
					Double.isNaN(POSE_EVAL.rightHandAnchorErr) ? "-" : String.format(Locale.ROOT, "%.2f", POSE_EVAL.rightHandAnchorErr),
					Double.isNaN(POSE_EVAL.leftHandAnchorErr) ? "-" : String.format(Locale.ROOT, "%.2f", POSE_EVAL.leftHandAnchorErr)
				));
			}
			if (visClip) {
				LOG_BUFFER.append(" CLIP_VIS=[").append(POSE_EVAL.visClipStr).append(']');
			}
			LOG_BUFFER.append('\n');

			if (!POSE_EVAL.snapDetail.isEmpty()) {
				SUMMARY.recordPoseSnap();
				tickAnomaly = true;
				LOG_BUFFER.append("  ANOMALY POSE_SNAP ").append(POSE_EVAL.snapDetail).append('\n');
			}
			if (POSE_EVAL.hasHandDetachAnomaly()) {
				SUMMARY.recordHandDetach();
				tickAnomaly = true;
				LOG_BUFFER.append(String.format(
					Locale.ROOT, "  ANOMALY HAND_ANCHOR_ERR[%s] R=%.2f L=%.2f (>%.2f)%n",
					POSE_EVAL.activeAnchorLabel,
					Double.isNaN(POSE_EVAL.rightHandAnchorErr) ? -1.0 : POSE_EVAL.rightHandAnchorErr,
					Double.isNaN(POSE_EVAL.leftHandAnchorErr) ? -1.0 : POSE_EVAL.leftHandAnchorErr,
					TelemetryPoseEvaluator.HAND_DETACH_THRESHOLD_BLOCKS
				));
			}
		}

		if (aabbClipped) {
			LOG_BUFFER.append("  CLIP_AABB=[").append(aabbClip).append("]\n");
		}

		// 6. Physics / Posture / Rubberband anomaly checks
		if (hasPrevTick) {
			double dX = player.getX() - prevX;
			double dZ = player.getZ() - prevZ;
			double prevSpeedSq = prevVx * prevVx + prevVz * prevVz;
			if (prevSpeedSq > 0.04) {
				double dot = dX * prevVx + dZ * prevVz;
				if (dot < -0.025) {
					SUMMARY.recordPosReversal();
					tickAnomaly = true;
					LOG_BUFFER.append(String.format(
						Locale.ROOT, "  ANOMALY POS_REVERSAL dPos=(%.3f,%.3f) prevVel=(%.3f,%.3f) dot=%.4f%n",
						dX, dZ, prevVx, prevVz, dot
					));
				}
			}
		}
		if (!Double.isNaN(ceilY) && (ceilY - box.minY) < 1.45 && (state.posture == Posture.STANDING || boxH > 1.05)) {
			SUMMARY.recordLowHeadroomStanding();
			tickAnomaly = true;
			LOG_BUFFER.append(String.format(
				Locale.ROOT, "  ANOMALY LOW_HEADROOM_STANDING post=%s boxH=%.2f ceilGap=%.2f pose=%s%n",
				state.posture, boxH, ceilY - box.minY, player.getPose()
			));
		}
		if (player.getPose() == Pose.SWIMMING && !player.isInWater() && !player.isSwimming()) {
			SUMMARY.recordDrySwimmingPose();
			tickAnomaly = true;
			LOG_BUFFER.append("  ANOMALY DRY_SWIMMING_POSE post=").append(state.posture).append('\n');
		}

		// 7. Tagged 3D surrounding block grid (Y-1..Y+3)
		int bx = Mth.floor(player.getX());
		int by = Mth.floor(player.getY());
		int bz = Mth.floor(player.getZ());
		boolean cellChanged = bx != lastGridBx || by != lastGridBy || bz != lastGridBz;
		boolean modeChanged = state.activeMode != lastGridMode;
		boolean interestingEnv = state.activeMode != ParkourMode.NONE
			|| state.cat.state != CatState.NONE
			|| state.vault.vaultActiveTicks > 0
			|| PROBES.poleHit || PROBES.ceilingHit || PROBES.diveHit || PROBES.underHit
			|| aabbClipped || visClip || tickAnomaly;
		if (interestingEnv && (cellChanged || modeChanged || aabbClipped || visClip || tickAnomaly)) {
			appendSurroundingBlockGrid(level, bx, by, bz, dirX, dirZ);
			lastGridBx = bx;
			lastGridBy = by;
			lastGridBz = bz;
		}
		lastGridMode = state.activeMode;

		// 8. Update session summary, previous-tick trackers, and HUD
		SUMMARY.recordTick(state.activeMode, state.posture, state.currentHorizontalSpeed, state.flow, aabbClipped, visClip);
		hasPrevTick = true;
		prevX = player.getX();
		prevY = player.getY();
		prevZ = player.getZ();
		prevVx = vel.x;
		prevVz = vel.z;
		prevMode = state.activeMode;
		prevPosture = state.posture;
		prevEntityPose = player.getPose();
		prevCatState = state.cat.state;
		prevVaultType = state.vault.activeVaultType;
		prevBarSub = barSub;
		prevInertActive = inertActive;

		lastHudAlert = aabbClipped || visClip || tickAnomaly;
		lastHudDiag = String.format(
			Locale.ROOT,
			"%.1fb/s fl=%.2f %s/%s h=%.2f hd=%.2f pr=%s %s",
			state.currentHorizontalSpeed,
			state.flow,
			state.activeMode,
			state.posture == Posture.COMPACT ? "CMP" : "STD",
			boxH,
			Double.isInfinite(headroom) ? 9.99 : headroom,
			PROBES.formatHudTag(),
			lastHudAlert ? ("ALERT(" + SUMMARY.getTotalAnomalies() + ")") : "OK"
		);

		recordedTicks++;
	}

	private static String classifyBarSubState(ParkourState state) {
		if (state.bar.poleSpinActive) return "POLE_SPIN";
		if (state.bar.poleHoldActive) return state.bar.firemanSliding ? "POLE_FIREMAN" : "POLE_HOLD";
		if (state.bar.ceilingGripActive) return "CEILING_GRIP";
		return "NONE";
	}

	private static void logTransitionsIfChanged(ParkourState state, Pose entityPose, String barSub, boolean inertActive) {
		SUB_SB.setLength(0);
		if (state.activeMode != prevMode) {
			appendTrans("mode", prevMode.name(), state.activeMode.name());
		}
		if (state.posture != prevPosture) {
			appendTrans("post", prevPosture.name(), state.posture.name());
		}
		if (entityPose != prevEntityPose) {
			appendTrans("pose", prevEntityPose.name(), entityPose.name());
		}
		if (state.cat.state != prevCatState) {
			appendTrans("cat", prevCatState.name(), state.cat.state.name());
		}
		if (state.vault.activeVaultType != prevVaultType) {
			appendTrans("vault", prevVaultType.name(), state.vault.activeVaultType.name());
		}
		if (!barSub.equals(prevBarSub)) {
			appendTrans("bar", prevBarSub, barSub);
		}
		if (inertActive != prevInertActive) {
			appendTrans("inert", String.valueOf(prevInertActive), String.valueOf(inertActive));
		}
		if (SUB_SB.length() > 0) {
			SUMMARY.recordTransition();
			LOG_BUFFER.append("  TRANSITION t=").append(recordedTicks).append(' ').append(SUB_SB).append('\n');
		}
	}

	private static void appendTrans(String key, String from, String to) {
		if (SUB_SB.length() > 0) {
			SUB_SB.append(' ');
		}
		SUB_SB.append(key).append(':').append(from).append("->").append(to);
	}

	private static String formatActiveSubStates(LocalPlayer player, ParkourState state) {
		SUB_SB.setLength(0);
		if (state.bar.isAnyActive() || state.bar.poleCooldownTicks > 0 || state.bar.ceilingCooldownTicks > 0) {
			double poleDist = state.bar.poleSpinActive || state.bar.poleHoldActive
				? Math.hypot(player.getX() - state.bar.poleX, player.getZ() - state.bar.poleZ) : 0.0;
			SUB_SB.append(String.format(
				Locale.ROOT,
				"bar=(spin=%s/%dt hold=%s fire=%s ceil=%s omega=%.3f theta=%.2f climb=%.1f pDist=%.2f pY=[%.2f..%.2f] cGripY=%.2f cSpd=%.2f cDist=%.2f cd=%d/%d reqSpc=%s)",
				state.bar.poleSpinActive, state.bar.spinTicks, state.bar.poleHoldActive, state.bar.firemanSliding,
				state.bar.ceilingGripActive, state.bar.orbitOmega, state.bar.orbitTheta, state.bar.climbInput,
				poleDist, state.bar.poleBottomY, state.bar.poleTopY,
				state.bar.ceilingGripY, state.bar.ceilingSpeedBps, state.bar.ceilingTraverseDist,
				state.bar.poleCooldownTicks, state.bar.ceilingCooldownTicks, state.bar.requireSpaceRelease
			));
		}
		if (state.dive.active || state.dive.diveCommitted || state.dive.cooldownTicks > 0) {
			appendSubSep();
			SUB_SB.append(String.format(
				Locale.ROOT,
				"dive=(act=%s/%dt commit=%s/%dt spd=%.2f sill=%.2f lin=%.2f endD=%.2f cd=%d)",
				state.dive.active, state.dive.diveTicks, state.dive.diveCommitted, state.dive.diveCommitAirTicks,
				state.dive.diveSpeedBpt * 20.0f, state.dive.diveSillTopY, state.dive.diveLintelBottomY,
				state.dive.diveEndDist, state.dive.cooldownTicks
			));
		}
		if (state.rollUnder.underActive || state.rollUnder.rollActive || state.rollUnder.rollArmedTicks > 0 || state.rollUnder.underCooldownTicks > 0) {
			appendSubSep();
			SUB_SB.append(String.format(
				Locale.ROOT,
				"ru=(under=%s/%dt lin=%.2f sill=%s/%.2f endD=%.2f uCd=%d roll=%s/%dt fromDive=%s arm=%d)",
				state.rollUnder.underActive, state.rollUnder.underTicks, state.rollUnder.underLintelBottomY,
				state.rollUnder.underHasSill, state.rollUnder.underSillTopY, state.rollUnder.underEndDist,
				state.rollUnder.underCooldownTicks, state.rollUnder.rollActive, state.rollUnder.rollTicks,
				state.rollUnder.rollFromDive, state.rollUnder.rollArmedTicks
			));
		}
		if (state.vault.vaultActiveTicks > 0 || state.vault.airborneFromVault) {
			appendSubSep();
			SUB_SB.append(String.format(
				Locale.ROOT,
				"vault=(type=%s/%dt hand=%d topY=%.2f pt=%s air=%s/%dt eff=%s/%s)",
				state.vault.activeVaultType, state.vault.vaultActiveTicks, state.vault.handSide, state.vault.obstacleTopY,
				state.vault.passThrough, state.vault.airborneFromVault, state.vault.vaultAirTicks,
				state.vault.vaultEffortEligible, state.vault.vaultEffortApplied
			));
		}
		if (state.cat.state != CatState.NONE || state.cat.cooldownTicks > 0) {
			appendSubSep();
			SUB_SB.append(String.format(
				Locale.ROOT,
				"cat=(%s climbT=%d trav=%.2f corner=%s cd=%d n=(%.1f,%.1f))",
				state.cat.state, state.cat.climbTicks, state.cat.traverseSpeed, state.cat.corner.turning,
				state.cat.cooldownTicks, state.cat.wallNormalX, state.cat.wallNormalZ
			));
		}
		if (state.wallRun.active || state.wallRun.cooldownTicks > 0) {
			appendSubSep();
			SUB_SB.append(String.format(
				Locale.ROOT,
				"wrun=(act=%s/%dt side=%d cd=%d)",
				state.wallRun.active, state.wallRun.ticks, state.wallRun.wallSide, state.wallRun.cooldownTicks
			));
		}
		if (state.slide.active || state.slide.cooldownTicks > 0) {
			appendSubSep();
			SUB_SB.append(String.format(
				Locale.ROOT,
				"slide=(act=%s down=%s pitch=%.2f commit=%d cd=%d)",
				state.slide.active, state.slide.onDownhillSlope, state.slide.slopePitchRad,
				state.slide.commitTicks, state.slide.cooldownTicks
			));
		}
		return SUB_SB.toString();
	}

	private static void appendSubSep() {
		if (SUB_SB.length() > 0) {
			SUB_SB.append(' ');
		}
	}

	private static String scanAabbCollisions(Level level, AABB box) {
		AABB inner = box.deflate(1.0e-3);
		int minX = Mth.floor(inner.minX);
		int maxX = Mth.floor(inner.maxX);
		int minY = Mth.floor(inner.minY);
		int maxY = Mth.floor(inner.maxY);
		int minZ = Mth.floor(inner.minZ);
		int maxZ = Mth.floor(inner.maxZ);

		CLIP_SB.setLength(0);
		for (int x = minX; x <= maxX; x++) {
			for (int y = minY; y <= maxY; y++) {
				for (int z = minZ; z <= maxZ; z++) {
					SCAN_POS.set(x, y, z);
					BlockState st = level.getBlockState(SCAN_POS);
					if (st.isAir()) {
						continue;
					}
					VoxelShape shape = st.getCollisionShape(level, SCAN_POS);
					if (shape.isEmpty()) {
						continue;
					}
					AABB shapeBox = shape.bounds().move(x, y, z);
					if (shapeBox.intersects(inner)) {
						if (CLIP_SB.length() > 0) {
							CLIP_SB.append(", ");
						}
						String name = BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath();
						CLIP_SB.append(String.format(
							Locale.ROOT, "%s@(%d,%d,%d) y=[%.2f..%.2f]",
							name, x, y, z, shapeBox.minY, shapeBox.maxY
						));
					}
				}
			}
		}
		return CLIP_SB.toString();
	}

	private static double sampleNearestFloorY(Level level, double wx, double feetY, double wz) {
		int bx = Mth.floor(wx);
		int bz = Mth.floor(wz);
		double lx = wx - bx;
		double lz = wz - bz;
		for (int by = Mth.floor(feetY + 0.05); by >= Mth.floor(feetY - 1.5); by--) {
			SCAN_POS.set(bx, by, bz);
			BlockState st = level.getBlockState(SCAN_POS);
			if (st.isAir()) {
				continue;
			}
			VoxelShape shape = st.getCollisionShape(level, SCAN_POS);
			double top = shape.isEmpty() ? Double.NEGATIVE_INFINITY : shape.max(Direction.Axis.Y, lz, lx);
			if (top != Double.NEGATIVE_INFINITY && by + top <= feetY + 0.10) {
				return by + top;
			}
		}
		return Double.NaN;
	}

	private static double sampleNearestCeilingY(Level level, double wx, double minScanY, double wz) {
		int bx = Mth.floor(wx);
		int bz = Mth.floor(wz);
		double lx = wx - bx;
		double lz = wz - bz;
		for (int by = Mth.floor(minScanY); by <= Mth.floor(minScanY + 3.0); by++) {
			SCAN_POS.set(bx, by, bz);
			BlockState st = level.getBlockState(SCAN_POS);
			if (st.isAir()) {
				continue;
			}
			VoxelShape shape = st.getCollisionShape(level, SCAN_POS);
			double bottom = shape.isEmpty() ? Double.POSITIVE_INFINITY : shape.min(Direction.Axis.Y, lz, lx);
			if (bottom != Double.POSITIVE_INFINITY && by + bottom >= minScanY) {
				return by + bottom;
			}
		}
		return Double.NaN;
	}

	private static void appendSurroundingBlockGrid(Level level, int bx, int by, int bz, double dirX, double dirZ) {
		int fx = Math.abs(dirX) >= Math.abs(dirZ) ? (dirX >= 0 ? 1 : -1) : 0;
		int fz = fx == 0 ? (dirZ >= 0 ? 1 : -1) : 0;
		int rx = -fz;
		int rz = fx;

		LOG_BUFFER.append(String.format(
			Locale.ROOT, "  grid(@(%d,%d,%d) fwd=(%d,%d) right=(%d,%d); rows=lat[-1,0,+1], cols=fwd[-1,0,+1,+2]):%n",
			bx, by, bz, fx, fz, rx, rz
		));
		for (int dy = 3; dy >= -1; dy--) {
			int cy = by + dy;
			LOG_BUFFER.append(String.format(Locale.ROOT, "    Y=%d (%+d): ", cy, dy));
			for (int lat = -1; lat <= 1; lat++) {
				LOG_BUFFER.append('[');
				for (int fwd = -1; fwd <= 2; fwd++) {
					int x = bx + fx * fwd + rx * lat;
					int z = bz + fz * fwd + rz * lat;
					SCAN_POS.set(x, cy, z);
					BlockState st = level.getBlockState(SCAN_POS);
					char ch = '.';
					if (!st.isAir()) {
						boolean isPole = st.is(ParcoursBlockTags.POLES);
						boolean isCeil = st.is(ParcoursBlockTags.CEILING_GRIPS);
						if (isPole && isCeil) {
							ch = 'B';
						} else if (isPole) {
							ch = 'P';
						} else if (isCeil) {
							ch = 'G';
						} else {
							VoxelShape shape = st.getCollisionShape(level, SCAN_POS);
							if (!shape.isEmpty()) {
								double h = shape.max(Direction.Axis.Y) - shape.min(Direction.Axis.Y);
								ch = h >= 0.99 ? '#' : '=';
							} else {
								ch = '~';
							}
						}
					} else if (lat == 0 && fwd == 0 && (dy == 0 || dy == 1)) {
						ch = '@';
					}
					LOG_BUFFER.append(ch);
				}
				LOG_BUFFER.append(']');
				if (lat < 1) {
					LOG_BUFFER.append(' ');
				}
			}
			// Append exact center-lane block details + tagged pole/ceiling bounds for fwd=0..+2
			LOG_BUFFER.append(" | ctr:");
			for (int fwd = 0; fwd <= 2; fwd++) {
				int x = bx + fx * fwd;
				int z = bz + fz * fwd;
				SCAN_POS.set(x, cy, z);
				BlockState st = level.getBlockState(SCAN_POS);
				if (!st.isAir()) {
					VoxelShape shape = st.getCollisionShape(level, SCAN_POS);
					String name = BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath();
					if (shape.isEmpty()) {
						LOG_BUFFER.append(String.format(Locale.ROOT, " f%d=%s(noCol)", fwd, name));
					} else {
						AABB b = shape.bounds();
						boolean tagged = st.is(ParcoursBlockTags.POLES) || st.is(ParcoursBlockTags.CEILING_GRIPS);
						if (tagged) {
							LOG_BUFFER.append(String.format(
								Locale.ROOT, " f%d=%s[x=%.2f..%.2f y=%.2f..%.2f z=%.2f..%.2f]",
								fwd, name, b.minX, b.maxX, cy + b.minY, cy + b.maxY, b.minZ, b.maxZ
							));
						} else {
							LOG_BUFFER.append(String.format(
								Locale.ROOT, " f%d=%s[%.2f..%.2f]", fwd, name, cy + b.minY, cy + b.maxY
							));
						}
					}
				}
			}
			LOG_BUFFER.append('\n');
		}
	}
}
