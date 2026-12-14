package ir.erfan.jobs;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Daily quests, the monthly battle pass and the monthly leaderboard rewards. */
public class Progress {

    private final JobsPlugin plugin;

    public Progress(JobsPlugin plugin) {
        this.plugin = plugin;
    }

    private static String today() {
        return LocalDate.now().toString();
    }

    private static String month() {
        return YearMonth.now().toString();
    }

    private void pay(Player p, double amount) {
        if (amount > 0) plugin.economy().depositPlayer(p, amount);
    }

    private static String fmt(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.format("%.1f", v);
    }

    // ------------------------------------------------------------------
    // Values for placeholders (no side effects)
    // ------------------------------------------------------------------
    public int questsTotal() {
        return quests().size();
    }

    public int questsDone(PlayerData d) {
        if (!today().equals(d.questDay)) return 0;
        return Integer.bitCount(d.questDone & ((1 << questsTotal()) - 1));
    }

    public int passLevel(PlayerData d) {
        if (!month().equals(d.passMonth)) return 0;
        int perLevel = Math.max(1, plugin.getConfig().getInt("battle-pass.points-per-level", 100));
        return Math.min(plugin.getConfig().getInt("battle-pass.max-level", 100), d.passPoints / perLevel);
    }

    public double monthEarned(PlayerData d) {
        return month().equals(d.monthKey) ? d.monthEarned : 0;
    }

    // ------------------------------------------------------------------
    // Called after every paid job action
    // ------------------------------------------------------------------
    public void onAction(Player p, double earned) {
        PlayerData d = plugin.data(p.getUniqueId());

        // monthly leaderboard counter
        if (!month().equals(d.monthKey)) {
            d.monthKey = month();
            d.monthEarned = 0;
        }
        d.monthEarned += earned;

        if (plugin.getConfig().getBoolean("daily-quests.enabled", true)) questStep(p, d);
        if (plugin.getConfig().getBoolean("battle-pass.enabled", true)) passStep(p, d);
    }

    // ------------------------------------------------------------------
    // Daily quests
    // ------------------------------------------------------------------
    private void resetQuestsIfNewDay(PlayerData d) {
        if (!today().equals(d.questDay)) {
            d.questDay = today();
            d.questDone = 0;
            java.util.Arrays.fill(d.questProgress, 0);
        }
    }

    private List<ConfigurationSection> quests() {
        List<ConfigurationSection> out = new ArrayList<>();
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("daily-quests.list");
        if (s == null) return out;
        for (String k : s.getKeys(false)) {
            ConfigurationSection q = s.getConfigurationSection(k);
            if (q != null && out.size() < 5) out.add(q);
        }
        return out;
    }

    private void questStep(Player p, PlayerData d) {
        resetQuestsIfNewDay(d);
        List<ConfigurationSection> list = quests();
        for (int i = 0; i < list.size(); i++) {
            if ((d.questDone & (1 << i)) != 0) continue;
            ConfigurationSection q = list.get(i);
            d.questProgress[i]++;
            if (d.questProgress[i] >= q.getInt("actions", 100)) {
                d.questDone |= 1 << i;
                double reward = q.getDouble("reward", 0);
                pay(p, reward);
                plugin.msg(p, "Quest complete: " + q.getString("name", "Quest") + "  +" + fmt(reward) + " $",
                        NamedTextColor.GOLD);
            }
        }
    }

    public void sendQuests(Player p) {
        PlayerData d = plugin.data(p.getUniqueId());
        resetQuestsIfNewDay(d);
        p.sendMessage(Component.empty());
        p.sendMessage(Component.text("✦ Daily Quests ✦", NamedTextColor.GOLD, TextDecoration.BOLD));
        if (d.job == null) {
            plugin.msg(p, "Choose a job first with /job", NamedTextColor.RED);
            return;
        }
        List<ConfigurationSection> list = quests();
        if (list.isEmpty()) p.sendMessage(Component.text("No quests are configured.", NamedTextColor.GRAY));
        for (int i = 0; i < list.size(); i++) {
            ConfigurationSection q = list.get(i);
            int need = q.getInt("actions", 100);
            boolean done = (d.questDone & (1 << i)) != 0;
            int have = done ? need : d.questProgress[i];
            p.sendMessage(Component.text(done ? "✔ " : "✘ ", done ? NamedTextColor.GREEN : NamedTextColor.RED)
                    .append(Component.text(q.getString("name", "Quest"), NamedTextColor.WHITE))
                    .append(Component.text("  " + have + "/" + need, NamedTextColor.GRAY))
                    .append(Component.text("  Reward: " + fmt(q.getDouble("reward", 0)) + " $", NamedTextColor.YELLOW)));
        }
        p.sendMessage(Component.text("Quests reset every day. Rewards are paid automatically.", NamedTextColor.DARK_GRAY));
        p.sendMessage(Component.empty());
    }

