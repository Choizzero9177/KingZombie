package me.kingzombie;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Kĩ năng của Quỷ Ngưu, cả 2 phase. */
final class RavagerSkills extends SkillSet {
    // Đơn vị: tim, tính trên giáp netherite + Bảo vệ IV
    static final double MELEE = 1.5;
    private static final double SLAM = 5, SLAM_RADIUS = 8;
    private static final double RUSH_HIT = 1.5, RUSH_BOOM = 3, RUSH_BOOM_RADIUS = 5;
    private static final double SURGE_HIT = 2;
    private static final double BURST_MIN = 4, BURST_MAX = 6, BURST_RADIUS = 10;

    private static final Particle.DustOptions RED = new Particle.DustOptions(Color.fromRGB(220, 0, 0), 2f);

    private int auraAge;
    private final int phase;
    private long globalAt, slamAt, rushAt, surgeAt, fastUntil, strikeAt;
    private boolean busy, burstUsed;

    RavagerSkills(KingZombiePlugin plugin, long now, int phase) {
        super(plugin);
        this.phase = phase;
        globalAt = slamAt = rushAt = surgeAt = now + 3000;
    }

    /** Đang trong 20s tăng tốc đánh: đòn thường do plugin tự ra. */
    boolean isFrenzied() { return System.currentTimeMillis() < fastUntil; }

    @Override
    void tick(long now) {
        aura(now);
        if (busy) return;
        if (now < fastUntil) frenzy(now);
        // Bộc huyết ưu tiên, không chờ hồi chung
        if (phase == 2 && !burstUsed && plugin.boss.getHealth() <= plugin.type.max2 / 2) {
            burst(now);
            globalAt = now + 3000;
            return;
        }
        if (now < globalAt) return;
        if (phase == 1) {
            Player weakest = weakest(20);
            if (now >= slamAt && !plugin.targets(SLAM_RADIUS).isEmpty()) {
                slam();
                slamAt = now + 40_000;
            } else if (now >= rushAt && weakest != null) {
                rush(weakest);
                rushAt = now + 30_000;
            } else {
                return;
            }
        } else {
            Player near = nearest(8);
            if (now < surgeAt || near == null) return;
            surge(near);
            surgeAt = now + 20_000;
        }
        globalAt = now + 3000;
    }

    /** Hào quang quanh boss: khói ở phase 1, lửa hồn ở phase 2, đỏ khi đang bộc huyết. */
    private void aura(long now) {
        if (++auraAge % 3 != 0) return;
        Location at = plugin.boss.getLocation().add(0, 1.2, 0);
        if (now < fastUntil) {
            at.getWorld().spawnParticle(Particle.DUST, at, 20, 1.1, 0.9, 1.1, 0, RED);
        } else {
            at.getWorld().spawnParticle(phase == 1 ? Particle.LARGE_SMOKE : Particle.SOUL_FIRE_FLAME,
                    at, 6, 1.0, 0.7, 1.0, 0.01);
        }
    }

    /** Vòng hạt lan dần từ tâm ra đúng bán kính vụ nổ. */
    private void shockwave(Location center, double radius, boolean red) {
        int[] step = {0};
        plugin.getServer().getScheduler().runTaskTimer(plugin, task -> {
            double r = radius * ++step[0] / 5;
            int points = (int) (r * 8);
            for (int i = 0; i < points; i++) {
                double a = Math.PI * 2 * i / points;
                Location at = center.clone().add(Math.cos(a) * r, 0.3, Math.sin(a) * r);
                if (red) at.getWorld().spawnParticle(Particle.DUST, at, 2, 0.1, 0.3, 0.1, 0, RED);
                else at.getWorld().spawnParticle(Particle.CLOUD, at, 1, 0.1, 0.1, 0.1, 0.02);
            }
            if (step[0] >= 5) task.cancel();
        }, 0L, 2L);
    }

    private Player weakest(double radius) {
        return plugin.targets(radius).stream()
                .min(Comparator.comparingDouble(Player::getHealth)).orElse(null);
    }

    private Player nearest(double radius) {
        Location center = plugin.boss.getLocation();
        return plugin.targets(radius).stream()
                .min(Comparator.comparingDouble((Player p) -> p.getLocation().distanceSquared(center)))
                .orElse(null);
    }

    private boolean alive(Mob boss) {
        return plugin.boss == boss && boss.isValid() && !boss.isDead() && plugin.isActive(this);
    }

