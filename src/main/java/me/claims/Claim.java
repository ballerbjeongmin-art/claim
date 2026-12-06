package me.claims;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public class Claim {
    final String id;
    final UUID owner;
    final String world;
    final int minX, maxX, minZ, maxZ;
    String name;
    boolean pvp, explosions, publicUse;
    final Set<UUID> trusted = new HashSet<>();

    Claim(String id, UUID owner, String world, int minX, int maxX, int minZ, int maxZ, String name) {
        this.id = id;
        this.owner = owner;
        this.world = world;
        this.minX = minX;
        this.maxX = maxX;
        this.minZ = minZ;
        this.maxZ = maxZ;
        this.name = name;
    }

    boolean contains(String w, int x, int z) {
        return world.equals(w) && x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    boolean allows(UUID id) {
        return owner.equals(id) || trusted.contains(id);
    }

    int width() {
        return maxX - minX + 1;
    }

    int depth() {
        return maxZ - minZ + 1;
    }
}
