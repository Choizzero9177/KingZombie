package me.kingzombie;

import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/** Phase 2: Kẻ tiên phong vĩ đại + Uy áp vương quyền. */
final class Phase2Skills extends SkillSet {
    private long chargeAt, globalAt, aweUntil, chargeUntil;
    private boolean aweUsed;
    private long strikeAt;
    private LivingEntity chargeTarget;
    private Location chargeFrom;

    Phase2Skills(KingZombiePlugin plugin, long now) {
        super(plugin);
        chargeAt = now + 3000;
    }

    @Override
    boolean isCharging(Player player) { return chargeTarget == player; }

    @Override
    void tick(long now) {
        if (chargeTarget != null) { tickCharge(now); return; }
        if (now < aweUntil) {
            LivingEntity weakest = plugin.focus(48);
            if (weakest != null) plugin.boss.setTarget(weakest);
        }
        if (aweUsed) press(now);
        if (now < globalAt || plugin.focus(32) == null) return;
        if (!aweUsed && plugin.boss.getHealth() <= 100) {
            awe(now);
            globalAt = now + 1000;
        } else if (now >= chargeAt && plugin.focus(10) != null) {
            startCharge(now);
            chargeAt = now + 15_000;
            globalAt = now + 3000;
        }
    }

    /** Sau uy áp: luôn lao vào mục tiêu và đánh liên tục, không lùi ra. */
    private void press(long now) {
        Mob boss = plugin.boss;
        LivingEntity target = boss.getTarget();
        if (target == null || !target.isValid() || target.isDead()
                || target.getWorld() != boss.getWorld() || target instanceof EnderDragon) return;
        boss.getPathfinder().moveTo(target, 1.2);
        if (now >= strikeAt && boss.getLocation().distanceSquared(target.getLocation()) <= 9
                && boss.hasLineOfSight(target)) {
            boss.swingMainHand();
            boss.attack(target); // onBossAttack chỉnh sát thương như đòn thường
            strikeAt = now + 800;
        }
    }

    private void startCharge(long now) {
        chargeTarget = plugin.focus(10);
        if (chargeTarget == null) return;
        announce("Kẻ tiên phong vĩ đại");
        Mob boss = plugin.boss;
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 2f, 1.2f);
        chargeFrom = boss.getLocation();
        KingZombiePlugin.firework(chargeFrom, 60, 0.5);
        chargeUntil = now + 1500;
    }

    private void tickCharge(long now) {
        Mob boss = plugin.boss;
        LivingEntity p = chargeTarget;
        if (now > chargeUntil || !p.isValid() || p.isDead() || p.getWorld() != boss.getWorld()
                || boss.getWorld() != chargeFrom.getWorld()
                || boss.getLocation().distanceSquared(chargeFrom) >= 100) {
            boss.setVelocity(new Vector());
            chargeTarget = null;
            return;
        }
        Vector direction = p.getLocation().toVector().subtract(boss.getLocation().toVector());
        if (direction.lengthSquared() <= (p instanceof EnderDragon ? 64 : 6.25)) {
            p.setNoDamageTicks(0);
            plugin.hurt(p, KingZombiePlugin.CHARGE_DAMAGE); // onBossAttack nhận ra qua isCharging
            chargeTarget = null;
            boss.setVelocity(new Vector());
            return;
        }
        boss.setVelocity(direction.normalize().multiply(1.1).setY(boss.isOnGround() ? 0.25 : -0.1));
        KingZombiePlugin.firework(boss.getLocation(), 12, 0.3);
    }

    private void awe(long now) {
        aweUsed = true;
        aweUntil = now + 10_000;
        announce("Uy áp vương quyền");
        Location center = plugin.boss.getLocation();
        KingZombiePlugin.firework(center, 250, 3);
        // Vòng lửa bán kính 20, đúng bằng tầm dính hiệu ứng, hiện trong 3 giây
        for (long delay = 0; delay <= 60; delay += 10) {
            plugin.getServer().getScheduler().runTaskLater(plugin,
                    () -> KingZombiePlugin.drawRing(center, 20), delay);
        }
        // Khô héo I trong 15s, giải được bằng sữa
        for (LivingEntity p : plugin.victims(20)) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 300, 0));
        }
        Mob boss = plugin.boss;
        boss.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 200, 0));
        boss.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 200, 0));
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_WITHER_SPAWN, 1f, 1.3f);
    }
}
