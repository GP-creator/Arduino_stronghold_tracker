package com.example.stronghold;

import java.util.List;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.EyeOfEnder;
import net.minecraft.world.phys.Vec3;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.example.stronghold.TrackingManager.Snapshot;
import com.example.stronghold.TrackingManager.State;

public class StrongholdTrackerMod implements ModInitializer {
	public static final String MOD_ID = "stronghold_tracker";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	/** How far from a spawned eye to look for its thrower. Eyes spawn essentially on the player. */
	private static final double OWNER_SEARCH_RADIUS = 8.0;

	/** Shared tracker; the serial thread reads per-player snapshots from it. */
	public static final TrackingManager TRACKER = new TrackingManager();

	/** Owns the serial port and the 5 Hz send loop. */
	public static final SerialService SERIAL = new SerialService();

	@Override
	public void onInitialize() {
		TrackerConfig config = TrackerConfig.load();
		SERIAL.start(config.serialPort);
		Runtime.getRuntime().addShutdownHook(new Thread(SERIAL::stop, "stronghold-serial-shutdown"));

		ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
			if (!(entity instanceof EyeOfEnder eye)) {
				return;
			}

			// EyeOfEnder doesn't expose its thrower, so attribute the throw to the nearest player.
			double ex = entity.getX();
			double ey = entity.getY();
			double ez = entity.getZ();

			ServerPlayer owner = null;
			double bestSq = OWNER_SEARCH_RADIUS * OWNER_SEARCH_RADIUS;
			for (ServerPlayer p : world.players()) {
				double dx = p.getX() - ex;
				double dy = p.getY() - ey;
				double dz = p.getZ() - ez;
				double distSq = dx * dx + dy * dy + dz * dz;
				if (distSq < bestSq) {
					bestSq = distSq;
					owner = p;
				}
			}

			if (owner == null) {
				LOGGER.warn("eye of ender spawned at ({}, {}) but no player within {} blocks; ignoring",
						ex, ez, OWNER_SEARCH_RADIUS);
				return;
			}

			// At ENTITY_LOAD the eye's velocity is still zero (it's computed on the first tick).
			// But signalTo() has already set the private `target` field (exposed via access widener).
			// When the stronghold is far, `target` is clamped ~12 blocks toward it, so the vector
			// from the thrower to `target` is the exact horizontal bearing to the stronghold.
			Vec3 target = eye.target;
			if (target == null) {
				LOGGER.warn("eye of ender has no target set; ignoring throw");
				return;
			}
			double vx = target.x - owner.getX();
			double vz = target.z - owner.getZ();
			double len = Math.sqrt(vx * vx + vz * vz);
			if (len < 1e-6) {
				LOGGER.warn("eye of ender target coincides with thrower; ignoring throw");
				return;
			}
			vx /= len;
			vz /= len;

			EyeThrow t = new EyeThrow(owner.getX(), owner.getZ(), vx, vz);
			TRACKER.recordThrow(owner.getUUID(), owner.getName().getString(), t);
		});

		// Each tick, snapshot the (single-player) player's live position + tracker state on the
		// server thread, then hand a plain-data copy to the serial thread.
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			List<ServerPlayer> players = server.getPlayerList().getPlayers();
			if (players.isEmpty()) {
				SERIAL.updateSnapshot(SerialSnapshot.IDLE);
				return;
			}

			ServerPlayer p = players.get(0); // single-player: the one player
			Snapshot s = TRACKER.snapshotFor(p.getUUID());
			int px = (int) Math.round(p.getX());
			int pz = (int) Math.round(p.getZ());
			float yaw = p.getYRot();

			SerialSnapshot snap;
			if (s.state() == State.LOCKED) {
				snap = new SerialSnapshot(State.LOCKED,
						(int) Math.round(s.targetX()), (int) Math.round(s.targetZ()), px, pz, yaw);
			} else {
				// Non-LOCKED: target is zeroed per the protocol.
				snap = new SerialSnapshot(s.state(), 0, 0, px, pz, yaw);
			}
			SERIAL.updateSnapshot(snap);
		});

		// Leaving the world -> tell the Arduino we're idle again.
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> SERIAL.updateSnapshot(SerialSnapshot.IDLE));

		LOGGER.info("[{}] initialized", MOD_ID);
	}
}
