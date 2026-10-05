package com.tombs.smp;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class TombsSMP extends JavaPlugin implements Listener {
    private NamespacedKey bookKey, modelKey, firstBookKey, tombKey, godAppleKey, godAppleModelKey;
    private final Map<UUID, Map<String, Long>> cooldowns = new HashMap<>();
    private final Set<UUID> bloodBank = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Double> savedMaxHealth = new HashMap<>();
    private final Map<UUID, Integer> emberHeat = new HashMap<>();
    private final Map<UUID, Long> momentumUntil = new HashMap<>();
    private final Map<UUID, UUID> bloodTargets = new HashMap<>();
    private final Map<UUID, Long> bloodUntil = new HashMap<>();
    private final Map<UUID, Long> bloodHungerTick = new HashMap<>();
    private final Map<UUID, Long> soulSensePing = new HashMap<>();
    private final Map<UUID, ItemStack> soulBoundBooks = new HashMap<>();
    private final Set<Block> temporaryVoidBlocks = ConcurrentHashMap.newKeySet();
    private final Set<UUID> eventRunning = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> cd = new HashMap<>();
    private Location eventCenter;
    private Location eventWorldSpawn;

    private static final List<String> BOOKS = List.of("blood","gale","void","snow","ember","soul","nature");

    @Override public void onEnable() {
        bookKey = new NamespacedKey(this,"book"); modelKey = new NamespacedKey(this,"model"); godAppleKey = new NamespacedKey(this,"apple_of_god"); godAppleModelKey = new NamespacedKey(this,"apple_of_god_model");
        firstBookKey = new NamespacedKey(this,"received_random_book"); tombKey = new NamespacedKey(this,"tomb_generated");
        saveDefaultConfig(); loadCooldowns(); loadCenter();
        Bukkit.getPluginManager().registerEvents(this,this); registerGodAppleRecipe(); startTickTask();
        getLogger().info("Tombs SMP enabled.");
    }

    @Override public void onDisable() {
        for(UUID id:new HashSet<>(bloodBank)) restoreBloodBank(Bukkit.getPlayer(id));
    }

    private void loadCooldowns(){
        cd.clear();
        for(String k:List.of("blood_chain","blood_bank","gale_windstep","gale_momentum","void_pocket","void_consume","snow_daggers","snow_whiteout","ember_ignite","ember_overheat","soul_beam","soul_silence","nature_thornfangs","nature_garden")) cd.put(k,getConfig().getInt("cooldowns."+k,10));
    }

    private void loadCenter(){
        if(!getConfig().isConfigurationSection("event-center")) return;
        String world=getConfig().getString("event-center.world");
        World w=world==null?null:Bukkit.getWorld(world); if(w==null)return;
        eventCenter=new Location(w,getConfig().getDouble("event-center.x"),getConfig().getDouble("event-center.y"),getConfig().getDouble("event-center.z"), (float)getConfig().getDouble("event-center.yaw"),0);
    }

    private void startTickTask(){
        new BukkitRunnable(){ @Override public void run(){
            long now=System.currentTimeMillis();
            for(Player p:Bukkit.getOnlinePlayers()){
                if(isHoldingBook(p,"soul")) soulSense(p,now);
                tickBloodChain(p,now); tickMomentum(p,now);
                updateCooldownBar(p,now);
            }
        }}.runTaskTimer(this,5L,5L);
    }

    @EventHandler public void onJoin(PlayerJoinEvent e){
        Player p=e.getPlayer();
        new BukkitRunnable(){@Override public void run(){
            if(!p.isOnline())return;
            if(!hasAnyBook(p) && !p.getPersistentDataContainer().has(firstBookKey,PersistentDataType.BYTE)){
                String book=BOOKS.get(new Random().nextInt(BOOKS.size()));
                p.getInventory().addItem(createBook(book));
                p.getPersistentDataContainer().set(firstBookKey,PersistentDataType.BYTE,(byte)1);
                p.sendTitle("§6§lYOUR TOMB HAS CHOSEN","§fYou received §r"+color(book)+pretty(book),10,60,15);
                p.playSound(p.getLocation(),Sound.BLOCK_ENCHANTMENT_TABLE_USE,1f,.7f);
            }
        }}.runTaskLater(this,20L);
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void onInteract(PlayerInteractEvent e){
        if(e.getHand()!=EquipmentSlot.HAND || !e.getAction().isRightClick())return;
        Player p=e.getPlayer();
        ItemStack held=p.getInventory().getItemInMainHand();
        if(isGodApple(held)){ e.setCancelled(true); useGodApple(p); return; }
        String book=getBook(held);
        if(book==null)return; e.setCancelled(true); useAbility(p,book,p.isSneaking());
    }

    @EventHandler public void onHeld(PlayerItemHeldEvent e){
        String book=getBook(e.getPlayer().getInventory().getItem(e.getNewSlot()));
        if(book!=null)e.getPlayer().sendActionBar("§8[§6Tombs§8] §f"+pretty(book)+" §7• §fRight Click §8/ §fSneak + Right Click");
    }

    @EventHandler public void onInventoryClick(InventoryClickEvent e){
        if(e.getView().getTitle().equals("§8Tombs §7• §fYour Book")) e.setCancelled(true);
    }

    @EventHandler public void onDeath(PlayerDeathEvent e){
        Player p=e.getEntity();
        // Tomb Books are soul-bound: they survive death and never appear as drops.
        ItemStack book=findBook(p);
        if(book!=null) soulBoundBooks.put(p.getUniqueId(),book.clone());
        e.getDrops().removeIf(this::isAnyTombsBook);
        emberHeat.remove(p.getUniqueId()); bloodTargets.remove(p.getUniqueId());
    }

    @EventHandler public void onRespawn(PlayerRespawnEvent e){
        UUID id=e.getPlayer().getUniqueId();
        ItemStack book=soulBoundBooks.remove(id);
        if(book==null)return;
        new BukkitRunnable(){@Override public void run(){
            Player p=e.getPlayer(); if(p.isOnline()) p.getInventory().addItem(book);
        }}.runTaskLater(this,1L);
    }

    @EventHandler(ignoreCancelled=true) public void onVoidBreak(BlockBreakEvent e){ if(temporaryVoidBlocks.contains(e.getBlock())) e.setCancelled(true); }

    private void useAbility(Player p,String book,boolean second){
        switch(book){
            case "blood" -> {if(second)bloodBank(p);else bloodChain(p);}
            case "gale" -> {if(second)galeMomentum(p);else galeWindstep(p);}
            case "void" -> {if(second)voidConsume(p);else voidPocket(p);}
            case "snow" -> {if(second)snowWhiteout(p);else frostDaggers(p);}
            case "ember" -> {if(second)emberOverheat(p);else emberIgnite(p);}
            case "soul" -> {if(second)soulSilence(p);else soulBeam(p);}
            case "nature" -> {if(second)natureGarden(p);else natureThornfangs(p);}
        }
    }

    // BLOOD
    private void bloodChain(Player p){
        if(!ready(p,"blood_chain"))return; Player t=targetPlayer(p,12);
        if(t==null){fail(p,"Look at a player within 12 blocks.");return;}
        bloodTargets.put(p.getUniqueId(),t.getUniqueId()); bloodUntil.put(p.getUniqueId(),System.currentTimeMillis()+10000); useCd(p,"blood_chain");
        p.sendActionBar("§c§lBLOOD CHAIN §7→ §f"+t.getName()); p.playSound(p.getLocation(),Sound.BLOCK_CHAIN_PLACE,1f,.55f);
    }
    private void tickBloodChain(Player p,long now){
        UUID tid=bloodTargets.get(p.getUniqueId()); if(tid==null)return; Player t=Bukkit.getPlayer(tid);
        if(t==null||!t.isOnline()||!t.getWorld().equals(p.getWorld())||now>bloodUntil.getOrDefault(p.getUniqueId(),0L)){bloodTargets.remove(p.getUniqueId());bloodUntil.remove(p.getUniqueId());bloodHungerTick.remove(p.getUniqueId());return;}
        Vector delta=t.getLocation().toVector().subtract(p.getLocation().toVector()); double dist=delta.length();
        if(dist>4){t.setVelocity(t.getVelocity().multiply(.65).subtract(delta.normalize().multiply(Math.min(.42,(dist-4)*.18))));}
        long next=bloodHungerTick.getOrDefault(p.getUniqueId(),0L); if(now>=next){t.setFoodLevel(Math.max(0,t.getFoodLevel()-1));bloodHungerTick.put(p.getUniqueId(),now+500);}
        Location a=p.getEyeLocation(),b=t.getEyeLocation();Vector line=b.toVector().subtract(a.toVector());double len=line.length();if(len>.1){Vector step=line.normalize().multiply(.3);Location x=a.clone();for(double d=0;d<len;d+=.3){p.getWorld().spawnParticle(Particle.DUST,x,1,new Particle.DustOptions(Color.RED,1.2f));x.add(step);}}
    }
    private void bloodBank(Player p){
        if(!ready(p,"blood_bank")||bloodBank.contains(p.getUniqueId()))return; AttributeInstance a=p.getAttribute(Attribute.MAX_HEALTH);if(a==null)return;
        savedMaxHealth.put(p.getUniqueId(),a.getBaseValue());a.setBaseValue(10);if(p.getHealth()>10)p.setHealth(10);bloodBank.add(p.getUniqueId());
        p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH,100,2,false,false,true));useCd(p,"blood_bank");
        p.getWorld().spawnParticle(Particle.DUST,p.getLocation().add(0,1,0),40,.5,.7,.5,new Particle.DustOptions(Color.RED,1.5f));
        new BukkitRunnable(){@Override public void run(){restoreBloodBank(p);}}.runTaskLater(this,100L);
    }
    private void restoreBloodBank(Player p){if(p==null||!bloodBank.remove(p.getUniqueId()))return;AttributeInstance a=p.getAttribute(Attribute.MAX_HEALTH);Double old=savedMaxHealth.remove(p.getUniqueId());if(a!=null&&old!=null){a.setBaseValue(old);p.setHealth(Math.min(p.getHealth(),a.getValue()));}p.removePotionEffect(PotionEffectType.STRENGTH);}

    // GALE
    private void galeWindstep(Player p){if(!ready(p,"gale_windstep"))return;Vector v=p.getLocation().getDirection().normalize();double dash=p.isSprinting()?1.65:.9;p.setVelocity(v.multiply(dash).setY(Math.max(.3,v.getY()*dash+.25)));p.getWorld().spawnParticle(Particle.CLOUD,p.getLocation(),30,.5,.25,.5,.12);p.playSound(p.getLocation(),Sound.ENTITY_PHANTOM_FLAP,.8f,1.5f);useCd(p,"gale_windstep");}
    private void galeMomentum(Player p){if(!ready(p,"gale_momentum"))return;momentumUntil.put(p.getUniqueId(),System.currentTimeMillis()+8000);useCd(p,"gale_momentum");p.sendActionBar("§b§lMOMENTUM §7Keep moving.");}
    private void tickMomentum(Player p,long now){Long u=momentumUntil.get(p.getUniqueId());if(u==null)return;if(now>u){momentumUntil.remove(p.getUniqueId());p.setWalkSpeed(.2f);return;}p.setWalkSpeed(p.getVelocity().lengthSquared()>.02&&!p.isSneaking()? .32f : .2f);}

    // VOID
    private void voidPocket(Player p){if(!ready(p,"void_pocket"))return;Block b=p.getTargetBlockExact(12);if(b==null||b.getType().isAir()||b.getType()==Material.BEDROCK||b.getType()==Material.END_PORTAL_FRAME){fail(p,"No valid block in sight.");return;}Material old=b.getType();b.setType(Material.AIR);temporaryVoidBlocks.add(b);useCd(p,"void_pocket");p.getWorld().spawnParticle(Particle.SQUID_INK,b.getLocation().add(.5,.5,.5),30,.3,.3,.3,.04);new BukkitRunnable(){@Override public void run(){if(b.getType().isAir())b.setType(old);temporaryVoidBlocks.remove(b);}}.runTaskLater(this,120L);}
    private void voidConsume(Player p){if(!ready(p,"void_consume"))return;Player t=targetPlayer(p,10);if(t==null){fail(p,"Look at a player within 10 blocks.");return;}for(PotionEffect x:new ArrayList<>(t.getActivePotionEffects()))t.removePotionEffect(x.getType());t.sendActionBar("§5§lVOID §7Your effects were consumed.");p.getWorld().spawnParticle(Particle.SQUID_INK,t.getLocation().add(0,1,0),45,.5,.8,.5,.04);useCd(p,"void_consume");}

    // SNOW
    private void frostDaggers(Player p){if(!ready(p,"snow_daggers"))return;Vector d=p.getLocation().getDirection().normalize();useCd(p,"snow_daggers");throwDagger(p,d);throwDagger(p,rotateY(d,.22));throwDagger(p,rotateY(d,-.22));}
    private Vector rotateY(Vector v,double a){return new Vector(v.getX()*Math.cos(a)-v.getZ()*Math.sin(a),v.getY(),v.getX()*Math.sin(a)+v.getZ()*Math.cos(a)).normalize();}
    private void throwDagger(Player p,Vector dir){new BukkitRunnable(){Location l=p.getEyeLocation().clone();int ticks=0;@Override public void run(){if(!p.isOnline()||ticks++>22){cancel();return;}l.add(dir.clone().multiply(.55));p.getWorld().spawnParticle(Particle.SNOWFLAKE,l,5,.05,.05,.05,.01);for(Entity e:l.getWorld().getNearbyEntities(l,.5,.5,.5))if(e instanceof Player t&&!t.equals(p)){safeDamage(p,t,2);t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS,35,1,false,false,true));p.getWorld().spawnParticle(Particle.ITEM_SNOWBALL,l,15,.2,.2,.2,.05);cancel();return;}if(!l.getBlock().isPassable())cancel();}}.runTaskTimer(this,0,1);}
    private void snowWhiteout(Player p){if(!ready(p,"snow_whiteout"))return;useCd(p,"snow_whiteout");new BukkitRunnable(){int ticks=0;@Override public void run(){if(!p.isOnline()||ticks++>=160){cancel();return;}for(Player t:p.getWorld().getPlayers())if(!t.equals(p)&&t.getLocation().distanceSquared(p.getLocation())<64)t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS,12,1,false,false,true));p.getWorld().spawnParticle(Particle.SNOWFLAKE,p.getLocation().add(0,1,0),45,4,1.5,4,.03);}}.runTaskTimer(this,0,1);}

    // EMBER
    private void emberIgnite(Player p){if(!ready(p,"ember_ignite"))return;Player t=targetPlayer(p,8);if(t==null){fail(p,"Look at a player within 8 blocks.");return;}int s=Math.min(5,emberHeat.getOrDefault(t.getUniqueId(),0)+1);emberHeat.put(t.getUniqueId(),s);t.setFireTicks(Math.min(60,t.getFireTicks()+10));p.getWorld().spawnParticle(Particle.FLAME,t.getLocation().add(0,1,0),12,.2,.5,.2,.03);if(s>=5){safeDamage(p,t,1.0);emberHeat.remove(t.getUniqueId());p.getWorld().spawnParticle(Particle.FLAME,t.getLocation(),35,.5,.5,.5,.05);}p.sendActionBar("§6§lHEAT §7"+s+"/5");useCd(p,"ember_ignite");}
    private void emberOverheat(Player p){if(!ready(p,"ember_overheat"))return;int heat=emberHeat.getOrDefault(p.getUniqueId(),0);if(heat<=0){fail(p,"You have no Heat to consume.");return;}emberHeat.remove(p.getUniqueId());double damage=Math.min(4,1.2+heat*.5);for(Entity e:p.getNearbyEntities(3.5,2.5,3.5))if(e instanceof Player t&&!t.equals(p))safeDamage(p,t,damage);p.getWorld().spawnParticle(Particle.FLAME,p.getLocation().add(0,1,0),60,1,1,1,.08);p.playSound(p.getLocation(),Sound.ENTITY_BLAZE_SHOOT,1,.7f);useCd(p,"ember_overheat");}

    // SOUL
    private void soulSense(Player p,long now){if(now<soulSensePing.getOrDefault(p.getUniqueId(),0L))return;Player nearest=null;double best=144;for(Player o:Bukkit.getOnlinePlayers()){if(o.equals(p)||!o.getWorld().equals(p.getWorld())||o.isSneaking())continue;double d=o.getLocation().distanceSquared(p.getLocation());if(d<=best){nearest=o;best=d;}}if(nearest!=null){Vector dir=nearest.getLocation().toVector().subtract(p.getLocation().toVector()).normalize();p.spawnParticle(Particle.SCULK_SOUL,p.getEyeLocation().add(dir.multiply(1.4)),4,.05,.05,.05,.01);p.playSound(p.getLocation(),Sound.BLOCK_SCULK_SENSOR_CLICKING,.3f,.55f);soulSensePing.put(p.getUniqueId(),now+900);}}
    private void soulBeam(Player p){if(!ready(p,"soul_beam"))return;useCd(p,"soul_beam");Location start=p.getEyeLocation();Vector dir=start.getDirection().normalize();for(int i=1;i<=16;i++){Location x=start.clone().add(dir.clone().multiply(i*.5));p.getWorld().spawnParticle(Particle.SCULK_SOUL,x,3,.03,.03,.03,.01);p.getWorld().spawnParticle(Particle.END_ROD,x,1,0,0,0,0);for(Entity e:x.getWorld().getNearbyEntities(x,.42,.42,.42))if(e instanceof Player t&&!t.equals(p)){safeDamage(p,t,3);t.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS,30,0,false,false,true));p.getWorld().spawnParticle(Particle.SCULK_CHARGE_POP,x,12,.2,.2,.2,.03);return;}if(!x.getBlock().isPassable())return;}p.playSound(p.getLocation(),Sound.BLOCK_SCULK_SHRIEKER_SHRIEK,.45f,1.5f);}
    private void soulSilence(Player p){if(!ready(p,"soul_silence"))return;useCd(p,"soul_silence");new BukkitRunnable(){int ticks=0;@Override public void run(){if(!p.isOnline()||ticks++>=120){cancel();return;}for(Player t:p.getWorld().getPlayers())if(!t.equals(p)&&t.getLocation().distanceSquared(p.getLocation())<=64)t.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS,15,0,false,false,true));p.getWorld().spawnParticle(Particle.SCULK_SOUL,p.getLocation().add(0,1,0),18,3,.8,3,.02);}}.runTaskTimer(this,0,1);}

    // NATURE
    private void natureThornfangs(Player p){if(!ready(p,"nature_thornfangs"))return;Player t=targetPlayer(p,12);if(t==null){fail(p,"Look at a player within 12 blocks.");return;}useCd(p,"nature_thornfangs");for(int i=0;i<3;i++){final int n=i;new BukkitRunnable(){@Override public void run(){if(!p.isOnline()||!t.isOnline())return;Vector d=t.getEyeLocation().toVector().subtract(p.getEyeLocation().toVector()).normalize();Location x=p.getEyeLocation().clone();for(int j=0;j<12;j++){x.add(d.clone().multiply(.5));p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER,x,1,.05,.05,.05,.01);}safeDamage(p,t,1.5);}}.runTaskLater(this,i*5L);}}
    private void natureGarden(Player p){if(!ready(p,"nature_garden"))return;useCd(p,"nature_garden");Location c=p.getLocation().clone();new BukkitRunnable(){int ticks=0;@Override public void run(){if(!p.isOnline()||ticks++>=200){cancel();return;}if(ticks%5==0){for(int i=0;i<10;i++){double a=Math.random()*Math.PI*2,r=1+Math.random()*5;Location x=c.clone().add(Math.cos(a)*r,0,Math.sin(a)*r);p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER,x.add(0,.6,0),5,.1,.2,.1,.02);p.getWorld().spawnParticle(Particle.FALLING_SPORE_BLOSSOM,x,3,.1,.2,.1,.01);}for(Entity e:p.getNearbyEntities(5,2.5,5))if(e instanceof Player t&&!t.equals(p)){t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS,15,1,false,false,true));if(Math.random()<.25)safeDamage(p,t,.75);}}}}.runTaskTimer(this,0,1);}

    // TOMB GENERATION / BOSS
    private void generateTomb(Location center){
        World w=center.getWorld(); if(w==null)return; int cx=center.getBlockX(),cy=center.getBlockY(),cz=center.getBlockZ();
        for(int x=-5;x<=5;x++)for(int y=0;y<=4;y++)for(int z=-5;z<=5;z++){Block b=w.getBlockAt(cx+x,cy+y,cz+z);if(Math.abs(x)==5||Math.abs(z)==5||y==0||y==4)b.setType(y==4?Material.DEEPSLATE_TILES:Material.POLISHED_DEEPSLATE);else b.setType(Material.AIR);}
        w.getBlockAt(cx,cy+1,cz).setType(Material.CHEST); Chest c=(Chest)w.getBlockAt(cx,cy+1,cz).getState();
        String book=BOOKS.get(new Random().nextInt(BOOKS.size()));c.getInventory().addItem(createBook(book));c.getInventory().addItem(new ItemStack(Material.GOLD_INGOT,8));
        Zombie boss=(Zombie)w.spawnEntity(new Location(w,cx+.5,cy+1,cz+.5),EntityType.ZOMBIE);boss.setCustomName("§5§lTomb Guardian");boss.setCustomNameVisible(true);boss.getEquipment().setItemInMainHand(new ItemStack(Material.NETHERITE_SWORD));boss.getEquipment().setHelmet(new ItemStack(Material.NETHERITE_HELMET));boss.getPersistentDataContainer().set(tombKey,PersistentDataType.BYTE,(byte)1);
        w.spawnParticle(Particle.SOUL_FIRE_FLAME,new Location(w,cx+.5,cy+1,cz+.5),40,2,1,2,.03);
    }

    // EVENT
    private void startRerollEvent(CommandSender sender){
        if(eventCenter==null){sender.sendMessage("§cSet the event center first: /tombs setcenter");return;}
        if(!eventRunning.add(UUID.randomUUID()))return;
        List<Player> players=new ArrayList<>(Bukkit.getOnlinePlayers());
        for(Player p:players){p.closeInventory();p.teleport(eventCenter);}
        Bukkit.broadcastMessage("§5§lTOMBS EVENT");Bukkit.broadcastMessage("§7The tombs are being rewritten...");
        new BukkitRunnable(){int sec=5;@Override public void run(){
            if(sec<=0){cancel();performReroll(players);eventRunning.clear();return;}
            String msg="§5§l"+sec;for(Player p:players){p.sendTitle(msg,"§8The tombs are shifting",0,25,5);p.playSound(p.getLocation(),Sound.BLOCK_SCULK_SENSOR_CLICKING,1,.5f);}
            sec--;
        }}.runTaskTimer(this,0,20);
    }
    private void performReroll(List<Player> players){
        for(Player p:players){
            for(ItemStack item:new ArrayList<>(p.getInventory().getContents())) if(isAnyTombsBook(item))p.getInventory().removeItem(item);
            String book=BOOKS.get(new Random().nextInt(BOOKS.size()));p.getInventory().addItem(createBook(book));
            flash(p); p.sendTitle("§f§lTOMBS REROLLED","§7You have been chosen again",5,40,10);
            randomTeleport(p,eventCenter,350,650);
        }
        Bukkit.broadcastMessage("§6§lTHE TOMBS HAVE CHOSEN AGAIN.");
    }
    private void flash(Player p){p.getWorld().spawnParticle(Particle.FLASH,p.getLocation().add(0,1,0),1);p.playSound(p.getLocation(),Sound.ENTITY_GENERIC_EXPLODE,1,1.8f);}
    private void randomTeleport(Player p,Location center,int min,int max){World w=center.getWorld();Random r=new Random();for(int i=0;i<20;i++){double a=r.nextDouble()*Math.PI*2,d=min+r.nextDouble()*(max-min);int x=(int)Math.round(center.getX()+Math.cos(a)*d),z=(int)Math.round(center.getZ()+Math.sin(a)*d);int y=w.getHighestBlockYAt(x,z)+1;Location l=new Location(w,x+.5,y,z+.5);if(w.getBlockAt(x,y,z).isPassable()){p.teleport(l);return;}}p.teleport(center.clone().add(10,1,10));}

    // GUI / commands
    private void openBookGui(Player p){Inventory inv=Bukkit.createInventory(null,27,"§8Tombs §7• §fYour Book");String book=getBook(findBook(p));if(book==null){p.sendMessage("§cYou don't have a Tomb book.");return;}inv.setItem(13,createBook(book));inv.setItem(11,guiItem(Material.ENCHANTED_BOOK,"§fAB1 §7• §r"+abilityName(book,1)));inv.setItem(15,guiItem(Material.NETHER_STAR,"§fAB2 §7• §r"+abilityName(book,2)));inv.setItem(22,guiItem(Material.SCULK_SENSOR,"§8Passive §7• §r"+(book.equals("soul")?"Soul Sense":"None")));p.openInventory(inv);}
    private ItemStack guiItem(Material m,String name){ItemStack i=new ItemStack(m);ItemMeta im=i.getItemMeta();im.setDisplayName(name);i.setItemMeta(im);return i;}
    private String abilityName(String b,int n){return switch(b){case "blood"->n==1?"Blood Chain":"Blood Bank";case "gale"->n==1?"Windstep":"Momentum";case "void"->n==1?"Void Pocket":"Consume";case "snow"->n==1?"Frost Daggers":"Whiteout";case "ember"->n==1?"Ignite":"Overheat";case "soul"->n==1?"Soul Beam":"Soul Silence";case "nature"->n==1?"Thornfangs":"Garden of Wrath";default->"";};}

    @Override public boolean onCommand(CommandSender s,Command cmd,String label,String[] a){
        if(!cmd.getName().equalsIgnoreCase("tombs"))return false;
        if(a.length==0){s.sendMessage("§6/tombs give <book> [player] §7| §6/tombs book §7| §6/tombs setcenter §7| §6/tombs event start §7| §6/tombs tomb");return true;}
        switch(a[0].toLowerCase(Locale.US)){
            case "reload" -> {reloadConfig();loadCooldowns();loadCenter();s.sendMessage("§aTombs reloaded.");}
            case "info" -> s.sendMessage("§6Tombs SMP §7• Blood Gale Void Snow Ember Soul Nature");
            case "book" -> {if(s instanceof Player p)openBookGui(p);}
            case "setcenter" -> {if(!(s instanceof Player p))return true;eventCenter=p.getLocation();getConfig().set("event-center.world",p.getWorld().getName());getConfig().set("event-center.x",p.getLocation().getX());getConfig().set("event-center.y",p.getLocation().getY());getConfig().set("event-center.z",p.getLocation().getZ());getConfig().set("event-center.yaw",(double)p.getLocation().getYaw());saveConfig();s.sendMessage("§aTombs Event Center saved here.");}
            case "event" -> {if(a.length>=2&&a[1].equalsIgnoreCase("start"))startRerollEvent(s);else s.sendMessage("§c/tombs event start");}
            case "tomb" -> {if(!(s instanceof Player p))return true;generateTomb(p.getLocation());s.sendMessage("§aTomb generated.");}
            case "give" -> {if(a.length<2){s.sendMessage("§c/tombs give <book> [player]");return true;}String b=a[1].toLowerCase(Locale.US);if(!BOOKS.contains(b)){s.sendMessage("§cUnknown book.");return true;}Player t=a.length>=3?Bukkit.getPlayerExact(a[2]):(s instanceof Player p?p:null);if(t==null){s.sendMessage("§cPlayer not found.");return true;}t.getInventory().addItem(createBook(b));s.sendMessage("§aGave §f"+pretty(b)+" §abook to §f"+t.getName());}
        }
        return true;
    }

    private void registerGodAppleRecipe(){
        ShapelessRecipe r=new ShapelessRecipe(new NamespacedKey(this,"apple_of_god_recipe"),createGodApple());
        r.addIngredient(Material.NETHER_STAR);
        r.addIngredient(Material.ENCHANTED_GOLDEN_APPLE);
        Bukkit.addRecipe(r);
    }

    private ItemStack createGodApple(){
        ItemStack i=new ItemStack(Material.ENCHANTED_GOLDEN_APPLE);
        ItemMeta m=i.getItemMeta();
        m.setDisplayName("§d§lApple of God");
        m.setLore(List.of("§7A forbidden fruit touched by the tombs.","","§dRight-click §7to reroll your Tomb Book.","§8One use."));
        m.setCustomModelData(201);
        m.getPersistentDataContainer().set(godAppleKey,PersistentDataType.BYTE,(byte)1);
        m.getPersistentDataContainer().set(godAppleModelKey,PersistentDataType.INTEGER,201);
        i.setItemMeta(m);
        return i;
    }

    private boolean isGodApple(ItemStack i){
        if(i==null||i.getType()!=Material.ENCHANTED_GOLDEN_APPLE||!i.hasItemMeta())return false;
        return i.getItemMeta().getPersistentDataContainer().has(godAppleKey,PersistentDataType.BYTE);
    }

    private void useGodApple(Player p){
        ItemStack held=p.getInventory().getItemInMainHand();
        if(!isGodApple(held))return;
        ItemStack old=findBook(p);
        if(old==null){fail(p,"You need a Tomb Book to reroll.");return;}
        String oldBook=getBook(old);
        String next=oldBook;
        Random r=new Random();
        while(BOOKS.size()>1 && next.equals(oldBook)) next=BOOKS.get(r.nextInt(BOOKS.size()));

        // Remove the soul-bound old book and consume exactly one Apple of God.
        p.getInventory().removeItem(old);
        int slot=p.getInventory().getHeldItemSlot();
        if(held.getAmount()>1){ held.setAmount(held.getAmount()-1); p.getInventory().setItem(slot,held); }
        else p.getInventory().setItem(slot,new ItemStack(Material.AIR));
        p.getInventory().addItem(createBook(next));

        p.sendTitle("§d§lDIVINE REROLL","§7"+pretty(oldBook)+" §8→ §r"+color(next)+pretty(next),5,45,10);
        p.sendMessage("§d§lApple of God §7rerolled your Tomb Book.");
        p.playSound(p.getLocation(),Sound.BLOCK_RESPAWN_ANCHOR_CHARGE,1f,.7f);
        p.getWorld().spawnParticle(Particle.FLASH,p.getLocation().add(0,1,0),1);
        p.getWorld().spawnParticle(Particle.END_ROD,p.getLocation().add(0,1,0),60,.7,.9,.7,.08);
    }

    // UTIL
    private boolean ready(Player p,String ability){long until=cooldowns.computeIfAbsent(p.getUniqueId(),k->new HashMap<>()).getOrDefault(ability,0L);long now=System.currentTimeMillis();if(now<until){p.sendActionBar("§7Cooldown §f"+String.format(Locale.US,"%.1f",(until-now)/1000.0)+"s");return false;}return true;}
    private void useCd(Player p,String ability){cooldowns.computeIfAbsent(p.getUniqueId(),k->new HashMap<>()).put(ability,System.currentTimeMillis()+cd.getOrDefault(ability,10)*1000L);}
    private void updateCooldownBar(Player p,long now){String b=getBook(p.getInventory().getItemInMainHand());if(b==null)return;String a1=b+"_"+abilityKey(b,1),a2=b+"_"+abilityKey(b,2);long x=cooldowns.getOrDefault(p.getUniqueId(),Map.of()).getOrDefault(a1,0L);long y=cooldowns.getOrDefault(p.getUniqueId(),Map.of()).getOrDefault(a2,0L);if(x>now||y>now){p.sendActionBar("§f"+pretty(b)+" §8• §7AB1 §f"+cooldownText(x,now)+" §8| §7AB2 §f"+cooldownText(y,now));}}
    private String abilityKey(String b,int n){return switch(b){case "blood"->n==1?"chain":"bank";case "gale"->n==1?"windstep":"momentum";case "void"->n==1?"pocket":"consume";case "snow"->n==1?"daggers":"whiteout";case "ember"->n==1?"ignite":"overheat";case "soul"->n==1?"beam":"silence";case "nature"->n==1?"thornfangs":"garden";default->"";};}
    private String cooldownText(long x,long now){return x<=now?"READY":String.format(Locale.US,"%.1fs",(x-now)/1000.0);}
    private void fail(Player p,String m){p.sendActionBar("§c"+m);p.playSound(p.getLocation(),Sound.BLOCK_NOTE_BLOCK_BASS,.35f,.6f);}
    private boolean isHoldingBook(Player p,String b){return b.equals(getBook(p.getInventory().getItemInMainHand()));}
    private boolean isAnyTombsBook(ItemStack i){return getBook(i)!=null;}
    private boolean hasAnyBook(Player p){for(ItemStack i:p.getInventory().getContents())if(isAnyTombsBook(i))return true;return false;}
    private ItemStack findBook(Player p){for(ItemStack i:p.getInventory().getContents())if(isAnyTombsBook(i))return i;return null;}
    private String getBook(ItemStack i){if(i==null||i.getType()!=Material.ENCHANTED_BOOK||!i.hasItemMeta())return null;return i.getItemMeta().getPersistentDataContainer().get(bookKey,PersistentDataType.STRING);}
    private int model(String b){return switch(b){case "blood"->101;case "gale"->102;case "void"->103;case "snow"->104;case "ember"->105;case "soul"->106;case "nature"->107;default->100;};}
    private String color(String b){return switch(b){case "blood"->"§c";case "gale"->"§b";case "void"->"§5";case "snow"->"§f";case "ember"->"§6";case "soul"->"§3";case "nature"->"§a";default->"§f";};}
    private String pretty(String b){return b.substring(0,1).toUpperCase(Locale.US)+b.substring(1);}
    public ItemStack createBook(String b){ItemStack i=new ItemStack(Material.ENCHANTED_BOOK);ItemMeta m=i.getItemMeta();m.setDisplayName(color(b)+"§l"+pretty(b)+" §8Tomb Book");m.setLore(List.of("§8Ancient power bound to you.","",color(b)+"AB1 §7"+abilityName(b,1),color(b)+"AB2 §7"+abilityName(b,2),b.equals("soul")?"§3Passive §7Soul Sense":""));m.setCustomModelData(model(b));m.getPersistentDataContainer().set(bookKey,PersistentDataType.STRING,b);m.getPersistentDataContainer().set(modelKey,PersistentDataType.INTEGER,model(b));i.setItemMeta(m);return i;}
    private Player targetPlayer(Player p,double r){RayTraceResult hit=p.getWorld().rayTraceEntities(p.getEyeLocation(),p.getEyeLocation().getDirection(),r,.45,e->e instanceof Player&&e!=p);return hit!=null&&hit.getHitEntity() instanceof Player t?t:null;}
    private void safeDamage(Player src,LivingEntity target,double raw){if(target instanceof Player p&&p.equals(src))return;target.damage(Math.min(raw,4.0),src);}
}
