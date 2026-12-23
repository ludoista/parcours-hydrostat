package dev.ludoista.parcours.client.debug;

import dev.ludoista.parcours.state.ParkourMode;
import dev.ludoista.parcours.state.Posture;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Accumulates session-wide telemetry metrics and formats a machine- and human-readable
 * {@code SESSION SUMMARY} block at the end of every F8 recording.
 */
final class TelemetrySummary {
	private int totalTicks;
	private float peakHorizBps;
	private float peakFlow;
	private int transitionCount;
	private int aabbClipTicks;
	private int visClipTicks;
	private int posReversalCount;
	private int lowHeadroomStandingCount;
	private int drySwimmingPoseCount;
	private int poseSnapCount;
	private int handDetachCount;

	private final EnumMap<ParkourMode, Integer> modeTicks = new EnumMap<>(ParkourMode.class);
	private final EnumMap<Posture, Integer> postureTicks = new EnumMap<>(Posture.class);
	private final Map<String, Integer> eventCounts = new LinkedHashMap<>();

	void reset() {
		this.totalTicks = 0;
		this.peakHorizBps = 0.0f;
		this.peakFlow = 0.0f;
		this.transitionCount = 0;
		this.aabbClipTicks = 0;
		this.visClipTicks = 0;
		this.posReversalCount = 0;
		this.lowHeadroomStandingCount = 0;
		this.drySwimmingPoseCount = 0;
		this.poseSnapCount = 0;
		this.handDetachCount = 0;
		this.modeTicks.clear();
		this.postureTicks.clear();
		this.eventCounts.clear();
	}

	void recordTick(ParkourMode mode, Posture posture, float horizBps, float flow, boolean aabbClip, boolean visClip) {
		this.totalTicks++;
		if (horizBps > this.peakHorizBps) {
			this.peakHorizBps = horizBps;
		}
		if (flow > this.peakFlow) {
			this.peakFlow = flow;
		}
		this.modeTicks.merge(mode, 1, Integer::sum);
		this.postureTicks.merge(posture, 1, Integer::sum);
		if (aabbClip) {
			this.aabbClipTicks++;
		}
		if (visClip) {
			this.visClipTicks++;
		}
	}

	void recordTransition() {
		this.transitionCount++;
	}

	void recordEvent(String event) {
		int sp = event.indexOf(' ');
		String key = sp > 0 ? event.substring(0, sp) : event;
		this.eventCounts.merge(key, 1, Integer::sum);
	}

	void recordPosReversal() {
		this.posReversalCount++;
	}

	void recordLowHeadroomStanding() {
		this.lowHeadroomStandingCount++;
	}

	void recordDrySwimmingPose() {
		this.drySwimmingPoseCount++;
	}

	void recordPoseSnap() {
		this.poseSnapCount++;
	}

	void recordHandDetach() {
		this.handDetachCount++;
	}

	int getTotalAnomalies() {
		return this.posReversalCount + this.lowHeadroomStandingCount + this.drySwimmingPoseCount
			+ this.poseSnapCount + this.handDetachCount;
	}

	void appendTo(StringBuilder out) {
		out.append("\n# === SESSION SUMMARY ===\n");
		out.append(String.format(
			Locale.ROOT,
			"# ticks=%d durationSec=%.2f peakHorizBps=%.2f peakFlow=%.2f transitions=%d%n",
			this.totalTicks, this.totalTicks / 20.0, this.peakHorizBps, this.peakFlow, this.transitionCount
		));
		out.append("# modeTicks=");
		boolean first = true;
		for (Map.Entry<ParkourMode, Integer> e : this.modeTicks.entrySet()) {
			if (!first) out.append(',');
			first = false;
			out.append(e.getKey()).append(':').append(e.getValue());
		}
		out.append(" | postureTicks=");
		first = true;
		for (Map.Entry<Posture, Integer> e : this.postureTicks.entrySet()) {
			if (!first) out.append(',');
			first = false;
			out.append(e.getKey()).append(':').append(e.getValue());
		}
		out.append('\n');

		out.append(String.format(
			Locale.ROOT,
			"# clips: aabb=%d vis=%d | anomalies: total=%d posReversal=%d lowHeadroomStanding=%d drySwim=%d poseSnap=%d handDetach=%d%n",
			this.aabbClipTicks, this.visClipTicks, getTotalAnomalies(),
			this.posReversalCount, this.lowHeadroomStandingCount, this.drySwimmingPoseCount,
			this.poseSnapCount, this.handDetachCount
		));

		if (!this.eventCounts.isEmpty()) {
			out.append("# events=");
			first = true;
			for (Map.Entry<String, Integer> e : this.eventCounts.entrySet()) {
				if (!first) out.append(',');
				first = false;
				out.append(e.getKey()).append(':').append(e.getValue());
			}
			out.append('\n');
		}
	}
}