    // ------------------------------------------------------------------
    // Battle pass (points are never lost if you skip days)
    // ------------------------------------------------------------------
    private void resetPassIfNewMonth(PlayerData d) {
        if (!month().equals(d.passMonth)) {
            d.passMonth = month();
            d.passPoints = 0;
            d.passFree.clear();
            d.passPrem.clear();
        }
    }

    public int maxLevel() {
        return plugin.getConfig().getInt("battle-pass.max-level", 100);
    }

    public int pointsPerLevel() {
        return Math.max(1, plugin.getConfig().getInt("battle-pass.points-per-level", 60));
    }

    public boolean isBonusLevel(int level) {
        int every = plugin.getConfig().getInt("battle-pass.bonus-every", 5);
        return every > 0 && level % every == 0;
    }

    /** Money paid by one level of the free or premium track. */
    public double moneyFor(boolean premium, int level) {
        var c = plugin.getConfig();
        if (premium) {
            return c.getDouble("battle-pass.premium.reward-base", 250)
                    + c.getDouble("battle-pass.premium.reward-per-level", 25) * (level - 1);
        }
        double r = c.getDouble("battle-pass.reward-base", 100) + c.getDouble("battle-pass.reward-per-level", 12) * (level - 1);
        if (isBonusLevel(level)) r += c.getDouble("battle-pass.bonus-reward", 500);
        return r;
    }

    /** Is the premium pass active for this player? (granted with a permission, e.g. after a store purchase) */
    public boolean hasPremium(Player p) {
        var c = plugin.getConfig();
        return c.getBoolean("battle-pass.premium.enabled", true)
                && p.hasPermission(c.getString("battle-pass.premium.permission", "jobs.pass.premium"));
    }

    /** Extra rewards of a level as text lines: the config description and the items from /job passedit. */
    public List<String> rewardLines(boolean premium, int level) {
        String track = premium ? "premium" : "free";
        List<String> parts = new ArrayList<>();
        ConfigurationSection r = plugin.getConfig().getConfigurationSection("battle-pass." + track + "-rewards." + level);
        if (r != null && r.getString("description") != null) parts.add(r.getString("description"));
        for (ItemStack it : plugin.passEditor().items(track, level)) {
            parts.add(PassEditor.pretty(it.getType()) + " x" + it.getAmount());
        }
        return parts;
    }

    public Set<Integer> claimedSet(PlayerData d, boolean premium) {
        return premium ? d.passPrem : d.passFree;
    }

    /** Levels already reached but not claimed yet. */
    public int availableCount(PlayerData d, boolean premium) {
        resetPassIfNewMonth(d);
        int n = 0;
        int reached = passLevel(d);
        for (int lv = 1; lv <= reached; lv++) if (!claimedSet(d, premium).contains(lv)) n++;
        return n;
    }

    /** Called on join: resets the pass when a new month has started. */
    public void refreshPass(Player p) {
        resetPassIfNewMonth(plugin.data(p.getUniqueId()));
    }

    private void passStep(Player p, PlayerData d) {
        resetPassIfNewMonth(d);
        int before = passLevel(d);
        d.passPoints += plugin.getConfig().getInt("battle-pass.points-per-action", 1);
        int after = passLevel(d);
        if (after > before) {
            plugin.msg(p, "Battle Pass level " + after + " reached! Open /job pass to claim your rewards.",
                    NamedTextColor.LIGHT_PURPLE);
        }
    }

