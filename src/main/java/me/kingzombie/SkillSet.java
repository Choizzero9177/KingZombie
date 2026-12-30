package me.kingzombie;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Bộ kĩ năng của một phase. */
abstract class SkillSet {
    protected final KingZombiePlugin plugin;

    SkillSet(KingZombiePlugin plugin) { this.plugin = plugin; }

    abstract void tick(long now);

    boolean isCharging(Player player) { return false; }

    protected void announce(String skill) {
        Bukkit.broadcast(Component.text("[" + plugin.type.display + "] sử dụng kĩ năng \"" + skill + "\"!", NamedTextColor.RED));
    }
}
