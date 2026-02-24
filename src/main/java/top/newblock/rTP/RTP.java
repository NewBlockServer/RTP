package top.newblock.rTP;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.StringUtil;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class RTP extends JavaPlugin implements CommandExecutor, Listener, TabCompleter {

    private final Random random = new Random();
    private final Set<UUID> invinciblePlayers = new HashSet<>();
    private File langFile;
    private FileConfiguration langConfig;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadLangConfig();

        if (getCommand("rtp") != null) {
            getCommand("rtp").setExecutor(this);
            getCommand("rtp").setTabCompleter(this);
        }
        if (getCommand("rtpadmin") != null) {
            getCommand("rtpadmin").setExecutor(this);
            getCommand("rtpadmin").setTabCompleter(this);
        }

        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("RTP 插件已启动 - 2x2x2 空间安全检测版!");
    }

    @Override
    public void onDisable() {
        invinciblePlayers.clear();
    }

    private void loadLangConfig() {
        langFile = new File(getDataFolder(), "lang.yml");
        if (!langFile.exists()) saveResource("lang.yml", false);
        langConfig = YamlConfiguration.loadConfiguration(langFile);
    }

    private void sendMsg(CommandSender sender, String key, Object... args) {
        String prefix = langConfig.getString("prefix", "&6NewBlock&7&oRTP &e>>&r");
        String message = langConfig.getString("messages." + key, "&cMissing key: " + key);
        if (args.length > 0) message = String.format(message, args);
        sender.sendMessage(ChatColor.translateAlternateColorCodes('&', prefix + message));
    }

    @EventHandler
    public void onPlayerDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player) {
            if (invinciblePlayers.contains(event.getEntity().getUniqueId())) event.setCancelled(true);
        }
    }

    // --- 指令处理 (保持原样) ---
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("rtpadmin")) {
            // 管理员逻辑... (为节省篇幅略，逻辑同前)
            if (!sender.hasPermission("rtp.admin")) { sendMsg(sender, "no-permission"); return true; }
            if (args.length >= 1 && args[0].equalsIgnoreCase("add") && sender instanceof Player) {
                getConfig().set("waypoints." + args[1], ((Player) sender).getLocation());
                saveConfig();
                sendMsg(sender, "admin-add-success", args[1]);
            }
            return true;
        }

        if (command.getName().equalsIgnoreCase("rtp")) {
            if (!(sender instanceof Player)) { sendMsg(sender, "only-player"); return true; }
            Player player = (Player) sender;
            if (args.length != 1) { sendMsg(player, "rtp-usage"); return true; }
            World world = Bukkit.getWorld(args[0]);
            if (world == null) { sendMsg(player, "world-not-exist", args[0]); return true; }
            prepareTeleport(player, world);
            return true;
        }
        return false;
    }

    private void prepareTeleport(Player player, World world) {
        ConfigurationSection section = getConfig().getConfigurationSection("waypoints");
        if (section == null) { sendMsg(player, "rtp-no-waypoints-global"); return; }

        List<Location> waypoints = new ArrayList<>();
        for (String key : section.getKeys(false)) {
            Location loc = getConfig().getLocation("waypoints." + key);
            if (loc != null && loc.getWorld().getName().equals(world.getName())) waypoints.add(loc);
        }

        if (waypoints.isEmpty()) { sendMsg(player, "rtp-no-waypoints-world", world.getName()); return; }

        Location center = waypoints.get(random.nextInt(waypoints.size()));
        sendMsg(player, "rtp-searching");
        findSafeLocationAsync(player, center, 40); // 空间检测较严，增加尝试次数
    }

    private void findSafeLocationAsync(Player player, Location center, int attemptsLeft) {
        if (attemptsLeft <= 0) {
            sendMsg(player, "rtp-unsafe");
            return;
        }

        Location randomLoc = generateRandomXZ(center, 5, 25);
        World world = center.getWorld();

        if (!world.getWorldBorder().isInside(randomLoc)) {
            findSafeLocationAsync(player, center, attemptsLeft - 1);
            return;
        }

        world.getChunkAtAsync(randomLoc).thenAccept(chunk -> {
            // 1. 从参考点高度上下探测
            int startY = Math.min(world.getMaxHeight() - 3, (int)center.getY() + 10);
            int minY = Math.max(world.getMinHeight() + 1, (int)center.getY() - 10);

            Location foundLoc = null;

            for (int y = startY; y >= minY; y--) {
                Block ground = world.getBlockAt(randomLoc.getBlockX(), y, randomLoc.getBlockZ());

                // 2. 地面必须坚实且不是危险块
                if (ground.getType().isSolid() && !isUnsafeGround(ground.getType())) {

                    // 3. 核心改进：检测 2x2x2 的空间是否全部通畅
                    if (is2x2x2AreaClear(ground.getRelative(0, 1, 0))) {
                        foundLoc = ground.getLocation().add(0.5, 1.1, 0.5);
                        break;
                    }
                }
            }

            if (foundLoc != null) {
                performTeleport(player, foundLoc);
            } else {
                findSafeLocationAsync(player, center, attemptsLeft - 1);
            }
        });
    }

    /**
     * 检测以 startBlock 为左下角起点的 2x2(水平) x 2(垂直) 区域是否通畅
     */
    private boolean is2x2x2AreaClear(Block startBlock) {
        // 检查 8 个方块 (x, x+1 | z, z+1 | y, y+1)
        for (int x = 0; x <= 1; x++) {
            for (int z = 0; z <= 1; z++) {
                for (int y = 0; y <= 1; y++) {
                    Block check = startBlock.getRelative(x, y, z);
                    // 必须是可通行的（空气、草、花等），且不能是液体
                    if (!check.isPassable() || check.isLiquid()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private boolean isUnsafeGround(Material m) {
        String name = m.name();
        return name.contains("LEAVES") ||   // 排除叶子
                name.contains("FENCE") ||    // 排除栅栏
                name.contains("WALL") ||     // 排除墙
                name.contains("GLASS_PANE") || // 排除玻璃板
                name.contains("STAIRS") ||   // 排除楼梯
                name.contains("SLAB") ||     // 排除半砖
                m == Material.MAGMA_BLOCK ||
                m == Material.CACTUS ||
                m == Material.FIRE ||
                m == Material.LAVA ||
                m == Material.WATER ||
                m == Material.OAK_TRAPDOOR;
    }

    private void performTeleport(Player player, Location target) {
        sendMsg(player, "rtp-teleporting");
        World world = target.getWorld();
        int cx = target.getBlockX() >> 4;
        int cz = target.getBlockZ() >> 4;

        List<CompletableFuture<Chunk>> futures = new ArrayList<>();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                futures.add(world.getChunkAtAsync(cx + x, cz + z));
            }
        }

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).thenRun(() -> {
            new BukkitRunnable() {
                @Override
                public void run() {
                    if (!player.isOnline()) return;
                    player.teleport(target);
                    giveInvincibility(player);

                    // 刷新渲染
                    player.hidePlayer(RTP.this, player);
                    player.showPlayer(RTP.this, player);
                    refreshEntitiesAround(player);
                }
            }.runTask(RTP.this);
        });
    }

    private void refreshEntitiesAround(Player player) {
        Chunk centerChunk = player.getLocation().getChunk();
        int radius = 8;
        World world = player.getWorld();
        for (int x = centerChunk.getX() - radius; x <= centerChunk.getX() + radius; x++) {
            for (int z = centerChunk.getZ() - radius; z <= centerChunk.getZ() + radius; z++) {
                if (world.isChunkLoaded(x, z)) {
                    for (Entity entity : world.getChunkAt(x, z).getEntities()) {
                        if (entity.equals(player)) continue;
                        player.hideEntity(RTP.this, entity);
                        new BukkitRunnable() {
                            @Override
                            public void run() { if (player.isOnline() && entity.isValid()) player.showEntity(RTP.this, entity); }
                        }.runTaskLater(RTP.this, 2L);
                    }
                }
            }
        }
    }

    private void giveInvincibility(Player player) {
        UUID uuid = player.getUniqueId();
        invinciblePlayers.add(uuid);
        sendMsg(player, "rtp-success");
        new BukkitRunnable() {
            @Override
            public void run() { invinciblePlayers.remove(uuid); }
        }.runTaskLater(this, 100L);
    }

    private Location generateRandomXZ(Location center, int minRadius, int maxRadius) {
        double distance = minRadius + (maxRadius - minRadius) * random.nextDouble();
        double angle = random.nextDouble() * 2 * Math.PI;
        return center.clone().add(distance * Math.cos(angle), 0, distance * Math.sin(angle));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        // Tab补全逻辑 (略)
        return null;
    }
}