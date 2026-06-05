package com.example.stronghold;

/**
 * Pure 2D ray-ray intersection used to triangulate the stronghold from two throws.
 * No Minecraft types here on purpose, so the math can be reasoned about (and tested) in isolation.
 *
 * Each ray is an origin (p) plus a direction (d) on the XZ plane.
 */
public final class Triangulation {
	private Triangulation() {}

	/** Outcome of an intersection attempt: either a target point, or a rejection reason. */
	public static final class Result {
		public final boolean ok;
		public final double x;
		public final double z;
		public final String error;

		private Result(boolean ok, double x, double z, String error) {
			this.ok = ok;
			this.x = x;
			this.z = z;
			this.error = error;
		}

		static Result success(double x, double z) {
			return new Result(true, x, z, null);
		}

		static Result failure(String error) {
			return new Result(false, 0, 0, error);
		}
	}

	/**
	 * Intersect throw 1 (p1, d1) with throw 2 (p2, d2) on the XZ plane.
	 * Mirrors the reference formula exactly.
	 */
	public static Result intersect(double p1x, double p1z, double d1x, double d1z,
	                               double p2x, double p2z, double d2x, double d2z) {
		double denom = d1x * d2z - d1z * d2x;
		if (Math.abs(denom) < 1e-6) {
			return Result.failure("parallel");
		}

		double t = ((p2x - p1x) * d2z - (p2z - p1z) * d2x) / denom;
		double s = ((p2x - p1x) * d1z - (p2z - p1z) * d1x) / denom;
		if (t < 0 || s < 0) {
			return Result.failure("intersection behind a throw");
		}

		double x = p1x + t * d1x;
		double z = p1z + t * d1z;
		return Result.success(x, z);
	}
}
