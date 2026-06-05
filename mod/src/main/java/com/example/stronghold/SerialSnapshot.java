package com.example.stronghold;

import java.util.Locale;

import com.example.stronghold.TrackingManager.State;

/**
 * Immutable plain-data snapshot. The server tick thread builds these (reading Minecraft state),
 * and the serial thread consumes them â€” so the serial thread never touches Minecraft objects.
 *
 * Coordinates are already rounded to signed ints; yaw is the raw player yaw.
 */
public record SerialSnapshot(State state, int targetX, int targetZ, int playerX, int playerZ, float yaw) {

	public static final SerialSnapshot IDLE = new SerialSnapshot(State.IDLE, 0, 0, 0, 0, 0f);

	/** Wire format: {@code S,<state>,<tx>,<tz>,<px>,<pz>,<yaw>\n} (yaw to one decimal). */
	public String toLine() {
		return String.format(Locale.ROOT, "S,%s,%d,%d,%d,%d,%.1f\n",
				state.name(), targetX, targetZ, playerX, playerZ, yaw);
	}
}
