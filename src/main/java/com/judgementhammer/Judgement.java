package com.judgementhammer;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/** The Judged mark: glow through walls + bonus damage from the player who judged them. */
public final class Judgement {
    private static final double MAX_RANGE = 40.0;
    private static final double AIM_TOLERANCE = 1.3;   // how close to your crosshair line a player must be
    private static final int DURATION_TICKS = 20 * 15; // 15 seconds
    private static final float BONUS_FRACTION = 0.30f; // +30% damage from the judge (armor-ignoring)

    private record Mark(UUID judge, long endTick) {}

    private static final Map<UUID, Mark> MARKS = new HashMap<>();
    private static long ticks = 0;

    private Judgement() {}

    /** Finds the player you're looking at and marks them. @return true if someone was marked. */
    public static boolean tryJudge(ServerLevel level, ServerPlayer judge) {
        Vec3 eye = judge.getEyePosition();
        Vec3 look = judge.getLookAngle();

        ServerPlayer best = null;
        double bestDist = Double.MAX_VALUE;
        for (ServerPlayer other : level.players()) {
            if (other == judge || !other.isAlive() || other.isSpectator()) continue;
            Vec3 to = other.getBoundingBox().getCenter().subtract(eye);
            double along = to.dot(look);                       // distance along your view direction
            if (along < 0 || along > MAX_RANGE) continue;
            double off = to.subtract(look.scale(along)).length(); // distance from your crosshair line
            if (off > AIM_TOLERANCE) continue;
            if (!judge.hasLineOfSight(other)) continue;
            if (along < bestDist) { bestDist = along; best = other; }
        }
        if (best == null) return false;

        MARKS.put(best.getUUID(), new Mark(judge.getUUID(), ticks + DURATION_TICKS));
        best.addEffect(new MobEffectInstance(MobEffects.GLOWING, 30, 0));

        level.sendParticles(ParticleTypes.END_ROD, best.getX(), best.getY(1.0), best.getZ(), 40, 0.4, 0.9, 0.4, 0.15);
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK, best.getX(), best.getY(1.0), best.getZ(), 30, 0.5, 1.0, 0.5, 0.3);
        level.playSound(null, best.getX(), best.getY(), best.getZ(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 2.0f, 0.5f);
        level.playSound(null, judge.getX(), judge.getY(), judge.getZ(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 1.0f, 0.5f);
        return true;
    }

    public static void register() {
        // Keep marked players glowing and show a halo above them
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            ticks++;
            Iterator<Map.Entry<UUID, Mark>> it = MARKS.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<UUID, Mark> entry = it.next();
                ServerPlayer target = server.getPlayerList().getPlayer(entry.getKey());
                if (target == null || !target.isAlive() || ticks >= entry.getValue().endTick()) {
                    it.remove();
                    continue;
                }
                if (ticks % 10 == 0) {
                    target.addEffect(new MobEffectInstance(MobEffects.GLOWING, 30, 0));
                }
                if (ticks % 5 == 0 && target.level() instanceof ServerLevel level) {
                    level.sendParticles(ParticleTypes.END_ROD, target.getX(), target.getY() + 2.4, target.getZ(),
                            3, 0.2, 0.05, 0.2, 0.01);
                }
            }
        });

        // Extra damage from whoever judged the target
        ServerLivingEntityEvents.AFTER_DAMAGE.register((target, source, baseDamage, damageTaken, blocked) -> {
            if (blocked || damageTaken <= 0) return;
            Mark mark = MARKS.get(target.getUUID());
            if (mark == null || ticks >= mark.endTick()) return;
            if (source.getEntity() == null || !source.getEntity().getUUID().equals(mark.judge())) return;
            if (!(target.level() instanceof ServerLevel level) || !target.isAlive()) return;

            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, target.getX(), target.getY(0.5), target.getZ(),
                    15, 0.3, 0.6, 0.3, 0.2);
            target.invulnerableTime = 0;
            target.hurtServer(level, level.damageSources().magic(), damageTaken * BONUS_FRACTION);
        });
    }
}
