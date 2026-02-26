package top.newblock.rTP;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.StringUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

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
        getLogger().info("RTP 插件已成功加载！");
    }

    private void loadLangConfig() {
        langFile = new File(getDataFolder(), "lang.yml");
        if (!langFile.exists()) saveResource("lang.yml", false);
        langConfig = YamlConfiguration.loadConfiguration(langFile);
    }

    private void sendMsg(CommandSender sender, String key, Object... args) {
        String prefix = langConfig.getString("prefix", "&6RTP &e>>&r ");
        String message = langConfig.getString("messages." + key, "&cMissing: " + key);
        if (args.length > 0) message = String.format(message, args);
        sender.sendMessage(ChatColor.translateAlternateColorCodes('&', prefix + message));
    }

    @EventHandler
    public void onPlayerDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player && invinciblePlayers.contains(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // --- 管理指令 ---
        if (command.getName().equalsIgnoreCase("rtpadmin")) {
            if (!sender.hasPermission("rtp.admin")) {
                sendMsg(sender, "no-permission");
                return true;
            }

            if (args.length == 0) {
                sender.sendMessage("§6§lRTP 管理员指令帮助:");
                sender.sendMessage("§e/rtpadmin add [名称] §7- 添加点位 (不填名称则自动生成)");
                sender.sendMessage("§e/rtpadmin del <名称] §7- 删除指定点位");
                sender.sendMessage("§e/rtpadmin delworld <世界> §7- 删除该世界所有点位");
                sender.sendMessage("§e/rtpadmin copy <源世界> <目标世界> §7- 复制点位坐标");
                sender.sendMessage("§e/rtpadmin reload §7- 重载配置文件");
                return true;
            }

            String sub = args[0].toLowerCase();

            switch (sub) {
                case "add":
                    if (!(sender instanceof Player)) { sendMsg(sender, "only-player"); return true; }
                    Player p = (Player) sender;
                    Location loc = p.getLocation();
                    String pointName;

                    // 如果没填参数，自动生成 X_Y_Z 格式的名称
                    if (args.length < 2) {
                        pointName = loc.getBlockX() + "_" + loc.getBlockY() + "_" + loc.getBlockZ();
                    } else {
                        pointName = args[1];
                    }

                    getConfig().set("waypoints." + pointName, loc);
                    saveConfig();
                    sendMsg(sender, "admin-add-success", pointName);
                    break;

                case "del":
                    if (args.length < 2) { sender.sendMessage("§c用法: /rtpadmin del <名称>"); return true; }
                    if (getConfig().contains("waypoints." + args[1])) {
                        getConfig().set("waypoints." + args[1], null);
                        saveConfig();
                        sender.sendMessage("§a成功删除点位: " + args[1]);
                    } else {
                        sender.sendMessage("§c点位 " + args[1] + " 不存在");
                    }
                    break;

                case "delworld":
                    if (args.length < 2) { sender.sendMessage("§c用法: /rtpadmin delworld <世界>"); return true; }
                    ConfigurationSection ds = getConfig().getConfigurationSection("waypoints");
                    if (ds != null) {
                        int count = 0;
                        for (String key : ds.getKeys(false)) {
                            Location l = ds.getLocation(key);
                            if (l != null && l.getWorld().getName().equalsIgnoreCase(args[1])) {
                                getConfig().set("waypoints." + key, null);
                                count++;
                            }
                        }
                        saveConfig();
                        sender.sendMessage("§a已清理世界 " + args[1] + " 的 " + count + " 个点位");
                    }
                    break;

                case "copy":
                    if (args.length < 3) { sender.sendMessage("§c用法: /rtpadmin copy <源世界> <目标世界>"); return true; }
                    World targetW = Bukkit.getWorld(args[2]);
                    if (targetW == null) { sender.sendMessage("§c目标世界不存在"); return true; }
                    ConfigurationSection cs = getConfig().getConfigurationSection("waypoints");
                    if (cs != null) {
                        int count = 0;
                        for (String key : cs.getKeys(false)) {
                            Location l = cs.getLocation(key);
                            if (l != null && l.getWorld().getName().equalsIgnoreCase(args[1])) {
                                Location nl = l.clone();
                                nl.setWorld(targetW);
                                getConfig().set("waypoints." + key + "_" + targetW.getName(), nl);
                                count++;
                            }
                        }
                        saveConfig();
                        sender.sendMessage("§a已将 " + count + " 个点位复制到 " + args[2]);
                    }
                    break;

                case "reload":
                    reloadConfig();
                    loadLangConfig();
                    sender.sendMessage("§a配置重载成功！");
                    break;

                default:
                    sender.sendMessage("§c未知子指令。输入 /rtpadmin 查看帮助。");
                    break;
            }
            return true;
        }

        // --- 玩家指令 ---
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
            Location loc = section.getLocation(key);
            if (loc != null && loc.getWorld().getName().equals(world.getName())) {
                waypoints.add(loc);
            }
        }

        if (waypoints.isEmpty()) { sendMsg(player, "rtp-no-waypoints-world", world.getName()); return; }

        Location center = waypoints.get(random.nextInt(waypoints.size()));
        sendMsg(player, "rtp-searching");
        findSafeLocationAsync(player, center, 60);
    }

    private void findSafeLocationAsync(Player player, Location center, int attemptsLeft) {
        if (attemptsLeft <= 0) { sendMsg(player, "rtp-unsafe"); return; }

        Location randomLoc = generateRandomXZ(center, 5, 25);
        World world = center.getWorld();

        if (!world.getWorldBorder().isInside(randomLoc)) {
            findSafeLocationAsync(player, center, attemptsLeft - 1);
            return;
        }

        world.getChunkAtAsync(randomLoc).thenAccept(chunk -> {
            // --- 严格高度检测 +-3 ---
            int centerY = (int) center.getY();
            int startY = Math.min(world.getMaxHeight() - 3, centerY + 3);
            int minY = Math.max(world.getMinHeight() + 1, centerY - 3);

            Location foundLoc = null;
            for (int y = startY; y >= minY; y--) {
                Block ground = world.getBlockAt(randomLoc.getBlockX(), y, randomLoc.getBlockZ());
                if (ground.getType().isSolid() && !isUnsafeGround(ground.getType())) {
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

    private boolean is2x2x2AreaClear(Block startBlock) {
        for (int x = 0; x <= 1; x++) {
            for (int z = 0; z <= 1; z++) {
                for (int y = 0; y <= 1; y++) {
                    Block check = startBlock.getRelative(x, y, z);
                    if (!check.isPassable() || check.isLiquid()) return false;
                }
            }
        }
        return true;
    }

    private boolean isUnsafeGround(Material m) {
        String name = m.name();
        return name.contains("LEAVES") || name.contains("FENCE") || name.contains("WALL") ||
                name.contains("GLASS_PANE") || name.contains("STAIRS") || name.contains("SLAB") ||
                m == Material.MAGMA_BLOCK || m == Material.CACTUS || m == Material.FIRE ||
                m == Material.LAVA || m == Material.WATER;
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
                }
            }.runTask(RTP.this);
        });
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
        if (!sender.hasPermission("rtp.admin") && command.getName().equalsIgnoreCase("rtpadmin")) return Collections.emptyList();

        if (command.getName().equalsIgnoreCase("rtp")) {
            if (args.length == 1) {
                return StringUtil.copyPartialMatches(args[0],
                        Bukkit.getWorlds().stream().map(World::getName).collect(Collectors.toList()), new ArrayList<>());
            }
        }

        if (command.getName().equalsIgnoreCase("rtpadmin")) {
            if (args.length == 1) {
                return StringUtil.copyPartialMatches(args[0], Arrays.asList("add", "del", "delworld", "copy", "reload"), new ArrayList<>());
            }
            if (args.length == 2) {
                if (args[0].equalsIgnoreCase("del")) {
                    ConfigurationSection s = getConfig().getConfigurationSection("waypoints");
                    if (s != null) return StringUtil.copyPartialMatches(args[1], new ArrayList<>(s.getKeys(false)), new ArrayList<>());
                }
                if (args[0].equalsIgnoreCase("delworld") || args[0].equalsIgnoreCase("copy")) {
                    return StringUtil.copyPartialMatches(args[1],
                            Bukkit.getWorlds().stream().map(World::getName).collect(Collectors.toList()), new ArrayList<>());
                }
            }
            if (args.length == 3 && args[0].equalsIgnoreCase("copy")) {
                return StringUtil.copyPartialMatches(args[2],
                        Bukkit.getWorlds().stream().map(World::getName).collect(Collectors.toList()), new ArrayList<>());
            }
        }
        return Collections.emptyList();
    }
}