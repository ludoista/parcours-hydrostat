package dev.ludoista.hydrostat.client.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import dev.ludoista.hydrostat.client.HydrostatClient;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Persistent client configuration for Hydrostat stored at {@code config/hydrostat.json}.
 * All numeric parameters are strictly sanitized to guarantee unconditional spring stability.
 */
public final class HydrostatConfig {
	public static final boolean DEFAULT_ENABLED = true;
	public static final float DEFAULT_GLOBAL_INTENSITY = 1.0f;
	public static final float DEFAULT_STIFFNESS = 90.0f;
	public static final float DEFAULT_DAMPING = 14.0f;
	public static final float DEFAULT_TURN_LEAN_INTENSITY = 1.0f;
	public static final float DEFAULT_ACCEL_PITCH_INTENSITY = 1.0f;
	public static final float DEFAULT_LANDING_SQUASH_INTENSITY = 1.0f;
	public static final float DEFAULT_ARM_INERTIA_INTENSITY = 1.0f;
	public static final boolean DEFAULT_FOOT_ADAPTATION_ENABLED = true;
	public static final float DEFAULT_FOOT_ADAPTATION_INTENSITY = 1.0f;
	public static final boolean DEFAULT_CONTEXT_AWARE_ENABLED = true;
	public static final float DEFAULT_CONTEXT_AWARE_INTENSITY = 1.0f;
	public static final float DEFAULT_GAIT_SNAPPINESS = 1.15f;
	public static final float DEFAULT_PELVIS_RECOIL_INTENSITY = 1.0f;
	public static final float DEFAULT_KNEE_TUCK_INTENSITY = 1.0f;
	public static final float DEFAULT_ELBOW_CHEAT_INTENSITY = 1.0f;
	public static final float DEFAULT_ARM_PHASE_LAG = 0.04f;
	public static final boolean DEFAULT_BETTER_COMBAT_COMPAT_ENABLED = true;
	public static final float DEFAULT_COMBAT_IMPULSE_INTENSITY = 1.0f;
	public static final float DEFAULT_HURT_REACTION_INTENSITY = 1.0f;

	public static final float MIN_INTENSITY = 0.0f;
	public static final float MAX_INTENSITY = 2.0f;
	public static final float MIN_STIFFNESS = 20.0f;
	public static final float MAX_STIFFNESS = 220.0f;
	public static final float MIN_DAMPING = 4.0f;
	public static final float MAX_DAMPING = 35.0f;
	public static final float MIN_GAIT_SNAPPINESS = 0.5f;
	public static final float MAX_GAIT_SNAPPINESS = 2.0f;
	public static final float MIN_CHOREOGRAPHY_INTENSITY = 0.0f;
	public static final float MAX_CHOREOGRAPHY_INTENSITY = 1.5f;
	public static final float MIN_ARM_PHASE_LAG = 0.0f;
	public static final float MAX_ARM_PHASE_LAG = 0.25f;

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("hydrostat.json");

	private static HydrostatConfig instance = new HydrostatConfig();

	public boolean enabled = DEFAULT_ENABLED;
	public float globalIntensity = DEFAULT_GLOBAL_INTENSITY;
	public float stiffness = DEFAULT_STIFFNESS;
	public float damping = DEFAULT_DAMPING;
	public float turnLeanIntensity = DEFAULT_TURN_LEAN_INTENSITY;
	public float accelPitchIntensity = DEFAULT_ACCEL_PITCH_INTENSITY;
	public float landingSquashIntensity = DEFAULT_LANDING_SQUASH_INTENSITY;
	public float armInertiaIntensity = DEFAULT_ARM_INERTIA_INTENSITY;
	public boolean footAdaptationEnabled = DEFAULT_FOOT_ADAPTATION_ENABLED;
	public float footAdaptationIntensity = DEFAULT_FOOT_ADAPTATION_INTENSITY;
	public boolean contextAwareEnabled = DEFAULT_CONTEXT_AWARE_ENABLED;
	public float contextAwareIntensity = DEFAULT_CONTEXT_AWARE_INTENSITY;
	public float gaitSnappiness = DEFAULT_GAIT_SNAPPINESS;
	public float pelvisRecoilIntensity = DEFAULT_PELVIS_RECOIL_INTENSITY;
	public float kneeTuckIntensity = DEFAULT_KNEE_TUCK_INTENSITY;
	public float elbowCheatIntensity = DEFAULT_ELBOW_CHEAT_INTENSITY;
	public float armPhaseLag = DEFAULT_ARM_PHASE_LAG;
	public boolean betterCombatCompatEnabled = DEFAULT_BETTER_COMBAT_COMPAT_ENABLED;
	public float combatImpulseIntensity = DEFAULT_COMBAT_IMPULSE_INTENSITY;
	public float hurtReactionIntensity = DEFAULT_HURT_REACTION_INTENSITY;

	public static HydrostatConfig get() {
		return instance;
	}

