package ir.erfan.jobs;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Battle pass menus (small chests): the main menu and the free / premium reward pages.
 * Every text, material and slot comes from guis.yml (slots are counted from 1).
 */
public class PassMenu implements Listener {

    private static final int PER_PAGE = 7;
    private static final LegacyComponentSerializer LEGACY =
            LegacyComponentSerializer.builder().character('&').hexColors().build();

    private final JobsPlugin plugin;
    private YamlConfiguration cfg;

    private static class MenuHolder implements InventoryHolder {
        final Map<Integer, String> actions = new HashMap<>();
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    public PassMenu(JobsPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File f = new File(plugin.getDataFolder(), "guis.yml");
        if (!f.exists()) plugin.saveResource("guis.yml", false);
        cfg = YamlConfiguration.loadConfiguration(f);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------
    private static String fill(String s, Map<String, String> ph) {
        for (Map.Entry<String, String> e : ph.entrySet()) s = s.replace("%" + e.getKey() + "%", e.getValue());
        return s;
    }

    private Component text(String s, Map<String, String> ph) {
        return LEGACY.deserialize(fill(s, ph)).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /** Builds an item from a guis.yml section. A lore line that is exactly "%key%" and has an entry in multi is expanded. */
    private ItemStack build(String path, Map<String, String> ph, Map<String, List<String>> multi) {
        ConfigurationSection s = cfg.getConfigurationSection(path);
        if (s == null) {
            ItemStack it = new ItemStack(Material.BARRIER);
            ItemMeta m = it.getItemMeta();
            m.displayName(Component.text("Missing in guis.yml: " + path, NamedTextColor.RED));
            it.setItemMeta(m);
            return it;
        }
        Material mat = Material.matchMaterial(s.getString("material", "STONE"));
        ItemStack it = new ItemStack(mat != null && mat.isItem() ? mat : Material.STONE);
        it.setAmount(Math.max(1, Math.min(64, s.getInt("amount", 1))));
        ItemMeta meta = it.getItemMeta();
        meta.displayName(text(s.getString("name", " "), ph));
        List<Component> lore = new ArrayList<>();
        for (String line : s.getStringList("lore")) {
            List<String> extra = multi == null ? null : multi.get(line.trim());
            if (extra != null) {
                for (String e : extra) lore.add(text(e, ph));
            } else {
                lore.add(text(line, ph));
            }
        }
        if (!lore.isEmpty()) meta.lore(lore);
        if (s.getBoolean("glow", false)) meta.setEnchantmentGlintOverride(true);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack build(String path, Map<String, String> ph) {
        return build(path, ph, null);
    }

    private void fillAll(Inventory inv) {
        ItemStack f = build("battle-pass.filler", Map.of());
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, f);
    }

    private void put(MenuHolder h, String path, Map<String, String> ph, String action) {
        int slot = cfg.getInt(path + ".slot", 1) - 1;
        if (slot < 0 || slot > 26) return;
        h.inv.setItem(slot, build(path, ph));
        if (action != null) h.actions.put(slot, action);
    }

    private Map<String, String> basePlaceholders(Player p, PlayerData d) {
        Progress pr = plugin.progress();
        int level = pr.passLevel(d);
        int perLevel = pr.pointsPerLevel();
        Map<String, String> ph = new HashMap<>();
        ph.put("level", String.valueOf(level));
        ph.put("max", String.valueOf(pr.maxLevel()));
        ph.put("points", String.valueOf(d.passPoints));
        ph.put("points_into_level", String.valueOf(level >= pr.maxLevel() ? 0 : d.passPoints - level * perLevel));
        ph.put("points_per_level", String.valueOf(perLevel));
        ph.put("claimed_free", String.valueOf(d.passFree.size()));
        ph.put("claimed_premium", String.valueOf(d.passPrem.size()));
        ph.put("available_free", String.valueOf(pr.availableCount(d, false)));
        ph.put("available_premium", String.valueOf(pr.availableCount(d, true)));
        ph.put("premium_status", pr.hasPremium(p)
                ? cfg.getString("battle-pass.premium-status-yes", "&aACTIVE")
                : cfg.getString("battle-pass.premium-status-no", "&cnot owned"));
        ph.put("buy_message", plugin.getConfig().getString("battle-pass.premium.buy-message", ""));
        return ph;
    }

    // ------------------------------------------------------------------
    // Main menu
    // ------------------------------------------------------------------
    public void openMain(Player p) {
        PlayerData d = plugin.data(p.getUniqueId());
        if (d.job == null) {
            plugin.msg(p, "Choose a job first with /job", NamedTextColor.RED);
            return;
        }
        plugin.progress().refreshPass(p);
        Map<String, String> ph = basePlaceholders(p, d);

        MenuHolder h = new MenuHolder();
        h.inv = Bukkit.createInventory(h, 27, text(cfg.getString("battle-pass.main.title", "Battle Pass"), ph));
        fillAll(h.inv);
        put(h, "battle-pass.main.free", ph, "FREE");
        put(h, "battle-pass.main.info", ph, null);
        if (plugin.getConfig().getBoolean("battle-pass.premium.enabled", true)) {
            put(h, "battle-pass.main.premium", ph, "PREMIUM");
        }
        p.openInventory(h.inv);
    }

    // ------------------------------------------------------------------
    // Reward pages
    // ------------------------------------------------------------------
    /** page = -1 opens the page of the first reward that can be claimed (or the current level). */
    public void openRewards(Player p, boolean premium, int page) {
        PlayerData d = plugin.data(p.getUniqueId());
        Progress pr = plugin.progress();
        pr.refreshPass(p);
        int max = pr.maxLevel();
        int pages = Math.max(1, (max + PER_PAGE - 1) / PER_PAGE);
        int reached = pr.passLevel(d);
        boolean owned = !premium || pr.hasPremium(p);

        if (page < 0) {
            int target = Math.min(max, reached + 1);
            if (owned) {
                for (int lv = 1; lv <= reached; lv++) {
                    if (!pr.claimedSet(d, premium).contains(lv)) {
                        target = lv;
                        break;
                    }
                }
            }
            page = (target - 1) / PER_PAGE;
        }
        page = Math.max(0, Math.min(page, pages - 1));

        Map<String, String> ph = basePlaceholders(p, d);
        ph.put("page", String.valueOf(page + 1));
        ph.put("pages", String.valueOf(pages));
        ph.put("track_claimed", ph.get(premium ? "claimed_premium" : "claimed_free"));
        ph.put("track_available", ph.get(premium ? "available_premium" : "available_free"));
        ph.put("track", premium ? "Premium" : "Free");

        MenuHolder h = new MenuHolder();
        String titlePath = "battle-pass.rewards." + (premium ? "title-premium" : "title-free");
        h.inv = Bukkit.createInventory(h, 27, text(cfg.getString(titlePath, "Battle Pass - Page %page%/%pages%"), ph));
        fillAll(h.inv);

        int firstSlot = cfg.getInt("battle-pass.rewards.first-reward-slot", 11) - 1;
        for (int i = 0; i < PER_PAGE; i++) {
            int level = page * PER_PAGE + i + 1;
            if (level > max) break;
            int slot = firstSlot + i;
            if (slot < 9 || slot > 26) continue;

            Map<String, String> lph = new HashMap<>(ph);
            lph.put("level", String.valueOf(level));
            lph.put("money", fmt(pr.moneyFor(premium, level)));
            lph.put("missing", String.valueOf(Math.max(0, level - reached)));

            boolean claimed = pr.claimedSet(d, premium).contains(level);
            String state;
            if (claimed) state = "claimed";
            else if (!owned) state = "needs-premium";
            else if (level <= reached) state = "claimable";
            else state = "locked";

            // status item above the reward
            int statusSlot = slot - 9;
            if (statusSlot >= 0) {
                h.inv.setItem(statusSlot, build("battle-pass.rewards.status." + state, lph));
            }
            // the reward itself (a black pane once claimed)
            if (claimed) {
                h.inv.setItem(slot, build("battle-pass.rewards.claimed-reward", lph));
            } else {
                h.inv.setItem(slot, rewardItem(premium, level, state, lph));
                h.actions.put(slot, "CLAIM:" + level);
            }
        }

        put(h, "battle-pass.rewards.back", ph, "BACK");
        put(h, "battle-pass.rewards.info", ph, null);
        if (page > 0) put(h, "battle-pass.rewards.prev", ph, "PAGE:" + (page - 1));
        if (page < pages - 1) put(h, "battle-pass.rewards.next", ph, "PAGE:" + (page + 1));
        h.actions.put(-1, premium ? "T:PREMIUM" : "T:FREE"); // remembers the track for the click handler
        p.openInventory(h.inv);
    }

    private ItemStack rewardItem(boolean premium, int level, String state, Map<String, String> ph) {
        Progress pr = plugin.progress();
        String track = premium ? "premium" : "free";
        List<String> lines = new ArrayList<>();
        String fmtLine = cfg.getString("battle-pass.rewards.reward-line", "&7- &f%line%");
        for (String l : pr.rewardLines(premium, level)) lines.add(fmtLine.replace("%line%", l));
        Map<String, List<String>> multi = new HashMap<>();
        multi.put("%rewards%", lines);
        multi.put("%hint%", cfg.getStringList("battle-pass.rewards.hint-" + state));

        List<ItemStack> items = plugin.passEditor().items(track, level);
        ItemStack base = build("battle-pass.rewards.reward", ph, multi);
        ItemStack out;
        if (!items.isEmpty()) {
            // show the real first item, with our lore
            out = items.get(0);
            ItemMeta m = out.getItemMeta();
            ItemMeta ours = base.getItemMeta();
            if (!m.hasDisplayName()) m.displayName(ours.displayName());
            m.lore(ours.lore());
            m.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
            out.setItemMeta(m);
        } else {
            String key = premium ? "premium" : "free";
            String icon = pr.isBonusLevel(level) && !premium ? "bonus-" + key : "money-" + key;
            ItemStack iconItem = build("battle-pass.rewards.icons." + icon, ph);
            ItemMeta m = iconItem.getItemMeta();
            ItemMeta ours = base.getItemMeta();
            m.displayName(ours.displayName());
            m.lore(ours.lore());
            iconItem.setItemMeta(m);
            out = iconItem;
        }
        return out;
    }

    private static String fmt(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.format("%.1f", v);
    }

    // ------------------------------------------------------------------
    // Events
    // ------------------------------------------------------------------
    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof MenuHolder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getClickedInventory() != e.getView().getTopInventory()) return;
        String a = h.actions.get(e.getSlot());
        if (a == null) return;
        boolean premium = "T:PREMIUM".equals(h.actions.get(-1));

        if (a.equals("FREE")) {
            openRewards(p, false, -1);
        } else if (a.equals("PREMIUM")) {
            openRewards(p, true, -1);
        } else if (a.equals("BACK")) {
            openMain(p);
        } else if (a.startsWith("PAGE:")) {
            openRewards(p, premium, Integer.parseInt(a.substring(5)));
        } else if (a.startsWith("CLAIM:")) {
            int level = Integer.parseInt(a.substring(6));
            int page = (level - 1) / PER_PAGE;
            if (plugin.progress().claim(p, premium, level)) {
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.4f);
            }
            openRewards(p, premium, page);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof MenuHolder) e.setCancelled(true);
    }
}