    private static int emptySlots(Player p) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) if (it == null) n++;
        return n;
    }

    /** Claims one level of the free or premium track. Returns true if the reward was given. */
    public boolean claim(Player p, boolean premium, int level) {
        PlayerData d = plugin.data(p.getUniqueId());
        resetPassIfNewMonth(d);
        if (level < 1 || level > passLevel(d)) {
            plugin.msg(p, "You haven't reached level " + level + " yet.", NamedTextColor.RED);
            return false;
        }
        if (premium && !hasPremium(p)) {
            plugin.msg(p, plugin.getConfig().getString("battle-pass.premium.buy-message",
                    "You need the Premium pass for this reward."), NamedTextColor.GOLD);
            return false;
        }
        if (claimedSet(d, premium).contains(level)) return false;

        String track = premium ? "premium" : "free";
        List<ItemStack> items = plugin.passEditor().items(track, level);
        if (emptySlots(p) < items.size()) {
            plugin.msg(p, "Your inventory is full. Free some slots and try again.", NamedTextColor.RED);
            return false;
        }
        claimedSet(d, premium).add(level);

        double money = moneyFor(premium, level);
        pay(p, money);
        ConfigurationSection r = plugin.getConfig().getConfigurationSection("battle-pass." + track + "-rewards." + level);
        if (r != null) {
            for (String cmd : r.getStringList("commands")) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("%player%", p.getName()));
            }
        }
        for (ItemStack it : items) p.getInventory().addItem(it);
        plugin.msg(p, (premium ? "Premium" : "Free") + " level " + level + " claimed!  +" + fmt(money) + " $",
                premium ? NamedTextColor.GOLD : NamedTextColor.GREEN);
        return true;
    }

    // ------------------------------------------------------------------
    // Monthly leaderboard
    // ------------------------------------------------------------------
    private List<Map.Entry<UUID, PlayerData>> ranking(String monthKey) {
        List<Map.Entry<UUID, PlayerData>> list = new ArrayList<>();
        for (Map.Entry<UUID, PlayerData> e : plugin.allData().entrySet()) {
            PlayerData d = e.getValue();
            if (d.job != null && monthKey.equals(d.monthKey) && d.monthEarned > 0) list.add(e);
        }
        list.sort((x, y) -> Double.compare(y.getValue().monthEarned, x.getValue().monthEarned));
        return list;
    }

    private static String nameOf(UUID id) {
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "?" : n;
    }

    /** Pays the top players of the finished month when a new month starts. */
    public void checkMonth() {
        String now = month();
        if (plugin.metaMonth.isEmpty()) {
            plugin.metaMonth = now;
            return;
        }
        if (plugin.metaMonth.equals(now)) return;

        String old = plugin.metaMonth;
        plugin.metaMonth = now; // set first so prizes are never paid twice
        if (plugin.getConfig().getBoolean("monthly-rewards.enabled", true)) {
            List<Double> prizes = plugin.getConfig().getDoubleList("monthly-rewards.prizes");
            List<Map.Entry<UUID, PlayerData>> top = ranking(old);
            Bukkit.broadcast(Component.text("✦ Monthly leaderboard winners (" + old + ") ✦", NamedTextColor.GOLD, TextDecoration.BOLD));
            for (int i = 0; i < Math.min(prizes.size(), top.size()); i++) {
                UUID id = top.get(i).getKey();
                OfflinePlayer op = Bukkit.getOfflinePlayer(id);
                plugin.economy().depositPlayer(op, prizes.get(i));
                Bukkit.broadcast(Component.text("#" + (i + 1) + " " + nameOf(id) + " earned " + fmt(top.get(i).getValue().monthEarned)
                        + " $ and wins " + fmt(prizes.get(i)) + " $", NamedTextColor.YELLOW));
            }
            if (top.isEmpty()) Bukkit.broadcast(Component.text("Nobody played last month.", NamedTextColor.GRAY));
        }
        plugin.saveAll();
    }

    public void sendMonthly(CommandSender s) {
        List<Double> prizes = plugin.getConfig().getDoubleList("monthly-rewards.prizes");
        List<Map.Entry<UUID, PlayerData>> top = ranking(month());
        s.sendMessage(Component.empty());
        s.sendMessage(Component.text("✦ Monthly Leaderboard " + month() + " ✦", NamedTextColor.GOLD, TextDecoration.BOLD));
        if (top.isEmpty()) s.sendMessage(Component.text("Nobody is on this list yet.", NamedTextColor.GRAY));
        for (int i = 0; i < Math.min(10, top.size()); i++) {
            Map.Entry<UUID, PlayerData> e = top.get(i);
            Component line = Component.text("#" + (i + 1) + " ", i == 0 ? NamedTextColor.GOLD : NamedTextColor.GRAY, TextDecoration.BOLD)
                    .append(Component.text(nameOf(e.getKey()), NamedTextColor.WHITE))
                    .append(Component.text(" | " + fmt(e.getValue().monthEarned) + " $ earned", NamedTextColor.GRAY));
            if (i < prizes.size()) line = line.append(Component.text(" | Prize: " + fmt(prizes.get(i)) + " $", NamedTextColor.GREEN));
            s.sendMessage(line);
        }
        s.sendMessage(Component.text("Prizes are paid automatically when the month ends.", NamedTextColor.DARK_GRAY));
        s.sendMessage(Component.empty());
    }
}
