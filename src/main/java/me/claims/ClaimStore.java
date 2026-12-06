package me.claims;

import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.*;

public class ClaimStore {
    private final ClaimsPlugin plugin;
    private final File file;
    final Map<String, Claim> claims = new LinkedHashMap<>();
    private final Map<String, List<Claim>> index = new HashMap<>();
    private boolean loaded;

    ClaimStore(ClaimsPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "claims-v2.yml");
    }

    private static String ck(String world, int cx, int cz) {
        return world + ";" + cx + ";" + cz;
    }

    private void reindex() {
        index.clear();
        for (Claim c : claims.values()) {
            for (int cx = c.minX >> 4; cx <= c.maxX >> 4; cx++)
                for (int cz = c.minZ >> 4; cz <= c.maxZ >> 4; cz++)
                    index.computeIfAbsent(ck(c.world, cx, cz), k -> new ArrayList<>()).add(c);
        }
    }

    Claim at(String world, int x, int z) {
        List<Claim> list = index.get(ck(world, x >> 4, z >> 4));
        if (list == null) return null;
        for (Claim c : list) if (c.contains(world, x, z)) return c;
        return null;
    }

    Claim at(Location l) {
        return l.getWorld() == null ? null : at(l.getWorld().getName(), l.getBlockX(), l.getBlockZ());
    }

    Claim at(Block b) {
        return at(b.getWorld().getName(), b.getX(), b.getZ());
    }

    boolean allowed(Player p, Claim c) {
        return c == null || c.allows(p.getUniqueId()) || p.hasPermission("claims.admin");
    }

    Claim overlapping(String world, int minX, int maxX, int minZ, int maxZ) {
        for (Claim c : claims.values()) {
            if (c.world.equals(world) && minX <= c.maxX && c.minX <= maxX && minZ <= c.maxZ && c.minZ <= maxZ) return c;
        }
        return null;
    }

    List<Claim> ownedBy(UUID id) {
        List<Claim> list = new ArrayList<>();
        for (Claim c : claims.values()) if (c.owner.equals(id)) list.add(c);
        return list;
    }

    void add(Claim c) {
        claims.put(c.id, c);
        reindex();
        save();
    }

    void remove(Claim c) {
        claims.remove(c.id);
        reindex();
        save();
    }

    void load() {
        if (file.exists()) {
            YamlConfiguration yml = new YamlConfiguration();
            try {
                yml.load(file);
            } catch (Exception e) {
                // Stop so a damaged file is never overwritten with partial data
                throw new IllegalStateException("Could not read claims-v2.yml", e);
            }
            ConfigurationSection root = yml.getConfigurationSection("claims");
            if (root != null) {
                for (String id : root.getKeys(false)) {
                    ConfigurationSection s = root.getConfigurationSection(id);
                    Claim c = new Claim(id, UUID.fromString(s.getString("owner")), s.getString("world"),
                            s.getInt("min-x"), s.getInt("max-x"), s.getInt("min-z"), s.getInt("max-z"), s.getString("name", "Claim"));
                    c.pvp = s.getBoolean("pvp");
                    c.explosions = s.getBoolean("explosions");
                    c.publicUse = s.getBoolean("public-use");
                    for (String t : s.getStringList("trusted")) c.trusted.add(UUID.fromString(t));
                    claims.put(id, c);
                }
            }
        }
        loaded = true;
        reindex();
    }

    void save() {
        if (!loaded) return;
        YamlConfiguration yml = new YamlConfiguration();
        for (Claim c : claims.values()) {
            String p = "claims." + c.id + ".";
            yml.set(p + "owner", c.owner.toString());
            yml.set(p + "world", c.world);
            yml.set(p + "min-x", c.minX);
            yml.set(p + "max-x", c.maxX);
            yml.set(p + "min-z", c.minZ);
            yml.set(p + "max-z", c.maxZ);
            yml.set(p + "name", c.name);
            yml.set(p + "pvp", c.pvp);
            yml.set(p + "explosions", c.explosions);
            yml.set(p + "public-use", c.publicUse);
            yml.set(p + "trusted", c.trusted.stream().map(UUID::toString).toList());
        }
        try {
            yml.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save claims-v2.yml: " + e.getMessage());
        }
    }
}
