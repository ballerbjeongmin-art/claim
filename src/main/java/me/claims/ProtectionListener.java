package me.claims;

import org.bukkit.ChatColor;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.entity.*;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.block.Action;
import org.bukkit.projectiles.ProjectileSource;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public class ProtectionListener implements Listener {
    private final ClaimStore store;

    ProtectionListener(ClaimStore store) {
        this.store = store;
    }

    private void guard(Player p, Block b, Cancellable e) {
        Claim c = store.at(b);
        if (!store.allowed(p, c)) {
            e.setCancelled(true);
            p.sendMessage(ChatColor.RED + "This land is claimed by " + owner(c) + ".");
        }
    }

    private static String owner(Claim c) {
        String n = org.bukkit.Bukkit.getOfflinePlayer(c.owner).getName();
        return n == null ? "someone" : n;
    }

    private UUID ownerId(Block b) {
        Claim c = store.at(b);
        return c == null ? null : c.owner;
    }

    /** True if something from 'from' would reach into someone else's claim. */
    private boolean intrudes(Block from, Block to) {
        UUID target = ownerId(to);
        return target != null && !Objects.equals(ownerId(from), target);
    }

    private static Player source(Entity e) {
        if (e instanceof Player p) return p;
        if (e instanceof Projectile pr) {
            ProjectileSource s = pr.getShooter();
            if (s instanceof Player p) return p;
        }
        if (e instanceof TNTPrimed t && t.getSource() instanceof Player p) return p;
        return null;
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) { guard(e.getPlayer(), e.getBlock(), e); }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) { guard(e.getPlayer(), e.getBlock(), e); }

    @EventHandler(ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) { guard(e.getPlayer(), e.getBlock(), e); }

    @EventHandler(ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) { guard(e.getPlayer(), e.getBlock(), e); }

    // Not ignoreCancelled: air clicks arrive pre-cancelled
    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null) return;
        Claim c = store.at(b);
        if (store.allowed(e.getPlayer(), c)) return;
        boolean use = e.getAction() == Action.RIGHT_CLICK_BLOCK || e.getAction() == Action.PHYSICAL;
        if (c.publicUse && use && !(b.getState() instanceof Container)) return;
        e.setCancelled(true);
        e.getPlayer().sendMessage(ChatColor.RED + "This land is claimed by " + owner(c) + ".");
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (!(e.getRightClicked() instanceof Player)) guard(e.getPlayer(), e.getRightClicked().getLocation().getBlock(), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        guard(e.getPlayer(), e.getRightClicked().getLocation().getBlock(), e);
    }

    /** Protects animals, villagers, armor stands etc. Monsters stay attackable. PvP follows each claim's setting. */
    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        Player attacker = source(e.getDamager());
        if (e.getEntity() instanceof Player victim) {
            if (attacker == null || attacker.equals(victim)) return;
            Claim a = store.at(attacker.getLocation());
            Claim v = store.at(victim.getLocation());
            if ((v != null && !v.pvp) || (a != null && !a.pvp)) {
                e.setCancelled(true);
                attacker.sendMessage(ChatColor.RED + "PvP is off in this claim.");
            }
            return;
        }
        if (e.getEntity() instanceof Monster) return;
        if (attacker != null) guard(attacker, e.getEntity().getLocation().getBlock(), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHangingBreak(HangingBreakByEntityEvent e) {
        Player p = source(e.getRemover());
        if (p != null) guard(p, e.getEntity().getLocation().getBlock(), e);
        else if (store.at(e.getEntity().getLocation()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent e) {
        if (e.getPlayer() != null) guard(e.getPlayer(), e.getEntity().getLocation().getBlock(), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> {
            Claim c = store.at(b);
            return c != null && !c.explosions;
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> {
            Claim c = store.at(b);
            return c != null && !c.explosions;
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) {
        if ((e.getEntity() instanceof Enderman || e.getEntity() instanceof Wither) && store.at(e.getBlock()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (store.at(e.getBlock()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (e.getPlayer() != null) guard(e.getPlayer(), e.getBlock(), e);
        else if (store.at(e.getBlock()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (intrudes(e.getBlock(), e.getToBlock())) e.setCancelled(true);
    }

    private boolean pistonIntrudes(Block piston, List<Block> moved, BlockFace dir) {
        if (intrudes(piston, piston.getRelative(dir))) return true;
        for (Block b : moved) {
            if (intrudes(piston, b) || intrudes(piston, b.getRelative(dir))) return true;
        }
        return false;
    }

    @EventHandler(ignoreCancelled = true)
    public void onExtend(BlockPistonExtendEvent e) {
        if (pistonIntrudes(e.getBlock(), e.getBlocks(), e.getDirection())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onRetract(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) {
            if (intrudes(e.getBlock(), b)) { e.setCancelled(true); return; }
        }
    }
}