	public static void load() {
		if (!Files.exists(CONFIG_PATH)) {
			instance = new HydrostatConfig();
			save();
			return;
		}

		try (Reader reader = Files.newBufferedReader(CONFIG_PATH, StandardCharsets.UTF_8)) {
			HydrostatConfig loaded = GSON.fromJson(reader, HydrostatConfig.class);
			instance = loaded != null ? loaded : new HydrostatConfig();
			instance.sanitize();
		} catch (IOException | JsonParseException ex) {
			HydrostatClient.LOGGER.warn("[Hydrostat] Failed to load {}, resetting to defaults", CONFIG_PATH, ex);
			instance = new HydrostatConfig();
			save();
		}
	}

	public static void save() {
		instance.sanitize();
		try {
			Files.createDirectories(CONFIG_PATH.getParent());
			try (Writer writer = Files.newBufferedWriter(CONFIG_PATH, StandardCharsets.UTF_8)) {
				GSON.toJson(instance, writer);
			}
		} catch (IOException ex) {
			HydrostatClient.LOGGER.error("[Hydrostat] Failed to save {}", CONFIG_PATH, ex);
		}
	}

	public void sanitize() {
		this.globalIntensity = sanitizeFloat(this.globalIntensity, DEFAULT_GLOBAL_INTENSITY, MIN_INTENSITY, MAX_INTENSITY);
		this.stiffness = sanitizeFloat(this.stiffness, DEFAULT_STIFFNESS, MIN_STIFFNESS, MAX_STIFFNESS);
		this.damping = sanitizeFloat(this.damping, DEFAULT_DAMPING, MIN_DAMPING, MAX_DAMPING);
		this.turnLeanIntensity = sanitizeFloat(this.turnLeanIntensity, DEFAULT_TURN_LEAN_INTENSITY, MIN_INTENSITY, MAX_INTENSITY);
		this.accelPitchIntensity = sanitizeFloat(this.accelPitchIntensity, DEFAULT_ACCEL_PITCH_INTENSITY, MIN_INTENSITY, MAX_INTENSITY);
		this.landingSquashIntensity = sanitizeFloat(this.landingSquashIntensity, DEFAULT_LANDING_SQUASH_INTENSITY, MIN_INTENSITY, MAX_INTENSITY);
		this.armInertiaIntensity = sanitizeFloat(this.armInertiaIntensity, DEFAULT_ARM_INERTIA_INTENSITY, MIN_INTENSITY, MAX_INTENSITY);
		this.footAdaptationIntensity = sanitizeFloat(this.footAdaptationIntensity, DEFAULT_FOOT_ADAPTATION_INTENSITY, MIN_INTENSITY, MAX_INTENSITY);
		this.contextAwareIntensity = sanitizeFloat(this.contextAwareIntensity, DEFAULT_CONTEXT_AWARE_INTENSITY, MIN_INTENSITY, MAX_INTENSITY);
		this.gaitSnappiness = sanitizeFloat(this.gaitSnappiness, DEFAULT_GAIT_SNAPPINESS, MIN_GAIT_SNAPPINESS, MAX_GAIT_SNAPPINESS);
		this.pelvisRecoilIntensity = sanitizeFloat(this.pelvisRecoilIntensity, DEFAULT_PELVIS_RECOIL_INTENSITY, MIN_CHOREOGRAPHY_INTENSITY, MAX_CHOREOGRAPHY_INTENSITY);
		this.kneeTuckIntensity = sanitizeFloat(this.kneeTuckIntensity, DEFAULT_KNEE_TUCK_INTENSITY, MIN_CHOREOGRAPHY_INTENSITY, MAX_CHOREOGRAPHY_INTENSITY);
		this.elbowCheatIntensity = sanitizeFloat(this.elbowCheatIntensity, DEFAULT_ELBOW_CHEAT_INTENSITY, MIN_CHOREOGRAPHY_INTENSITY, MAX_CHOREOGRAPHY_INTENSITY);
		this.armPhaseLag = sanitizeFloat(this.armPhaseLag, DEFAULT_ARM_PHASE_LAG, MIN_ARM_PHASE_LAG, MAX_ARM_PHASE_LAG);
		this.combatImpulseIntensity = sanitizeFloat(this.combatImpulseIntensity, DEFAULT_COMBAT_IMPULSE_INTENSITY, MIN_CHOREOGRAPHY_INTENSITY, MAX_CHOREOGRAPHY_INTENSITY);
		this.hurtReactionIntensity = sanitizeFloat(this.hurtReactionIntensity, DEFAULT_HURT_REACTION_INTENSITY, MIN_CHOREOGRAPHY_INTENSITY, MAX_CHOREOGRAPHY_INTENSITY);
	}

	private static float sanitizeFloat(float value, float fallback, float min, float max) {
		if (!Float.isFinite(value)) {
			return fallback;
		}
		return Math.clamp(value, min, max);
	}
}