    private static void effect(LivingEntity e, PotionEffectType type, int ticks, int amplifier) {
        e.addPotionEffect(new PotionEffect(type, ticks, amplifier));
    }

    // ---------------- Phase 1 ----------------

    /** Thái Sơn Áp Đỉnh: tụ lực 4s, nhảy cao 8 block, đáp xuống gây nổ. */
    private void slam() {
        busy = true;
        announce("Thái Sơn Áp Đỉnh");
        Mob boss = plugin.boss;
        effect(boss, PotionEffectType.SLOWNESS, 80, 1);
        effect(boss, PotionEffectType.RESISTANCE, 80, 1);
        boss.getWorld().playSound(boss.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 2f, 0.6f);
        int[] age = {0};
        boolean[] jumped = {false};
        plugin.getServer().getScheduler().runTaskTimer(plugin, task -> {
            if (!alive(boss)) { task.cancel(); return; }
            age[0]++;
            if (age[0] < 80) {
                if (age[0] % 4 == 1) {
                    dome(boss.getLocation(), 3.5);
                    boss.getWorld().spawnParticle(Particle.FLAME, boss.getLocation(), 15, 1.5, 0.1, 1.5, 0.02);
                }
            } else if (!jumped[0]) {
                jumped[0] = true;
                boss.getPathfinder().stopPathfinding();
                boss.setVelocity(new Vector(0, 1.2, 0));
                boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 3f, 0.7f);
            } else if (!boss.isOnGround() && age[0] < 120) {
                boss.getWorld().spawnParticle(Particle.FLAME, boss.getLocation(), 12, 0.6, 0.2, 0.6, 0.02);
                if (age[0] <= 90) return;
                if (boss.isInWater()) { task.cancel(); busy = false; explode(boss, SLAM_RADIUS, SLAM, SLAM, true); }
            } else if (age[0] > 90 && (boss.isOnGround() || boss.isInWater() || age[0] > 160)) {
                task.cancel();
                busy = false;
                explode(boss, SLAM_RADIUS, SLAM, SLAM, true);
            }
        }, 1L, 1L);
    }

    private static void dome(Location center, double radius) {
        for (int ring = 0; ring <= 5; ring++) {
            double up = Math.PI / 2 * ring / 5;
            double r = Math.cos(up) * radius, y = Math.sin(up) * radius;
            int points = Math.max(1, (int) (r * 7));
            for (int i = 0; i < points; i++) {
                double a = Math.PI * 2 * i / points;
                center.getWorld().spawnParticle(Particle.END_ROD,
                        center.getX() + Math.cos(a) * r, center.getY() + y,
                        center.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0);
            }
        }
    }

    /** Quỷ Ngưu Đột Phá: lao 20 block về phía người ít máu nhất, nổ ở cuối đường. */
    private void rush(Player target) {
        announce("Quỷ Ngưu Đột Phá");
        dash(target, 20, RUSH_HIT, boss -> {
            explode(boss, RUSH_BOOM_RADIUS, RUSH_BOOM, RUSH_BOOM, true);
            effect(boss, PotionEffectType.RESISTANCE, 200, 0);
        });
    }

    // ---------------- Phase 2 ----------------

    private void surge(Player target) {
        announce("Quỷ Ngưu Xung Thiên");
        effect(plugin.boss, PotionEffectType.RESISTANCE, 60, 1);
        dash(target, 5, SURGE_HIT, boss -> { });
    }

    /** Bộc Huyết Gia Trì: chỉ 1 lần khi còn 50% máu. */
    private void burst(long now) {
        burstUsed = true;
        announce("Bộc Huyết Gia Trì");
        Mob boss = plugin.boss;
        double dealt = explode(boss, BURST_RADIUS, BURST_MAX, BURST_MIN, false);
        // Tự mất 50% máu còn lại, rồi hồi đúng bằng sát thương đã gây cho đối thủ
        double health = boss.getHealth() * 0.5 + dealt;
        boss.setHealth(Math.min(health, plugin.type.max2));
        effect(boss, PotionEffectType.RESISTANCE, PotionEffect.INFINITE_DURATION, 0);
        effect(boss, PotionEffectType.STRENGTH, 400, 0);
        fastUntil = now + 20_000;
        strikeAt = now;
    }

    /** Đánh nhanh gấp 1.5 lần: cứ ~0.67s một đòn thay vì 1s. */
    private void frenzy(long now) {
        Mob boss = plugin.boss;
        LivingEntity target = boss.getTarget();
        if (target == null || !target.isValid() || target.isDead() || target.getWorld() != boss.getWorld()) return;
        boss.getPathfinder().moveTo(target, 1.0);
        if (now < strikeAt || boss.getLocation().distanceSquared(target.getLocation()) > 12.25
                || !boss.hasLineOfSight(target)) return;
        boss.swingMainHand();
        plugin.frenzyStrike(target);
        strikeAt = Math.max(strikeAt, now - 100) + 667;
    }

    // ---------------- Dùng chung ----------------

    private void dash(LivingEntity target, double length, double hearts,
                      java.util.function.Consumer<Mob> after) {
        busy = true;
        Mob boss = plugin.boss;
        Location start = boss.getLocation();
        Vector direction = target.getLocation().toVector().subtract(start.toVector()).setY(0);
        if (direction.lengthSquared() < 0.01) direction = start.getDirection().setY(0);
        direction.normalize();
        Vector way = direction;
        boss.getWorld().playSound(start, Sound.ENTITY_RAVAGER_ROAR, 2f, 1.2f);
        Set<UUID> hitAlready = new HashSet<>();
        Location[] last = {start.clone()};
        int[] age = {0}, stuck = {0};
        plugin.getServer().getScheduler().runTaskTimer(plugin, task -> {
            if (!alive(boss) || boss.getWorld() != start.getWorld()) { task.cancel(); busy = false; return; }
            for (Entity e : boss.getNearbyEntities(1.5, 1, 1.5)) {
                if (!(e instanceof LivingEntity victim) || victim instanceof ArmorStand || victim.isDead()) continue;
                if (victim instanceof Player p && !plugin.targets(KingZombiePlugin.DETECT_RANGE).contains(p)) continue;
                if (hitAlready.add(victim.getUniqueId())) plugin.ravagerHit(victim, hearts);
            }
            Location here = boss.getLocation();
            stuck[0] = age[0] > 2 && here.distanceSquared(last[0]) < 0.04 ? stuck[0] + 1 : 0;
            last[0] = here.clone();
            double dx = here.getX() - start.getX(), dz = here.getZ() - start.getZ();
            if (dx * dx + dz * dz >= length * length || stuck[0] >= 3 || ++age[0] > length + 10) {
                task.cancel();
                busy = false;
                boss.setVelocity(new Vector());
                after.accept(boss);
                return;
            }
            boss.setVelocity(way.clone().multiply(1.2).setY(boss.isOnGround() ? 0.2 : -0.2));
            Location body = here.clone().add(0, 1, 0);
            here.getWorld().spawnParticle(phase == 1 ? Particle.CLOUD : Particle.SOUL_FIRE_FLAME,
                    body, 10, 0.5, 0.5, 0.5, 0.03);
            here.getWorld().spawnParticle(Particle.CRIT, body, 10, 0.7, 0.5, 0.7, 0.2);
        }, 0L, 1L);
    }

    /** Nổ không phá block; sát thương giảm dần từ near (tâm) xuống far (rìa). Trả về máu đối thủ bị mất. */
    private double explode(Mob boss, double radius, double near, double far, boolean knock) {
        Location center = boss.getLocation();
        // knock = false chỉ dùng cho Bộc Huyết: toàn bộ hạt màu đỏ
        if (knock) {
            boss.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, center, 3, 1, 0.5, 1, 0);
        } else {
            boss.getWorld().spawnParticle(Particle.DUST, center.clone().add(0, 1.5, 0), 300, 3, 1.5, 3, 0, RED);
        }
        shockwave(center, radius, !knock);
        boss.getWorld().playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 3f, 0.8f);
        double dealt = 0;
        for (LivingEntity victim : plugin.everyone(radius)) {
            double ratio = Math.min(1, victim.getLocation().distance(center) / radius);
            double before = victim.getHealth() + victim.getAbsorptionAmount();
            plugin.ravagerHit(victim, near + (far - near) * ratio);
            double after = victim.isDead() ? 0 : victim.getHealth() + victim.getAbsorptionAmount();
            dealt += Math.max(0, before - after);
            if (knock) {
                Vector push = victim.getLocation().toVector().subtract(center.toVector()).setY(0);
                if (push.lengthSquared() < 0.01) push = new Vector(1, 0, 0);
                victim.setVelocity(push.normalize().multiply(1.2).setY(0.5));
            }
        }
        return dealt;
    }
}
