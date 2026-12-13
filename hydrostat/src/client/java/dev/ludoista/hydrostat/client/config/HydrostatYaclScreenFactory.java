package dev.ludoista.hydrostat.client.config;

import dev.isxander.yacl3.api.ConfigCategory;
import dev.isxander.yacl3.api.Option;
import dev.isxander.yacl3.api.OptionDescription;
import dev.isxander.yacl3.api.StateManager;
import dev.isxander.yacl3.api.YetAnotherConfigLib;
import dev.isxander.yacl3.api.controller.FloatSliderControllerBuilder;
import dev.isxander.yacl3.api.controller.TickBoxControllerBuilder;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Isolated YACL screen builder. Only classloaded when {@code yet_another_config_lib_v3} is present.
 */
public final class HydrostatYaclScreenFactory {
	private HydrostatYaclScreenFactory() {
	}

	public static Screen create(Screen parent) {
		HydrostatConfig config = HydrostatConfig.get();

		return YetAnotherConfigLib.createBuilder()
			.title(Component.translatable("hydrostat.config.title"))
			.category(
				ConfigCategory.createBuilder()
					.name(Component.translatable("hydrostat.config.category.general"))
					.option(
						booleanToggle(
							"enabled",
							HydrostatConfig.DEFAULT_ENABLED,
							() -> config.enabled,
							value -> config.enabled = value
						)
					)
					.option(
						floatSlider(
							"global_intensity",
							HydrostatConfig.DEFAULT_GLOBAL_INTENSITY,
							HydrostatConfig.MIN_INTENSITY,
							HydrostatConfig.MAX_INTENSITY,
							0.05f,
							() -> config.globalIntensity,
							value -> config.globalIntensity = value
						)
					)
					.option(
						floatSlider(
							"stiffness",
							HydrostatConfig.DEFAULT_STIFFNESS,
							HydrostatConfig.MIN_STIFFNESS,
							HydrostatConfig.MAX_STIFFNESS,
							5.0f,
							() -> config.stiffness,
							value -> config.stiffness = value
						)
					)
					.option(
						floatSlider(
							"damping",
							HydrostatConfig.DEFAULT_DAMPING,
							HydrostatConfig.MIN_DAMPING,
							HydrostatConfig.MAX_DAMPING,
							0.5f,
							() -> config.damping,
							value -> config.damping = value
						)
					)
					.option(
						floatSlider(
							"turn_lean_intensity",
							HydrostatConfig.DEFAULT_TURN_LEAN_INTENSITY,
							HydrostatConfig.MIN_INTENSITY,
							HydrostatConfig.MAX_INTENSITY,
							0.05f,
							() -> config.turnLeanIntensity,
							value -> config.turnLeanIntensity = value
						)
					)
					.option(
						floatSlider(
							"accel_pitch_intensity",
							HydrostatConfig.DEFAULT_ACCEL_PITCH_INTENSITY,
							HydrostatConfig.MIN_INTENSITY,
							HydrostatConfig.MAX_INTENSITY,
							0.05f,
							() -> config.accelPitchIntensity,
							value -> config.accelPitchIntensity = value
						)
					)
					.option(
						floatSlider(
							"landing_squash_intensity",
							HydrostatConfig.DEFAULT_LANDING_SQUASH_INTENSITY,
							HydrostatConfig.MIN_INTENSITY,
							HydrostatConfig.MAX_INTENSITY,
							0.05f,
							() -> config.landingSquashIntensity,
							value -> config.landingSquashIntensity = value
						)
					)
					.option(
						floatSlider(
							"arm_inertia_intensity",
							HydrostatConfig.DEFAULT_ARM_INERTIA_INTENSITY,
							HydrostatConfig.MIN_INTENSITY,
							HydrostatConfig.MAX_INTENSITY,
							0.05f,
							() -> config.armInertiaIntensity,
							value -> config.armInertiaIntensity = value
						)
					)
					.option(
						booleanToggle(
							"foot_adaptation_enabled",
							HydrostatConfig.DEFAULT_FOOT_ADAPTATION_ENABLED,
							() -> config.footAdaptationEnabled,
							value -> config.footAdaptationEnabled = value
						)
					)
					.option(
						floatSlider(
							"foot_adaptation_intensity",
							HydrostatConfig.DEFAULT_FOOT_ADAPTATION_INTENSITY,
							HydrostatConfig.MIN_INTENSITY,
							HydrostatConfig.MAX_INTENSITY,
							0.05f,
							() -> config.footAdaptationIntensity,
							value -> config.footAdaptationIntensity = value
						)
					)
					.option(
						booleanToggle(
							"context_aware_enabled",
							HydrostatConfig.DEFAULT_CONTEXT_AWARE_ENABLED,
							() -> config.contextAwareEnabled,
							value -> config.contextAwareEnabled = value
						)
					)
					.option(
						floatSlider(
							"context_aware_intensity",
							HydrostatConfig.DEFAULT_CONTEXT_AWARE_INTENSITY,
							HydrostatConfig.MIN_INTENSITY,
							HydrostatConfig.MAX_INTENSITY,
							0.05f,
							() -> config.contextAwareIntensity,
							value -> config.contextAwareIntensity = value
						)
					)
					.option(
						floatSlider(
							"gait_snappiness",
							HydrostatConfig.DEFAULT_GAIT_SNAPPINESS,
							HydrostatConfig.MIN_GAIT_SNAPPINESS,
							HydrostatConfig.MAX_GAIT_SNAPPINESS,
							0.05f,
							() -> config.gaitSnappiness,
							value -> config.gaitSnappiness = value
						)
					)
					.option(
						floatSlider(
							"pelvis_recoil_intensity",
							HydrostatConfig.DEFAULT_PELVIS_RECOIL_INTENSITY,
							HydrostatConfig.MIN_CHOREOGRAPHY_INTENSITY,
							HydrostatConfig.MAX_CHOREOGRAPHY_INTENSITY,
							0.05f,
							() -> config.pelvisRecoilIntensity,
							value -> config.pelvisRecoilIntensity = value
						)
					)
					.option(
						floatSlider(
							"knee_tuck_intensity",
							HydrostatConfig.DEFAULT_KNEE_TUCK_INTENSITY,
							HydrostatConfig.MIN_CHOREOGRAPHY_INTENSITY,
							HydrostatConfig.MAX_CHOREOGRAPHY_INTENSITY,
							0.05f,
							() -> config.kneeTuckIntensity,
							value -> config.kneeTuckIntensity = value
						)
					)
					.option(
						floatSlider(
							"elbow_cheat_intensity",
							HydrostatConfig.DEFAULT_ELBOW_CHEAT_INTENSITY,
							HydrostatConfig.MIN_CHOREOGRAPHY_INTENSITY,
							HydrostatConfig.MAX_CHOREOGRAPHY_INTENSITY,
							0.05f,
							() -> config.elbowCheatIntensity,
							value -> config.elbowCheatIntensity = value
						)
					)
					.option(
						floatSlider(
							"arm_phase_lag",
							HydrostatConfig.DEFAULT_ARM_PHASE_LAG,
							HydrostatConfig.MIN_ARM_PHASE_LAG,
							HydrostatConfig.MAX_ARM_PHASE_LAG,
							0.01f,
							() -> config.armPhaseLag,
							value -> config.armPhaseLag = value
						)
					)
					.option(
						booleanToggle(
							"better_combat_compat_enabled",
							HydrostatConfig.DEFAULT_BETTER_COMBAT_COMPAT_ENABLED,
							() -> config.betterCombatCompatEnabled,
							value -> config.betterCombatCompatEnabled = value
						)
					)
					.option(
						floatSlider(
							"combat_impulse_intensity",
							HydrostatConfig.DEFAULT_COMBAT_IMPULSE_INTENSITY,
							HydrostatConfig.MIN_CHOREOGRAPHY_INTENSITY,
							HydrostatConfig.MAX_CHOREOGRAPHY_INTENSITY,
							0.05f,
							() -> config.combatImpulseIntensity,
							value -> config.combatImpulseIntensity = value
						)
					)
					.option(
						floatSlider(
							"hurt_reaction_intensity",
							HydrostatConfig.DEFAULT_HURT_REACTION_INTENSITY,
							HydrostatConfig.MIN_CHOREOGRAPHY_INTENSITY,
							HydrostatConfig.MAX_CHOREOGRAPHY_INTENSITY,
							0.05f,
							() -> config.hurtReactionIntensity,
							value -> config.hurtReactionIntensity = value
						)
					)
					.build()
			)
			.save(HydrostatConfig::save)
			.build()
			.generateScreen(parent);
	}

	private static Option<Boolean> booleanToggle(
		String key,
		boolean defaultValue,
		Supplier<Boolean> getter,
		Consumer<Boolean> setter
	) {
		return Option.<Boolean>createBuilder()
			.name(Component.translatable("hydrostat.config.option." + key))
			.description(OptionDescription.of(Component.translatable("hydrostat.config.option." + key + ".desc")))
			.stateManager(StateManager.createInstant(defaultValue, getter, setter))
			.controller(TickBoxControllerBuilder::create)
			.build();
	}

	private static Option<Float> floatSlider(
		String key,
		float defaultValue,
		float min,
		float max,
		float step,
		Supplier<Float> getter,
		Consumer<Float> setter
	) {
		return Option.<Float>createBuilder()
			.name(Component.translatable("hydrostat.config.option." + key))
			.description(OptionDescription.of(Component.translatable("hydrostat.config.option." + key + ".desc")))
			.stateManager(StateManager.createInstant(defaultValue, getter, setter))
			.controller(opt -> FloatSliderControllerBuilder.create(opt).range(min, max).step(step))
			.build();
	}
}
