package me.kingzombie;

import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/** Phase 2: Kẻ tiên phong vĩ đại + Uy áp vương quyền. */
final class Phase2Skills extends SkillSet {
    private long chargeAt, globalAt, aweUntil, chargeUntil;
    private boolean aweUsed;
    private LivingEntity chargeTarget;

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
        if (now < globalAt || plugin.focus(32) == null) return;
        if (!aweUsed && plugin.boss.getHealth() <= 100) {
            awe(now);
            globalAt = now + 1000;
        } else if (now >= chargeAt) {
            startCharge(now);
            chargeAt = now + 15_000;
            globalAt = now + 3000;
        }
    }

    private void startCharge(long now) {
        chargeTarget = plugin.focus(32);
        if (chargeTarget == null) return;
        announce("Kẻ tiên phong vĩ đại");
        Zombie boss = plugin.boss;
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 2f, 1.2f);
        chargeUntil = now + 1500;
    }

    private void tickCharge(long now) {
        Zombie boss = plugin.boss;
        LivingEntity p = chargeTarget;
        if (now > chargeUntil || !p.isValid() || p.isDead() || p.getWorld() != boss.getWorld()) {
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
        boss.getWorld().spawnParticle(Particle.CRIT, boss.getLocation().add(0, 1, 0), 5);
    }

    private void awe(long now) {
        aweUsed = true;
        aweUntil = now + 10_000;
        announce("Uy áp vương quyền");
        // Khô héo I trong 15s, giải được bằng sữa
        for (LivingEntity p : plugin.victims(20)) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 300, 0));
        }
        Zombie boss = plugin.boss;
        boss.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 200, 0));
        boss.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 200, 0));
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_WITHER_SPAWN, 1f, 1.3f);
    }
}
