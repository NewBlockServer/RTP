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
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.StringUtil;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

public final class RTP extends JavaPlugin implements CommandExecutor, Listener, TabCompleter {

    private static final class Waypoint {
        final String worldName;
        final double x;
        final double y;
        final double z;
        final float yaw;
        final float pitch;

        Waypoint(String worldName, double x, double y, double z, float yaw, float pitch) {
            this.worldName = worldName;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.pitch = pitch;
        }

        Location toLocation(World world) {
            return new Location(world, x, y, z, yaw, pitch);
        }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("world", worldName);
            m.put("x", x);
            m.put("y", y);
            m.put("z", z);
            m.put("pitch", (double) pitch);
            m.put("yaw", (double) yaw);
            return m;
        }
    }

    private final Set<UUID> invinciblePlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> teleportingPlayers = ConcurrentHashMap.newKeySet();
    private final Map<String, Waypoint> waypoints = new ConcurrentHashMap<>();
    private final Object configLock = new Object();
    private Map<String, Object> rawConfigRoot = new LinkedHashMap<>();
    private File langFile;
    private volatile FileConfiguration langConfig;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadWaypoints();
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
        getLogger().info("RTP 插件已成功加载！(点位数: " + waypoints.size() + ")");
    }

    @Override
    public void onDisable() {
        invinciblePlayers.clear();
        teleportingPlayers.clear();
        Bukkit.getAsyncScheduler().cancelTasks(this);
    }

    @SuppressWarnings("unchecked")
    private void loadWaypoints() {
        synchronized (configLock) {
            waypoints.clear();
            rawConfigRoot = new LinkedHashMap<>();
            File file = new File(getDataFolder(), "config.yml");
            if (!file.exists()) {
                return;
            }
            try (InputStreamReader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
                Object loaded = new Yaml().load(reader);
                if (loaded instanceof Map<?, ?> map) {
                    for (Map.Entry<?, ?> entry : map.entrySet()) {
                        if (entry.getKey() != null) {
                            rawConfigRoot.put(String.valueOf(entry.getKey()), entry.getValue());
                        }
                    }
                }
                Object wpObj = rawConfigRoot.get("waypoints");
                if (wpObj instanceof Map<?, ?> wpMap) {
                    for (Map.Entry<?, ?> entry : wpMap.entrySet()) {
                        if (entry.getKey() == null || !(entry.getValue() instanceof Map<?, ?> locMap)) {
                            continue;
                        }
                        Object worldObj = locMap.get("world");
                        if (worldObj == null) continue;
                        String worldName = String.valueOf(worldObj).trim();
                        if (worldName.isEmpty()) continue;
                        double x = toDouble(locMap.get("x"));
                        double y = toDouble(locMap.get("y"));
                        double z = toDouble(locMap.get("z"));
                        float yaw = (float) toDouble(locMap.get("yaw"));
                        float pitch = (float) toDouble(locMap.get("pitch"));
                        waypoints.put(String.valueOf(entry.getKey()), new Waypoint(worldName, x, y, z, yaw, pitch));
                    }
                }
            } catch (Exception e) {
                getLogger().warning("读取 config.yml 点位失败: " + e.getMessage());
            }
        }
    }

    private void saveWaypoints() {
        synchronized (configLock) {
            File file = new File(getDataFolder(), "config.yml");
            Map<String, Object> wpSection = new LinkedHashMap<>();
            List<String> keys = new ArrayList<>(waypoints.keySet());
            Collections.sort(keys);
            for (String key : keys) {
                Waypoint wp = waypoints.get(key);
                if (wp != null) {
                    wpSection.put(key, wp.toMap());
                }
            }
            rawConfigRoot.put("waypoints", wpSection);
            DumperOptions opts = new DumperOptions();
            opts.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
            opts.setPrettyFlow(true);
            opts.setAllowUnicode(true);
            try (OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
                new Yaml(opts).dump(rawConfigRoot, writer);
            } catch (Exception e) {
                getLogger().warning("保存 config.yml 点位失败: " + e.getMessage());
            }
        }
    }

    private static double toDouble(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof String s) {
            try { return Double.parseDouble(s); } catch (NumberFormatException ignored) {}
        }
        return 0.0;
    }

    private void loadLangConfig() {
        langFile = new File(getDataFolder(), "lang.yml");
        if (!langFile.exists()) saveResource("lang.yml", false);
        langConfig = YamlConfiguration.loadConfiguration(langFile);
    }

    private void sendMsg(CommandSender sender, String key, Object... args) {
        FileConfiguration cfg = langConfig;
        String prefix = cfg.getString("prefix", "&6RTP &e>>&r ");
        String message = cfg.getString("messages." + key, "&cMissing: " + key);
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

                    if (loc.getWorld() == null) {
                        sender.sendMessage("§c无法获取当前所在世界");
                        return true;
                    }
                    waypoints.put(pointName, new Waypoint(
                            loc.getWorld().getName(),
                            loc.getX(), loc.getY(), loc.getZ(),
                            loc.getYaw(), loc.getPitch()));
                    saveWaypoints();
                    sendMsg(sender, "admin-add-success", pointName);
                    break;

                case "del":
                    if (args.length < 2) { sender.sendMessage("§c用法: /rtpadmin del <名称>"); return true; }
                    if (waypoints.remove(args[1]) != null) {
                        saveWaypoints();
                        sender.sendMessage("§a成功删除点位: " + args[1]);
                    } else {
                        sender.sendMessage("§c点位 " + args[1] + " 不存在");
                    }
                    break;

                case "delworld":
                    if (args.length < 2) { sender.sendMessage("§c用法: /rtpadmin delworld <世界>"); return true; }
                    int delCount = 0;
                    for (Map.Entry<String, Waypoint> entry : new ArrayList<>(waypoints.entrySet())) {
                        if (entry.getValue().worldName.equalsIgnoreCase(args[1])) {
                            if (waypoints.remove(entry.getKey()) != null) delCount++;
                        }
                    }
                    saveWaypoints();
                    sender.sendMessage("§a已清理世界 " + args[1] + " 的 " + delCount + " 个点位");
                    break;

                case "copy":
                    if (args.length < 3) { sender.sendMessage("§c用法: /rtpadmin copy <源世界> <目标世界>"); return true; }
                    World targetW = Bukkit.getWorld(args[2]);
                    if (targetW == null) { sender.sendMessage("§c目标世界不存在"); return true; }
                    int copyCount = 0;
                    for (Map.Entry<String, Waypoint> entry : new ArrayList<>(waypoints.entrySet())) {
                        Waypoint wp = entry.getValue();
                        if (wp.worldName.equalsIgnoreCase(args[1])) {
                            waypoints.put(entry.getKey() + "_" + targetW.getName(),
                                    new Waypoint(targetW.getName(), wp.x, wp.y, wp.z, wp.yaw, wp.pitch));
                            copyCount++;
                        }
                    }
                    saveWaypoints();
                    sender.sendMessage("§a已将 " + copyCount + " 个点位复制到 " + args[2]);
                    break;

                case "reload":
                    loadWaypoints();
                    loadLangConfig();
                    sender.sendMessage("§a配置重载成功！(点位数: " + waypoints.size() + ")");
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
        if (waypoints.isEmpty()) { sendMsg(player, "rtp-no-waypoints-global"); return; }

        List<Location> worldWaypoints = new ArrayList<>();
        for (Waypoint wp : waypoints.values()) {
            if (wp.worldName.equalsIgnoreCase(world.getName())) {
                worldWaypoints.add(wp.toLocation(world));
            }
        }

        if (worldWaypoints.isEmpty()) { sendMsg(player, "rtp-no-waypoints-world", world.getName()); return; }

        UUID uuid = player.getUniqueId();
        if (!teleportingPlayers.add(uuid)) {
            return;
        }

        Location center = worldWaypoints.get(ThreadLocalRandom.current().nextInt(worldWaypoints.size()));
        sendMsg(player, "rtp-searching");

        // 预先批量生成 60 个候选点并按区块聚合（5~25 格半径只跨 2~4 个区块）：
        // 每个区块只需加载一次并在单次 RegionScheduler 回调里扫描该区块内所有候选点，
        // 彻底避免原先“每失败 1 次就重新异步加载区块 + 跨区域等 tick”的串行长耗时。
        Map<Long, List<int[]>> chunkCandidates = new LinkedHashMap<>();
        int maxAttempts = 60;
        for (int i = 0; i < maxAttempts; i++) {
            Location candidate = generateRandomXZ(center, 5, 25);
            if (!world.getWorldBorder().isInside(candidate)) continue;
            int bx = candidate.getBlockX();
            int bz = candidate.getBlockZ();
            // 避开区块边缘 (x&15==15 或 z&15==15)，防止 is2x2x2AreaClear 跨区块触发同步加载卡服
            if ((bx & 15) == 15) bx--;
            if ((bz & 15) == 15) bz--;
            int cx = bx >> 4;
            int cz = bz >> 4;
            long chunkKey = (((long) cx) << 32) ^ (cz & 0xffffffffL);
            chunkCandidates.computeIfAbsent(chunkKey, k -> new ArrayList<>()).add(new int[]{bx, bz});
        }

        if (chunkCandidates.isEmpty()) {
            teleportingPlayers.remove(uuid);
            sendMsg(player, "rtp-unsafe");
            return;
        }

        List<Map.Entry<Long, List<int[]>>> batches = new ArrayList<>(chunkCandidates.entrySet());
        // 优先扫描已加载的区块（零磁盘 IO），其次按候选点数量降序，命中率最高
        batches.sort((a, b) -> {
            int ax = (int) (a.getKey() >> 32);
            int az = (int) (long) a.getKey();
            int bx = (int) (b.getKey() >> 32);
            int bz = (int) (long) b.getKey();
            boolean aLoaded = world.isChunkLoaded(ax, az);
            boolean bLoaded = world.isChunkLoaded(bx, bz);
            if (aLoaded != bLoaded) return aLoaded ? -1 : 1;
            return Integer.compare(b.getValue().size(), a.getValue().size());
        });

        scanChunkBatch(player, world, center, batches, 0);
    }

    private void scanChunkBatch(Player player, World world, Location center,
                                List<Map.Entry<Long, List<int[]>>> batches, int index) {
        UUID uuid = player.getUniqueId();
        if (!isEnabled() || !player.isOnline()) {
            teleportingPlayers.remove(uuid);
            return;
        }
        if (index >= batches.size()) {
            teleportingPlayers.remove(uuid);
            sendMsg(player, "rtp-unsafe");
            return;
        }

        Map.Entry<Long, List<int[]>> batch = batches.get(index);
        int cx = (int) (batch.getKey() >> 32);
        int cz = (int) (long) batch.getKey();
        List<int[]> coords = batch.getValue();

        Runnable inspectInRegion = () -> {
            if (!isEnabled() || !player.isOnline()) {
                teleportingPlayers.remove(uuid);
                return;
            }
            int centerY = (int) center.getY();
            int startY = Math.min(world.getMaxHeight() - 3, centerY + 3);
            int minY = Math.max(world.getMinHeight() + 1, centerY - 3);

            Location foundLoc = null;
            for (int[] xz : coords) {
                int bx = xz[0];
                int bz = xz[1];
                for (int y = startY; y >= minY; y--) {
                    Block ground = world.getBlockAt(bx, y, bz);
                    if (ground.getType().isSolid() && !isUnsafeGround(ground.getType())) {
                        if (is2x2x2AreaClear(ground.getRelative(0, 1, 0))) {
                            foundLoc = ground.getLocation().add(0.5, 1.1, 0.5);
                            break;
                        }
                    }
                }
                if (foundLoc != null) break;
            }

            if (foundLoc != null) {
                performTeleport(player, foundLoc);
            } else {
                scanChunkBatch(player, world, center, batches, index + 1);
            }
        };

        if (world.isChunkLoaded(cx, cz)) {
            Bukkit.getRegionScheduler().execute(this, world, cx, cz, inspectInRegion);
        } else {
            world.getChunkAtAsync(cx, cz).whenComplete((chunk, err) -> {
                if (!isEnabled() || !player.isOnline()) {
                    teleportingPlayers.remove(uuid);
                    return;
                }
                if (err != null || chunk == null) {
                    scanChunkBatch(player, world, center, batches, index + 1);
                    return;
                }
                Bukkit.getRegionScheduler().execute(this, world, cx, cz, inspectInRegion);
            });
        }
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
        UUID uuid = player.getUniqueId();
        if (world == null) {
            teleportingPlayers.remove(uuid);
            return;
        }

        // 目标点所在区块已经加载完毕，不再阻塞等待周围 3x3 全部 9 个区块加载完成；
        // 直接切玩家实体线程执行 teleportAsync，后台顺带预热邻近区块。
        int cx = target.getBlockX() >> 4;
        int cz = target.getBlockZ() >> 4;
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                if (x == 0 && z == 0) continue;
                if (!world.isChunkLoaded(cx + x, cz + z)) {
                    world.getChunkAtAsync(cx + x, cz + z);
                }
            }
        }

        var task = player.getScheduler().run(this, t -> {
            if (!player.isOnline()) {
                teleportingPlayers.remove(uuid);
                return;
            }
            invinciblePlayers.add(uuid);
            player.teleportAsync(target).whenComplete((success, err) -> {
                teleportingPlayers.remove(uuid);
                if (err == null && Boolean.TRUE.equals(success)) {
                    giveInvincibility(player);
                } else {
                    invinciblePlayers.remove(uuid);
                }
            });
        }, () -> teleportingPlayers.remove(uuid));
        if (task == null) {
            teleportingPlayers.remove(uuid);
        }
    }

    private void giveInvincibility(Player player) {
        UUID uuid = player.getUniqueId();
        invinciblePlayers.add(uuid);
        sendMsg(player, "rtp-success");
        Bukkit.getAsyncScheduler().runDelayed(this, task -> invinciblePlayers.remove(uuid), 5L, TimeUnit.SECONDS);
    }

    private Location generateRandomXZ(Location center, int minRadius, int maxRadius) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        double distance = minRadius + (maxRadius - minRadius) * rnd.nextDouble();
        double angle = rnd.nextDouble() * 2 * Math.PI;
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
                    return StringUtil.copyPartialMatches(args[1], new ArrayList<>(waypoints.keySet()), new ArrayList<>());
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
