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
        getLogger().info("RTP 插件已启动!");
    }

    @Override
    public void onDisable() {
        invinciblePlayers.clear();
    }

    private void loadLangConfig() {
        langFile = new File(getDataFolder(), "lang.yml");
        if (!langFile.exists()) {
            saveResource("lang.yml", false);
        }
        langConfig = YamlConfiguration.loadConfiguration(langFile);

        // 补全可能缺失的语言项
        boolean changed = false;
        if (!langConfig.contains("messages.admin-list-header")) {
            langConfig.set("messages.admin-list-header", "&a当前世界参考点列表:");
            changed = true;
        }
        if (!langConfig.contains("messages.admin-removeall-world-success")) {
            langConfig.set("messages.admin-removeall-world-success", "&a已成功删除当前世界的所有参考点。");
            changed = true;
        }
        if (changed) {
            try { langConfig.save(langFile); } catch (IOException ignored) {}
        }
    }

    private void sendMsg(CommandSender sender, String key, Object... args) {
        String prefix = langConfig.getString("prefix", "&6NewBlock&7&oRTP &e>>&r");
        String message = langConfig.getString("messages." + key, "&cMissing key: " + key);
        if (args.length > 0) message = String.format(message, args);
        sender.sendMessage(ChatColor.translateAlternateColorCodes('&', prefix + message));
    }

    private void sendHelpList(CommandSender sender, String key) {
        List<String> lines = langConfig.getStringList("messages." + key);
        if (lines != null) {
            for (String line : lines) sender.sendMessage(ChatColor.translateAlternateColorCodes('&', line));
        }
    }

    @EventHandler
    public void onPlayerDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player) {
            if (invinciblePlayers.contains(event.getEntity().getUniqueId())) event.setCancelled(true);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {

        if (command.getName().equalsIgnoreCase("rtpadmin")) {
            if (!sender.hasPermission("rtp.admin")) {
                sendMsg(sender, "no-permission");
                return true;
            }
            if (args.length < 1) {
                sendHelpList(sender, "admin-help");
                return true;
            }

            String sub = args[0].toLowerCase();

            // --- Admin List ---
            if (sub.equals("list")) {
                if (!(sender instanceof Player)) {
                    sendMsg(sender, "only-player");
                    return true;
                }
                Player p = (Player) sender;
                ConfigurationSection section = getConfig().getConfigurationSection("waypoints");
                if (section == null) {
                    sendMsg(p, "rtp-no-waypoints-global");
                    return true;
                }
                sendMsg(p, "admin-list-header");
                for (String key : section.getKeys(false)) {
                    Location loc = getConfig().getLocation("waypoints." + key);
                    if (loc != null && loc.getWorld() != null && loc.getWorld().equals(p.getWorld())) {
                        p.sendMessage(ChatColor.GRAY + " - " + ChatColor.YELLOW + key +
                                ChatColor.WHITE + " [" + loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ() + "]");
                    }
                }
                return true;
            }

            // --- Admin Add ---
            if (sub.equals("add")) {
                if (args.length != 2 || !(sender instanceof Player)) {
                    sendMsg(sender, "admin-add-usage");
                    return true;
                }
                Player player = (Player) sender;
                getConfig().set("waypoints." + args[1], player.getLocation());
                saveConfig();
                sendMsg(sender, "admin-add-success", args[1]);
                return true;
            }

            // --- Admin Remove (Single) ---
            if (sub.equals("remove")) {
                if (args.length != 2) {
                    sendMsg(sender, "admin-remove-usage");
                    return true;
                }
                if (getConfig().contains("waypoints." + args[1])) {
                    getConfig().set("waypoints." + args[1], null);
                    saveConfig();
                    sendMsg(sender, "admin-remove-success", args[1]);
                } else {
                    sendMsg(sender, "admin-remove-not-found", args[1]);
                }
                return true;
            }

            // --- Admin RemoveAll (Current World Only) ---
            if (sub.equals("removeall")) {
                if (!(sender instanceof Player)) {
                    sendMsg(sender, "only-player");
                    return true;
                }
                Player p = (Player) sender;
                String currentWorld = p.getWorld().getName();
                ConfigurationSection section = getConfig().getConfigurationSection("waypoints");

                if (section != null) {
                    for (String key : section.getKeys(false)) {
                        Location loc = getConfig().getLocation("waypoints." + key);
                        if (loc != null && loc.getWorld() != null && loc.getWorld().getName().equals(currentWorld)) {
                            getConfig().set("waypoints." + key, null);
                        }
                    }
                    saveConfig();
                }
                sendMsg(p, "admin-removeall-world-success");
                return true;
            }
            return true;
        }

        if (command.getName().equalsIgnoreCase("rtp")) {
            if (!(sender instanceof Player)) {
                sendMsg(sender, "only-player");
                return true;
            }
            Player player = (Player) sender;

            if (args.length != 1) {
                sendMsg(player, "rtp-usage");
                return true;
            }

            World targetWorld = Bukkit.getWorld(args[0]);
            if (targetWorld == null) {
                sendMsg(player, "world-not-exist", args[0]);
                return true;
            }
            prepareTeleport(player, targetWorld);
            return true;
        }
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> completions = new ArrayList<>();
        if (command.getName().equalsIgnoreCase("rtp")) {
            if (args.length == 1) {
                List<String> worlds = new ArrayList<>();
                for (World w : Bukkit.getWorlds()) worlds.add(w.getName());
                StringUtil.copyPartialMatches(args[0], worlds, completions);
            }
        } else if (command.getName().equalsIgnoreCase("rtpadmin")) {
            if (args.length == 1) {
                StringUtil.copyPartialMatches(args[0], Arrays.asList("add", "remove", "removeall", "list"), completions);
            } else if (args.length == 2 && args[0].equalsIgnoreCase("remove")) {
                ConfigurationSection section = getConfig().getConfigurationSection("waypoints");
                if (section != null) {
                    StringUtil.copyPartialMatches(args[1], section.getKeys(false), completions);
                }
            }
        }
        Collections.sort(completions);
        return completions;
    }

    private void prepareTeleport(Player player, World world) {
        ConfigurationSection section = getConfig().getConfigurationSection("waypoints");
        if (section == null) {
            sendMsg(player, "rtp-no-waypoints-global");
            return;
        }

        List<Location> validWaypoints = new ArrayList<>();
        for (String key : section.getKeys(false)) {
            Location loc = getConfig().getLocation("waypoints." + key);
            if (loc != null && loc.getWorld() != null && loc.getWorld().getName().equals(world.getName())) {
                validWaypoints.add(loc);
            }
        }

        if (validWaypoints.isEmpty()) {
            sendMsg(player, "rtp-no-waypoints-world", world.getName());
            return;
        }

        Location center = validWaypoints.get(random.nextInt(validWaypoints.size()));
        sendMsg(player, "rtp-searching");
        findSafeLocationAsync(player, center, 20);
    }

    private void findSafeLocationAsync(Player player, Location center, int attemptsLeft) {
        if (attemptsLeft <= 0) {
            sendMsg(player, "rtp-unsafe");
            return;
        }

        Location randomLoc = generateRandomXZ(center, 5, 25);
        World world = center.getWorld();

        WorldBorder border = world.getWorldBorder();
        double size = border.getSize() / 2;
        Location borderCenter = border.getCenter();
        if (Math.abs(randomLoc.getX() - borderCenter.getX()) > size || Math.abs(randomLoc.getZ() - borderCenter.getZ()) > size) {
            findSafeLocationAsync(player, center, attemptsLeft - 1);
            return;
        }

        world.getChunkAtAsync(randomLoc).thenAccept(chunk -> {
            int highestY = world.getHighestBlockYAt(randomLoc.getBlockX(), randomLoc.getBlockZ());

            // Y 轴浮动范围校验：不超过参考点上下 5 格
            if (Math.abs(highestY - center.getY()) > 5) {
                findSafeLocationAsync(player, center, attemptsLeft - 1);
                return;
            }

            randomLoc.setY(highestY + 1);
            if (isSafe(randomLoc)) {
                performTeleport(player, randomLoc);
            } else {
                findSafeLocationAsync(player, center, attemptsLeft - 1);
            }
        });
    }

    private void performTeleport(Player player, Location target) {
        sendMsg(player, "rtp-teleporting");
        Location finalLoc = target.add(0.5, 0, 0.5);
        World world = finalLoc.getWorld();

        List<CompletableFuture<Chunk>> futures = new ArrayList<>();
        int cx = finalLoc.getBlockX() >> 4;
        int cz = finalLoc.getBlockZ() >> 4;

        // 预加载周围区块以确保传送流畅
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
                    player.teleport(finalLoc);
                    giveInvincibility(player);

                    // 传送后尝试隐藏并显示玩家自身 (原代码逻辑)
                    player.hidePlayer(RTP.this, player);
                    player.showPlayer(RTP.this, player);

                    // ============================================
                    // 新增: 传送完成后刷新周围实体 (半径10区块)
                    // ============================================
                    refreshEntitiesAround(player);
                }
            }.runTask(RTP.this);
        });
    }

    /**
     * 刷新玩家周围的实体（修复隐形/贴图错误）
     * 逻辑源自 PE_optimize
     */
    private void refreshEntitiesAround(Player player) {
        Chunk centerChunk = player.getLocation().getChunk();
        int centerX = centerChunk.getX();
        int centerZ = centerChunk.getZ();
        int radius = 10; // 刷新半径

        World world = player.getWorld();

        // 遍历周围区块
        for (int x = centerX - radius; x <= centerX + radius; x++) {
            for (int z = centerZ - radius; z <= centerZ + radius; z++) {
                // 仅处理已加载的区块，防止卡顿
                if (world.isChunkLoaded(x, z)) {
                    Chunk chunk = world.getChunkAt(x, z);
                    for (Entity entity : chunk.getEntities()) {
                        // 跳过玩家自己
                        if (entity.equals(player)) continue;

                        // 仅处理存活实体
                        if (!entity.isDead()) {
                            // 对该玩家隐藏实体
                            player.hideEntity(RTP.this, entity);

                            // 2 tick 后重新显示，强制客户端刷新渲染
                            new BukkitRunnable() {
                                @Override
                                public void run() {
                                    if (!entity.isDead() && entity.isValid()) {
                                        player.showEntity(RTP.this, entity);
                                    }
                                }
                            }.runTaskLater(RTP.this, 2L);
                        }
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
            public void run() {
                invinciblePlayers.remove(uuid);
            }
        }.runTaskLater(this, 100L);
    }

    private Location generateRandomXZ(Location center, int minRadius, int maxRadius) {
        double distance = minRadius + (maxRadius - minRadius) * random.nextDouble();
        double angle = random.nextDouble() * 2 * Math.PI;
        return center.clone().add(distance * Math.cos(angle), 0, distance * Math.sin(angle));
    }

    private boolean isSafe(Location loc) {
        World world = loc.getWorld();
        int x = loc.getBlockX();
        int y = loc.getBlockY();
        int z = loc.getBlockZ();

        if (y <= world.getMinHeight() || y + 2 >= world.getMaxHeight()) return false;

        Block ground = world.getBlockAt(x, y - 1, z);
        Block feet = world.getBlockAt(x, y, z);
        Block head = world.getBlockAt(x, y + 1, z);

        Material g = ground.getType();
        if (!g.isSolid() || g == Material.LAVA || g == Material.MAGMA_BLOCK || g == Material.FIRE || g == Material.CACTUS) return false;
        if (feet.getType().isSolid() || feet.isLiquid() || head.getType().isSolid() || head.isLiquid()) return false;

        return true;
    }
}