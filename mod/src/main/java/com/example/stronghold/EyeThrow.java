package com.example.stronghold;

/**
 * One recorded eye-of-ender throw: the thrower's XZ position at throw time, plus the
 * eye's normalized XZ travel direction (+X east, +Z south, matching Minecraft's axes).
 */
public record EyeThrow(double originX, double originZ, double dirX, double dirZ) {}
