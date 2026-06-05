package com.example.stronghold;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.example.stronghold.StrongholdTrackerMod.LOGGER;

/**
 * Per-player throw bookkeeping and triangulation.
 *
 * Bookkeeping rules (per spec):
 *   1st throw  -> store; state = ONE
 *   2nd throw  -> intersect with throw 1; state = LOCKED (or ERROR if rejected)
 *   3rd throw  -> clear; this throw becomes throw 1; state = ONE
 *
 * Accessed from the server thread today; the map is concurrent because the serial
 * thread added in a later step will read snapshots from another thread.
 */
public final class TrackingManager {

	public enum State { IDLE, ONE, LOCKED, ERROR }

	/** Mutable per-player tracking state. Guard mutation/reads with `synchronized (this)` on the instance. */
	public static final class PlayerData {
		final List<EyeThrow> history = new ArrayList<>(2);
		public State state = State.IDLE;
		public double targetX = 0;
		public double targetZ = 0;
	}

	/** Immutable view of a player's current tracking state, safe to hand to the serial thread. */
	public record Snapshot(State state, double targetX, double targetZ) {}

	private final Map<UUID, PlayerData> byPlayer = new ConcurrentHashMap<>();

	/** Current state + target for a player, or an IDLE snapshot if they have no throws yet. */
	public Snapshot snapshotFor(UUID playerId) {
		PlayerData data = byPlayer.get(playerId);
		if (data == null) {
			return new Snapshot(State.IDLE, 0, 0);
		}
		synchronized (data) {
			return new Snapshot(data.state, data.targetX, data.targetZ);
		}
	}

	/**
	 * Record a throw for the given player, advancing the state machine and logging the result.
	 */
	public void recordThrow(UUID playerId, String playerName, EyeThrow t) {
		PlayerData data = byPlayer.computeIfAbsent(playerId, k -> new PlayerData());

		synchronized (data) {
			// A third throw resets the cycle before this throw is stored as the new throw 1.
			if (data.history.size() >= 2) {
				data.history.clear();
				data.targetX = 0;
				data.targetZ = 0;
			}

			data.history.add(t);

			if (data.history.size() == 1) {
				data.state = State.ONE;
				LOGGER.info("throw 1 by {}: origin=({}, {}) dir=({}, {}) -> state=ONE",
						playerName, f(t.originX()), f(t.originZ()), f(t.dirX()), f(t.dirZ()));
				return;
			}

			// Second throw: triangulate against the first.
			EyeThrow a = data.history.get(0);
			Triangulation.Result r = Triangulation.intersect(
					a.originX(), a.originZ(), a.dirX(), a.dirZ(),
					t.originX(), t.originZ(), t.dirX(), t.dirZ());

			if (r.ok) {
				data.state = State.LOCKED;
				data.targetX = r.x;
				data.targetZ = r.z;
				LOGGER.info("throw 2 by {}: origin=({}, {}) dir=({}, {}) -> intersection=({}, {}) state=LOCKED",
						playerName, f(t.originX()), f(t.originZ()), f(t.dirX()), f(t.dirZ()), f(r.x), f(r.z));
			} else {
				data.state = State.ERROR;
				data.targetX = 0;
				data.targetZ = 0;
				LOGGER.info("throw 2 by {}: origin=({}, {}) dir=({}, {}) -> ERROR ({}) state=ERROR",
						playerName, f(t.originX()), f(t.originZ()), f(t.dirX()), f(t.dirZ()), r.error);
			}
		}
	}

	private static String f(double v) {
		return String.format(Locale.ROOT, "%.2f", v);
	}
}
