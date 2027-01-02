package me.server.pvptoggle;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectTypeCategory;

import java.util.Collection;
import java.util.List;

public final class PvPToggle extends JavaPlugin implements Listener {

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Chỉ người chơi mới dùng được lệnh này.");
            return true;
        }
        if (args.length != 1 || !(args[0].equalsIgnoreCase("on") || args[0].equalsIgnoreCase("off"))) {
            return false;
        }
        boolean on = args[0].equalsIgnoreCase("on");
        getConfig().set("off." + p.getUniqueId(), on ? null : true);
        saveConfig();
        p.sendMessage(on ? "§aĐã BẬT PvP." : "§cĐã TẮT PvP.");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String a, String[] args) {
        return args.length == 1 ? List.of("on", "off") : List.of();
    }

    private Player owner(Entity e) {
        if (e instanceof Player p) return p;
        if (e instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        if (e instanceof Tameable t && t.getOwner() instanceof Player p) return p;
        return null;
    }

    private boolean blocked(Player attacker, Entity victim) {
        if (attacker == null || !(victim instanceof Player v) || attacker.equals(v)) return false;
        return getConfig().getBoolean("off." + attacker.getUniqueId())
                || getConfig().getBoolean("off." + v.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        Player attacker = owner(e.getDamageSource().getCausingEntity());
        if (attacker == null) attacker = owner(e.getDamager());
        if (blocked(attacker, e.getEntity())) e.setCancelled(true);
    }

    private boolean harmful(Collection<PotionEffect> effects) {
        return effects.stream().anyMatch(x -> x.getType().getCategory() == PotionEffectTypeCategory.HARMFUL);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSplash(PotionSplashEvent e) {
        if (!(e.getPotion().getShooter() instanceof Player a) || !harmful(e.getPotion().getEffects())) return;
        for (LivingEntity v : e.getAffectedEntities()) {
            if (blocked(a, v)) e.setIntensity(v, 0);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCloud(AreaEffectCloudApplyEvent e) {
        AreaEffectCloud c = e.getEntity();
        if (!(c.getSource() instanceof Player a)) return;
        boolean bad = (c.getBasePotionType() != null && harmful(c.getBasePotionType().getPotionEffects()))
                || harmful(c.getCustomEffects());
        if (bad) e.getAffectedEntities().removeIf(v -> blocked(a, v));
    }
}
