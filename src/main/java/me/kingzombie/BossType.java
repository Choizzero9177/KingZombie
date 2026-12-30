package me.kingzombie;

import net.kyori.adventure.bossbar.BossBar;

/** Thông số riêng của từng boss. */
enum BossType {
    // tên, máu phase 1, mốc chuyển phase, máu phase 2, sát thương tối thiểu mỗi phase để nhận thưởng
    KING_ZOMBIE("kingzombie", "King Zombie", 600, 12, 400, 60, 40,
            BossBar.Color.YELLOW, BossBar.Color.RED, "next-summon"),
    // 401 máu, chuyển phase khi còn 1 máu = đúng 400 máu thực
    EVOKER("evoker", "Thần Trí Khởi Nguyên", 401, 1, 400, 40, 40,
            BossBar.Color.PURPLE, BossBar.Color.BLUE, "next-summon"),
    // 751 máu, chuyển phase khi còn 1 máu = đúng 750 máu thực
    RAVAGER("ravager", "Quỷ Ngưu", 751, 1, 750, 75, 75,
            BossBar.Color.RED, BossBar.Color.PURPLE, "next-summon");

    final String id, display, cooldownKey;
    final double max1, floor, max2, need1, need2;
    final BossBar.Color color1, color2;

    BossType(String id, String display, double max1, double floor, double max2, double need1, double need2,
             BossBar.Color color1, BossBar.Color color2, String cooldownKey) {
        this.id = id;
        this.display = display;
        this.max1 = max1;
        this.floor = floor;
        this.max2 = max2;
        this.need1 = need1;
        this.need2 = need2;
        this.color1 = color1;
        this.color2 = color2;
        this.cooldownKey = cooldownKey;
    }
}
