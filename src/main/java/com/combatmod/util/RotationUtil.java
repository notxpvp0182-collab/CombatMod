package com.combatmod.util;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

public final class RotationUtil {
    private RotationUtil() {
    }

    public enum AimPoint {
        HEAD("Head", 0.92),
        UPPER_CHEST("Upper Chest", 0.72),
        BODY("Body", 0.50),
        FEET("Feet", 0.12);

        private final String label;
        private final double heightFraction;

        AimPoint(String label, double heightFraction) {
            this.label = label;
            this.heightFraction = heightFraction;
        }

        public double getHeightFraction() {
            return heightFraction;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** Per-aim-session state: rotation velocity (deg/s) and tracked target motion. */
    public static final class AimState {
        public float yawVel;
        public float pitchVel;
        int targetId = Integer.MIN_VALUE;
        int lastAge = Integer.MIN_VALUE;
        Vec3d lastPos = Vec3d.ZERO;
        Vec3d motion = Vec3d.ZERO;

        public void reset() {
            yawVel = 0.0f;
            pitchVel = 0.0f;
            targetId = Integer.MIN_VALUE;
            lastAge = Integer.MIN_VALUE;
            lastPos = Vec3d.ZERO;
            motion = Vec3d.ZERO;
        }
    }

    public static Vec3d getTargetAimPoint(ClientPlayerEntity player, Entity target) {
        return getTargetAimPoint(target, AimPoint.UPPER_CHEST);
    }

    public static Vec3d getTargetAimPoint(Entity target, AimPoint point) {
        Box box = target.getBoundingBox();
        double targetY = box.minY + (target.getHeight() * point.getHeightFraction());
        return new Vec3d(target.getX(), targetY, target.getZ());
    }

    public static float[] getRequiredRotations(ClientPlayerEntity player, Vec3d targetVec) {
        Vec3d eyePos = player.getEyePos();
        double diffX = targetVec.x - eyePos.x;
        double diffY = targetVec.y - eyePos.y;
        double diffZ = targetVec.z - eyePos.z;
        double horizontalDist = Math.sqrt(diffX * diffX + diffZ * diffZ);

        float targetYaw = (float) Math.toDegrees(Math.atan2(diffZ, diffX)) - 90.0f;
        float targetPitch = (float) -Math.toDegrees(Math.atan2(diffY, horizontalDist));

        return new float[]{
                player.getYaw() + MathHelper.wrapDegrees(targetYaw - player.getYaw()),
                MathHelper.clamp(targetPitch, -90.0f, 90.0f)
        };
    }

    public static double getAngleDifference(ClientPlayerEntity player, Entity target) {
        Vec3d aimPoint = getTargetAimPoint(player, target);
        float[] rots = getRequiredRotations(player, aimPoint);
        float yawDiff = Math.abs(MathHelper.wrapDegrees(rots[0] - player.getYaw()));
        float pitchDiff = Math.abs(rots[1] - player.getPitch());
        return Math.hypot(yawDiff, pitchDiff);
    }

    /**
     * Frame-rate independent tracking. Called every rendered frame (not every 20 Hz tick) so the camera glides
     * instead of stepping. Uses a velocity model with inertia: the camera accelerates toward the target,
     * eases out as it closes in, and never overshoots.
     *
     * @param dt             seconds since last frame
     * @param hSpeedPerTick  max yaw speed, degrees per tick equivalent (x20 = deg/s)
     * @param vSpeedPerTick  max pitch speed, degrees per tick equivalent
     * @param smoothing      0.05 (snappy) .. 0.95 (very smooth)
     * @param predictTicks   how many ticks of target motion to lead by (0 = off)
     */
    public static void applyFrameRotation(
            ClientPlayerEntity player,
            Entity target,
            AimState state,
            float dt,
            float hSpeedPerTick,
            float vSpeedPerTick,
            float smoothing,
            boolean adjustPitch,
            AimPoint point,
            double predictTicks
    ) {
        float dtc = MathHelper.clamp(dt, 0.001f, 0.1f);

        // ---- track target motion once per game tick
        if (state.targetId != target.getId()) {
            state.reset();
            state.targetId = target.getId();
        }
        Vec3d pos = new Vec3d(target.getX(), target.getY(), target.getZ());
        if (state.lastAge == Integer.MIN_VALUE) {
            state.lastAge = player.age;
            state.lastPos = pos;
        } else if (player.age != state.lastAge) {
            Vec3d delta = pos.subtract(state.lastPos);
            state.motion = state.motion.multiply(0.5).add(delta.multiply(0.5));
            state.lastPos = pos;
            state.lastAge = player.age;
        }

        Vec3d aim = getTargetAimPoint(target, point);
        if (predictTicks > 0.0) {
            Vec3d lead = state.motion.multiply(predictTicks);
            double len = lead.length();
            if (len > 3.0) {
                lead = lead.multiply(3.0 / len);
            }
            aim = aim.add(lead);
        }

        float[] rots = getRequiredRotations(player, aim);
        float yawDelta = MathHelper.wrapDegrees(rots[0] - player.getYaw());
        float pitchDelta = adjustPitch ? (rots[1] - player.getPitch()) : 0.0f;
        double totalDelta = Math.hypot(yawDelta, pitchDelta);

        float s01 = MathHelper.clamp((smoothing - 0.05f) / 0.9f, 0.0f, 1.0f);

        // sticky dead-zone: already on target, just bleed off velocity (no jitter)
        if (totalDelta < 0.15) {
            float bleed = (float) Math.exp(-dtc * 25.0f);
            state.yawVel *= bleed;
            state.pitchVel *= bleed;
            return;
        }

        // slow down as we approach: full speed beyond ~40 degrees, gentle glide close in
        float approach = (float) MathHelper.clamp(totalDelta / 40.0, 0.2, 1.0);
        float maxYawSpeed = Math.max(10.0f, hSpeedPerTick * 20.0f * approach);
        float maxPitchSpeed = Math.max(6.0f, vSpeedPerTick * 20.0f * approach);

        float gain = MathHelper.lerp(s01, 15.0f, 4.5f);        // 1/s, proportional pull
        float follow = 1.0f - (float) Math.exp(-dtc * MathHelper.lerp(s01, 32.0f, 7.0f)); // inertia

        float desiredYaw = MathHelper.clamp(yawDelta * gain, -maxYawSpeed, maxYawSpeed);
        float desiredPitch = MathHelper.clamp(pitchDelta * gain, -maxPitchSpeed, maxPitchSpeed);

        state.yawVel += (desiredYaw - state.yawVel) * follow;
        state.pitchVel += (desiredPitch - state.pitchVel) * follow;

        float stepYaw = state.yawVel * dtc;
        float stepPitch = state.pitchVel * dtc;

        // never overshoot
        if (Math.abs(stepYaw) > Math.abs(yawDelta)) {
            stepYaw = yawDelta;
            state.yawVel *= 0.5f;
        }
        if (Math.abs(stepPitch) > Math.abs(pitchDelta)) {
            stepPitch = pitchDelta;
            state.pitchVel *= 0.5f;
        }

        // Same path vanilla mouse look uses (keeps previous-frame rotation in sync => no interpolation lag).
        player.changeLookDirection(stepYaw / 0.15, stepPitch / 0.15);
    }
}
