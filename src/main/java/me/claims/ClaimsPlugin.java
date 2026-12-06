package me.claims;

import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Particle;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ClaimsPlugin extends JavaPlugin implements Listener {
    enum Type { CORNERS, LIST, MENU, TRUST }

    static class Gui implements InventoryHolder {
        final Type type;
        final String claimId;
        Inventory inv;

        Gui(Type type, String claimId) {
            this.type = type;
            this.claimId = claimId;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    static class Corner {
        final String world;
        final int x, z;

        Corner(String world, int x, int z) {
            this.world = world;
            this.x = x;
            this.z = z;
        }
    }

    static class Selection {
        Corner one, two;
    }

    record Prompt(String kind, String claimId, String initial) { }

    private ClaimStore store;
    private final Map<UUID, Selection> selections = new HashMap<>();
    private final Map<UUID, Claim> inside = new HashMap<>();
    private final Map<UUID, Prompt> prompts = new ConcurrentHashMap<>();
    private final Set<UUID> anvils = ConcurrentHashMap.newKeySet();
    private final Map<UUID, BukkitTask> borderTasks = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        store = new ClaimStore(this);
        store.load();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(new ProtectionListener(store), this);
    }

    @Override
    public void onDisable() {
        borderTasks.values().forEach(BukkitTask::cancel);
        if (store != null) store.save();
    }

    // ---------- helpers ----------

    private static void msg(CommandSender p, String text) {
        p.sendMessage(org.bukkit.ChatColor.GOLD + "[Claims] " + org.bukkit.ChatColor.YELLOW + text);
    }

    private static String nameOf(UUID id) {
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "Unknown" : n;
    }

    private static String shown(Claim c) {
        return ChatColor.translateAlternateColorCodes('&', c.name);
    }

    private boolean canManage(Player p, Claim c) {
        return c != null && (c.owner.equals(p.getUniqueId()) || p.hasPermission("claims.admin"));
    }

    private static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(org.bukkit.ChatColor.RESET + name);
        List<String> l = new ArrayList<>();
        for (String s : lore) l.add(org.bukkit.ChatColor.GRAY + s);
        meta.setLore(l);
        it.setItemMeta(meta);
        return it;
    }

    private static String onOff(boolean b) {
        return b ? org.bukkit.ChatColor.GREEN + "ON" : org.bukkit.ChatColor.RED + "OFF";
    }

    private static String size(Claim c) {
        return c.width() + " x " + c.depth() + " (" + (c.width() * c.depth()) + " blocks)";
    }

    // ---------- command ----------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Players only.");
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("menu")) {
            Claim here = store.at(p.getLocation());
            List<Claim> mine = store.ownedBy(p.getUniqueId());
            if (canManage(p, here)) open(p, Type.MENU, here.id);
            else if (mine.isEmpty()) msg(p, "You don't have any claims yet. Use /claim to make one.");
            else if (mine.size() == 1) open(p, Type.MENU, mine.get(0).id);
            else open(p, Type.LIST, null);
        } else if (args.length > 0 && args[0].equalsIgnoreCase("show")) {
            showNearby(p);
        } else {
            open(p, Type.CORNERS, null);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return args.length == 1 ? List.of("menu", "show").stream().filter(x -> x.startsWith(args[0].toLowerCase(Locale.ROOT))).toList() : List.of();
    }

    // ---------- GUI ----------

    private void open(Player p, Type type, String claimId) {
        Gui g = new Gui(type, claimId);
        String title = switch (type) {
            case CORNERS -> "Create a Claim";
            case LIST -> "Your Claims";
            case MENU -> "Claim Menu";
            case TRUST -> "Trusted Players";
        };
        g.inv = Bukkit.createInventory(g, type == Type.CORNERS || type == Type.MENU ? 27 : 54, title);
        build(g, p);
        p.openInventory(g.inv);
    }

    private void fill(Inventory inv) {
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, pane);
    }

    private static String cornerText(Corner c) {
        return c == null ? "Not set" : "x " + c.x + ", z " + c.z + " (" + c.world + ")";
    }

    private void build(Gui g, Player p) {
        Inventory inv = g.inv;
        inv.clear();
        switch (g.type) {
            case CORNERS -> {
                fill(inv);
                Selection sel = selections.computeIfAbsent(p.getUniqueId(), k -> new Selection());
                inv.setItem(11, item(Material.GRASS_BLOCK, org.bukkit.ChatColor.GREEN + "Corner One",
                        "Stand on the first corner,", "then click here.", "Now: " + cornerText(sel.one)));
                inv.setItem(15, item(Material.GRASS_BLOCK, org.bukkit.ChatColor.GREEN + "Corner Two",
                        "Stand on the opposite corner,", "then click here.", "Now: " + cornerText(sel.two)));
                String sizeText = "Set both corners first";
                if (sel.one != null && sel.two != null && sel.one.world.equals(sel.two.world)) {
                    sizeText = (Math.abs(sel.one.x - sel.two.x) + 1) + " x " + (Math.abs(sel.one.z - sel.two.z) + 1) + " blocks";
                }
                inv.setItem(13, item(Material.EMERALD_BLOCK, org.bukkit.ChatColor.GREEN + "" + org.bukkit.ChatColor.BOLD + "Create Claim",
                        "Size: " + sizeText, "Click to create it"));
                inv.setItem(22, item(Material.BARRIER, org.bukkit.ChatColor.RED + "Reset corners"));
                inv.setItem(26, item(Material.CHEST, org.bukkit.ChatColor.GOLD + "My claims", "Open the claim menu"));
                inv.setItem(18, item(Material.LIME_DYE, org.bukkit.ChatColor.GREEN + "Show nearby claims", "Particle borders for 30 seconds:", "green = yours or trusted, red = others"));
            }
            case LIST -> {
                int slot = 0;
                for (Claim c : store.ownedBy(p.getUniqueId())) {
                    if (slot >= 45) break;
                    inv.setItem(slot++, item(Material.GRASS_BLOCK, org.bukkit.ChatColor.GREEN + shown(c),
                            "Size: " + size(c), "From x " + c.minX + ", z " + c.minZ, "Click to manage"));
                }
                inv.setItem(49, item(Material.EMERALD, org.bukkit.ChatColor.GREEN + "New claim"));
            }
            case MENU -> {
                Claim c = store.claims.get(g.claimId);
                if (c == null) return;
                fill(inv);
                inv.setItem(4, item(Material.MAP, org.bukkit.ChatColor.GOLD + shown(c), "Owner: " + nameOf(c.owner),
                        "Size: " + size(c), "From x " + c.minX + ", z " + c.minZ + " to x " + c.maxX + ", z " + c.maxZ));
                inv.setItem(10, item(Material.NAME_TAG, org.bukkit.ChatColor.YELLOW + "Rename claim", "Click, then type in the anvil"));
                inv.setItem(11, item(Material.IRON_SWORD, org.bukkit.ChatColor.YELLOW + "PvP: " + onOff(c.pvp), "Can players fight in here?"));
                inv.setItem(12, item(Material.TNT, org.bukkit.ChatColor.YELLOW + "Explosions: " + onOff(c.explosions), "ON lets explosions break blocks"));
                inv.setItem(13, item(Material.OAK_DOOR, org.bukkit.ChatColor.YELLOW + "Public doors and buttons: " + onOff(c.publicUse),
                        "ON lets anyone use doors,", "buttons and levers (not chests)"));
                inv.setItem(14, item(Material.PLAYER_HEAD, org.bukkit.ChatColor.YELLOW + "Trusted players (" + c.trusted.size() + ")", "Click to manage"));
                inv.setItem(15, item(Material.ENDER_PEARL, org.bukkit.ChatColor.YELLOW + "Teleport to claim", "Goes to the middle"));
                inv.setItem(16, item(Material.LIME_DYE, org.bukkit.ChatColor.GREEN + "Show borders", "Green particle outline for 30 seconds"));
                inv.setItem(22, item(Material.TNT_MINECART, org.bukkit.ChatColor.RED + "Delete claim", "Shift + click to delete"));
                inv.setItem(26, item(Material.ARROW, org.bukkit.ChatColor.RED + "Back"));
            }
            case TRUST -> {
                Claim c = store.claims.get(g.claimId);
                if (c == null) return;
                Set<UUID> ids = new LinkedHashSet<>(c.trusted);
                for (Player o : Bukkit.getOnlinePlayers()) if (!o.getUniqueId().equals(c.owner)) ids.add(o.getUniqueId());
                int slot = 0;
                for (UUID id : ids) {
                    if (slot >= 45) break;
                    boolean t = c.trusted.contains(id);
                    ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                    SkullMeta meta = (SkullMeta) head.getItemMeta();
                    meta.setOwningPlayer(Bukkit.getOfflinePlayer(id));
                    meta.setDisplayName((t ? org.bukkit.ChatColor.GREEN : org.bukkit.ChatColor.WHITE) + nameOf(id));
                    meta.setLore(List.of(org.bukkit.ChatColor.GRAY + (t ? "Trusted. Click to remove." : "Click to trust.")));
                    head.setItemMeta(meta);
                    inv.setItem(slot++, head);
                }
                inv.setItem(49, item(Material.COMPASS, org.bukkit.ChatColor.AQUA + "Find a player by name", "For players who are offline"));
                inv.setItem(53, item(Material.ARROW, org.bukkit.ChatColor.RED + "Back"));
            }
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Gui g)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getInventory()) return;
        int s = e.getRawSlot();
        switch (g.type) {
            case CORNERS -> clickCorners(g, p, s);
            case LIST -> {
                List<Claim> mine = store.ownedBy(p.getUniqueId());
                if (s >= 0 && s < mine.size() && s < 45) open(p, Type.MENU, mine.get(s).id);
                else if (s == 49) open(p, Type.CORNERS, null);
            }
            case MENU, TRUST -> {
                Claim c = store.claims.get(g.claimId);
                if (!canManage(p, c)) {
                    p.closeInventory();
                    return;
                }
                if (g.type == Type.MENU) clickMenu(g, p, c, e, s);
                else clickTrust(g, p, c, e, s);
            }
        }
    }

    private void clickCorners(Gui g, Player p, int s) {
        Selection sel = selections.computeIfAbsent(p.getUniqueId(), k -> new Selection());
        Location l = p.getLocation();
        Corner here = new Corner(l.getWorld().getName(), l.getBlockX(), l.getBlockZ());
        switch (s) {
            case 11 -> { sel.one = here; msg(p, "Corner One set to x " + here.x + ", z " + here.z + "."); }
            case 15 -> { sel.two = here; msg(p, "Corner Two set to x " + here.x + ", z " + here.z + "."); }
            case 22 -> selections.remove(p.getUniqueId());
            case 18 -> { p.closeInventory(); showNearby(p); return; }
            case 26 -> { p.closeInventory(); Bukkit.dispatchCommand(p, "claim menu"); return; }
            case 13 -> {
                createClaim(p, sel);
                return;
            }
            default -> { return; }
        }
        build(g, p);
    }

    private void createClaim(Player p, Selection sel) {
        boolean admin = p.hasPermission("claims.admin");
        if (sel.one == null || sel.two == null) { msg(p, "Set both corners first."); return; }
        if (!sel.one.world.equals(sel.two.world)) { msg(p, "Both corners must be in the same world."); return; }
        if (getConfig().getStringList("disabled-worlds").contains(sel.one.world)) { msg(p, "You can't claim in this world."); return; }
        int minX = Math.min(sel.one.x, sel.two.x), maxX = Math.max(sel.one.x, sel.two.x);
        int minZ = Math.min(sel.one.z, sel.two.z), maxZ = Math.max(sel.one.z, sel.two.z);
        int w = maxX - minX + 1, d = maxZ - minZ + 1;
        int min = getConfig().getInt("min-size");
        if (!admin && (w < min || d < min)) { msg(p, "A claim must be at least " + min + " x " + min + "."); return; }
        if (!admin && (long) w * d > getConfig().getInt("max-area")) { msg(p, "That's too big. The limit is " + getConfig().getInt("max-area") + " blocks."); return; }
        if (!admin && store.ownedBy(p.getUniqueId()).size() >= getConfig().getInt("max-claims")) { msg(p, "You've reached your claim limit."); return; }
        Claim hit = store.overlapping(sel.one.world, minX, maxX, minZ, maxZ);
        if (hit != null) { msg(p, "That overlaps " + nameOf(hit.owner) + "'s claim."); return; }
        Claim c = new Claim(UUID.randomUUID().toString().substring(0, 8), p.getUniqueId(), sel.one.world, minX, maxX, minZ, maxZ, p.getName() + " Claim");
        c.pvp = getConfig().getBoolean("default-pvp");
        store.add(c);
        selections.remove(p.getUniqueId());
        inside.remove(p.getUniqueId());
        p.closeInventory();
        msg(p, "Claim created! Use /claim menu to name it and manage it.");
        check(p, p.getLocation());
        showBorders(p, List.of(c));
    }

    private void clickMenu(Gui g, Player p, Claim c, InventoryClickEvent e, int s) {
        switch (s) {
            case 10 -> { startPrompt(p, new Prompt("name", c.id, c.name), "Type the new claim name. Colors like &a work."); return; }
            case 11 -> c.pvp = !c.pvp;
            case 12 -> c.explosions = !c.explosions;
            case 13 -> c.publicUse = !c.publicUse;
            case 14 -> { open(p, Type.TRUST, c.id); return; }
            case 16 -> { p.closeInventory(); showBorders(p, List.of(c)); return; }
            case 15 -> {
                World w = Bukkit.getWorld(c.world);
                if (w == null) return;
                int x = (c.minX + c.maxX) / 2, z = (c.minZ + c.maxZ) / 2;
                p.closeInventory();
                p.teleport(new Location(w, x + 0.5, w.getHighestBlockYAt(x, z) + 1, z + 0.5));
                return;
            }
            case 22 -> {
                if (!e.isShiftClick()) { msg(p, "Shift + click to delete."); return; }
                store.remove(c);
                inside.values().removeIf(c::equals);
                msg(p, "Claim deleted.");
                p.closeInventory();
                return;
            }
            case 26 -> { open(p, Type.LIST, null); return; }
            default -> { return; }
        }
        store.save();
        build(g, p);
    }

    private void clickTrust(Gui g, Player p, Claim c, InventoryClickEvent e, int s) {
        if (s == 53) { open(p, Type.MENU, c.id); return; }
        if (s == 49) { startPrompt(p, new Prompt("find", c.id, "PlayerName"), "Type the name of the player to trust."); return; }
        ItemStack it = e.getCurrentItem();
        if (it == null || !(it.getItemMeta() instanceof SkullMeta sm) || sm.getOwningPlayer() == null) return;
        UUID id = sm.getOwningPlayer().getUniqueId();
        if (!c.trusted.remove(id)) c.trusted.add(id);
        store.save();
        build(g, p);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Gui) e.setCancelled(true);
    }

    // ---------- anvil text input ----------

    private static ItemStack plain(String name, String... lore) {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        List<String> l = new ArrayList<>();
        for (String x : lore) l.add(org.bukkit.ChatColor.GRAY + x);
        meta.setLore(l);
        it.setItemMeta(meta);
        return it;
    }

    /** Opens an anvil: type in the name box, then click the paper on the right. */
    private void startPrompt(Player p, Prompt prompt, String hint) {
        prompts.put(p.getUniqueId(), prompt);
        p.closeInventory();
        Bukkit.getScheduler().runTask(this, () -> {
            if (!p.isOnline()) return;
            Inventory inv = Bukkit.createInventory(p, InventoryType.ANVIL, "Type here, click the paper");
            inv.setItem(0, plain(prompt.initial()));
            inv.setItem(2, plain(prompt.initial(), "Click to confirm"));
            anvils.add(p.getUniqueId());
            p.openInventory(inv);
            msg(p, hint);
        });
    }

    @EventHandler
    public void onPrepare(PrepareAnvilEvent e) {
        if (!(e.getView().getPlayer() instanceof Player p) || !anvils.contains(p.getUniqueId())) return;
        Prompt pr = prompts.get(p.getUniqueId());
        if (pr == null) return;
        AnvilView v = e.getView();
        String t = v.getRenameText();
        if (t == null || t.isBlank()) t = pr.initial();
        e.setResult(plain(t, "Click to confirm"));
        v.setRepairCost(0);
    }

    @EventHandler
    public void onAnvilClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !anvils.contains(p.getUniqueId())) return;
        e.setCancelled(true);
        Prompt pr = prompts.get(p.getUniqueId());
        if (pr == null || e.getRawSlot() != 2) return;
        String text = pr.initial();
        if (e.getView() instanceof AnvilView v && v.getRenameText() != null && !v.getRenameText().isBlank()) text = v.getRenameText();
        prompts.remove(p.getUniqueId());
        String finalText = text.trim();
        p.closeInventory();
        Bukkit.getScheduler().runTask(this, () -> finish(p, pr, finalText));
    }

    @EventHandler
    public void onAnvilDrag(InventoryDragEvent e) {
        if (anvils.contains(e.getWhoClicked().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler
    public void onAnvilClose(InventoryCloseEvent e) {
        if (!(e.getPlayer() instanceof Player p) || e.getInventory().getType() != InventoryType.ANVIL) return;
        if (!anvils.remove(p.getUniqueId())) return;
        e.getInventory().clear(); // never hand the helper papers to the player
        Prompt pr = prompts.remove(p.getUniqueId());
        if (pr != null) Bukkit.getScheduler().runTask(this, () -> back(p, pr)); // closed with Esc
    }

    private void back(Player p, Prompt pr) {
        Claim c = store.claims.get(pr.claimId());
        if (!p.isOnline() || !canManage(p, c)) return;
        open(p, pr.kind().equals("find") ? Type.TRUST : Type.MENU, c.id);
    }

    private void finish(Player p, Prompt pr, String text) {
        Claim c = store.claims.get(pr.claimId());
        if (!p.isOnline() || !canManage(p, c)) return;
        if (pr.kind().equals("name")) {
            c.name = text.length() > 32 ? text.substring(0, 32) : text;
            store.save();
            inside.remove(p.getUniqueId());
            open(p, Type.MENU, c.id);
        } else {
            @SuppressWarnings("deprecation")
            OfflinePlayer o = Bukkit.getOfflinePlayer(text);
            if (!o.isOnline() && !o.hasPlayedBefore()) msg(p, "That player has never joined.");
            else if (o.getUniqueId().equals(c.owner)) msg(p, "That's the owner.");
            else {
                c.trusted.add(o.getUniqueId());
                store.save();
                msg(p, "Trusted " + nameOf(o.getUniqueId()) + ".");
            }
            open(p, Type.TRUST, c.id);
        }
    }

    // ---------- particle borders ----------

    private void showNearby(Player p) {
        Location l = p.getLocation();
        String world = l.getWorld().getName();
        List<Claim> near = new ArrayList<>();
        for (Claim c : store.claims.values()) {
            if (!c.world.equals(world)) continue;
            int dx = Math.max(Math.max(c.minX - l.getBlockX(), 0), l.getBlockX() - c.maxX);
            int dz = Math.max(Math.max(c.minZ - l.getBlockZ(), 0), l.getBlockZ() - c.maxZ);
            if (dx <= 64 && dz <= 64) near.add(c);
        }
        if (near.isEmpty()) msg(p, "No claims within 64 blocks.");
        else showBorders(p, near);
    }

    private void showBorders(Player p, List<Claim> list) {
        BukkitTask old = borderTasks.remove(p.getUniqueId());
        if (old != null) old.cancel();
        int seconds = getConfig().getInt("border-seconds", 30);
        List<Claim> shown = new ArrayList<>(list);
        msg(p, "Showing borders for " + seconds + " seconds. Green = yours or trusted, red = others.");
        BukkitTask task = new BukkitRunnable() {
            int ticks;

            @Override
            public void run() {
                if (!p.isOnline() || ticks >= seconds * 20) {
                    cancel();
                    borderTasks.remove(p.getUniqueId());
                    return;
                }
                drawBorders(p, shown);
                ticks += 5;
            }
        }.runTaskTimer(this, 0L, 5L);
        borderTasks.put(p.getUniqueId(), task);
    }

    private void drawBorders(Player p, List<Claim> list) {
        Location pl = p.getLocation();
        for (Claim c : list) {
            if (!c.world.equals(pl.getWorld().getName())) continue;
            Particle.DustOptions dust = new Particle.DustOptions(c.allows(p.getUniqueId()) ? Color.LIME : Color.RED, 1.5f);
            int x0 = c.minX, x1 = c.maxX + 1, z0 = c.minZ, z1 = c.maxZ + 1;
            for (int x = x0; x <= x1; x += 2) { edge(p, dust, x, z0); edge(p, dust, x, z1); }
            for (int z = z0; z <= z1; z += 2) { edge(p, dust, x0, z); edge(p, dust, x1, z); }
            edge(p, dust, x1, z0); edge(p, dust, x1, z1); edge(p, dust, x0, z1);
            // tall columns on the four corners
            for (int[] corner : new int[][]{{x0, z0}, {x0, z1}, {x1, z0}, {x1, z1}}) {
                double dx = corner[0] - pl.getX(), dz = corner[1] - pl.getZ();
                if (dx * dx + dz * dz > 48 * 48) continue;
                for (int dy = -3; dy <= 8; dy++) p.spawnParticle(Particle.DUST, corner[0], pl.getY() + dy, corner[1], 1, 0, 0, 0, 0, dust);
            }
        }
    }

    private void edge(Player p, Particle.DustOptions dust, int x, int z) {
        Location pl = p.getLocation();
        double dx = x - pl.getX(), dz = z - pl.getZ();
        if (dx * dx + dz * dz > 48 * 48) return;
        for (int k = 0; k < 3; k++) p.spawnParticle(Particle.DUST, x, pl.getY() + 0.3 + k * 1.2, z, 1, 0, 0, 0, 0, dust);
    }

    // ---------- entering a claim ----------

    private void check(Player p, Location to) {
        Claim now = store.at(to);
        if (now == inside.get(p.getUniqueId())) return;
        if (now == null) inside.remove(p.getUniqueId());
        else inside.put(p.getUniqueId(), now);
        String text;
        if (now == null) text = ChatColor.GRAY + "Wilderness";
        else text = (now.allows(p.getUniqueId()) ? ChatColor.GREEN : ChatColor.GOLD) + shown(now);
        p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(text));
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        Location from = e.getFrom();
        if (to == null || (from.getWorld() == to.getWorld() && from.getBlockX() == to.getBlockX() && from.getBlockZ() == to.getBlockZ())) return;
        check(e.getPlayer(), to);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        check(e.getPlayer(), e.getPlayer().getLocation());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        inside.remove(id);
        prompts.remove(id);
        anvils.remove(id);
        selections.remove(id);
        BukkitTask t = borderTasks.remove(id);
        if (t != null) t.cancel();
    }
}
