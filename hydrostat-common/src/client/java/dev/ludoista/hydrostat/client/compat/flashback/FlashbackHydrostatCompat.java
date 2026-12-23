package dev.ludoista.hydrostat.client.compat.flashback;

import dev.ludoista.hydrostat.client.HydrostatClient;
import dev.ludoista.hydrostat.client.platform.HydrostatPlatform;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Zero-allocation, optional compatibility bridge for Moulberry's Flashback mod (verified on
 * {@code Flashback-0.50.0-for-MC26.3.jar}). Uses cached {@link MethodHandle}s resolved once at
 * class load so Hydrostat compiles and runs cleanly with or without Flashback installed.
 */
public final class FlashbackHydrostatCompat {
	private static final boolean AVAILABLE;
	private static final MethodHandle IS_IN_REPLAY;
	private static final MethodHandle GET_REPLAY_SERVER;
	private static final MethodHandle GET_EXPORT_JOB;
	private static final MethodHandle GET_PARTIAL_REPLAY_TICK;
	private static final MethodHandle GET_REPLAY_PAUSED;
	private static final MethodHandle GET_EXPORT_TICK_DOUBLE;

	private static boolean loggedRuntimeError = false;

	static {
		boolean available = false;
		MethodHandle isInReplay = null;
		MethodHandle getReplayServer = null;
		MethodHandle getExportJob = null;
		MethodHandle getPartialReplayTick = null;
		MethodHandle getReplayPaused = null;
		MethodHandle getExportTickDouble = null;

		if (HydrostatPlatform.INSTANCE.isModLoaded("flashback")) {
			try {
				MethodHandles.Lookup lookup = MethodHandles.publicLookup();
				Class<?> flashbackClass = Class.forName("com.moulberry.flashback.Flashback");
				Class<?> replayServerClass = Class.forName("com.moulberry.flashback.playback.ReplayServer");
				Class<?> exportJobClass = Class.forName("com.moulberry.flashback.exporting.ExportJob");

				isInReplay = lookup.findStatic(
					flashbackClass, "isInReplay", MethodType.methodType(boolean.class)
				);
				getReplayServer = lookup.findStatic(
					flashbackClass, "getReplayServer", MethodType.methodType(replayServerClass)
				).asType(MethodType.methodType(Object.class));
				getExportJob = lookup.findStaticGetter(
					flashbackClass, "EXPORT_JOB", exportJobClass
				).asType(MethodType.methodType(Object.class));
				getPartialReplayTick = lookup.findVirtual(
					replayServerClass, "getPartialReplayTick", MethodType.methodType(double.class)
				).asType(MethodType.methodType(double.class, Object.class));
				getReplayPaused = lookup.findGetter(
					replayServerClass, "replayPaused", boolean.class
				).asType(MethodType.methodType(boolean.class, Object.class));
				getExportTickDouble = lookup.findVirtual(
					exportJobClass, "getCurrentTickDouble", MethodType.methodType(double.class)
				).asType(MethodType.methodType(double.class, Object.class));

				available = true;
				HydrostatClient.LOGGER.info("[Hydrostat] Flashback detected; replay-clock physics bridge enabled.");
			} catch (Throwable t) {
				HydrostatClient.LOGGER.warn("[Hydrostat] Flashback detected but replay bridge could not bind: {}", t.toString());
			}
		}

		AVAILABLE = available;
		IS_IN_REPLAY = isInReplay;
		GET_REPLAY_SERVER = getReplayServer;
		GET_EXPORT_JOB = getExportJob;
		GET_PARTIAL_REPLAY_TICK = getPartialReplayTick;
		GET_REPLAY_PAUSED = getReplayPaused;
		GET_EXPORT_TICK_DOUBLE = getExportTickDouble;
	}

	private FlashbackHydrostatCompat() {
	}

	public static boolean isAvailable() {
		return AVAILABLE;
	}

	public static boolean isInReplay() {
		if (!AVAILABLE) {
			return false;
		}
		try {
			return (boolean) IS_IN_REPLAY.invokeExact();
		} catch (Throwable t) {
			logOnce(t);
			return false;
		}
	}

	/**
	 * Returns {@code true} when a Flashback replay is paused on the timeline and not currently
	 * performing an offline video export.
	 */
	public static boolean isReplayPaused() {
		if (!AVAILABLE) {
			return false;
		}
		try {
			Object exportJob = GET_EXPORT_JOB.invokeExact();
			if (exportJob != null) {
				return false;
			}
			Object replayServer = GET_REPLAY_SERVER.invokeExact();
			return replayServer != null && (boolean) GET_REPLAY_PAUSED.invokeExact(replayServer);
		} catch (Throwable t) {
			logOnce(t);
			return false;
		}
	}

	/**
	 * Returns the continuous replay timeline clock in ticks (20 TPS) from either the active
	 * offline {@code ExportJob} or the live {@code ReplayServer}, or {@link Double#NaN} if unavailable.
	 */
	public static double getReplayTickDouble() {
		if (!AVAILABLE) {
			return Double.NaN;
		}
		try {
			Object exportJob = GET_EXPORT_JOB.invokeExact();
			if (exportJob != null) {
				return (double) GET_EXPORT_TICK_DOUBLE.invokeExact(exportJob);
			}
			Object replayServer = GET_REPLAY_SERVER.invokeExact();
			if (replayServer != null) {
				return (double) GET_PARTIAL_REPLAY_TICK.invokeExact(replayServer);
			}
			return Double.NaN;
		} catch (Throwable t) {
			logOnce(t);
			return Double.NaN;
		}
	}

	private static void logOnce(Throwable t) {
		if (!loggedRuntimeError) {
			loggedRuntimeError = true;
			HydrostatClient.LOGGER.warn("[Hydrostat] Flashback compat bridge call failed: {}", t.toString());
		}
	}
}
