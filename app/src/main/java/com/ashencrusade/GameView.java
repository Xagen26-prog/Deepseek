package com.ashencrusade;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.view.*;
import org.json.*;
import java.util.*;

public class GameView extends SurfaceView implements Runnable {

    static final int C_WARRIOR=0, C_MAGE=1, C_HUNTER=2, C_NECRO=3;
    static final int SLOT_WEAPON=0, SLOT_HELM=1, SLOT_CHEST=2, SLOT_BOOTS=3, SLOT_RING=4, SLOT_AMULET=5;
    static final int R_COMMON=0, R_MAGIC=1, R_RARE=2, R_LEGEND=3;
    static final int SCENE_MENU=0, SCENE_CLASS=1, SCENE_SPEC=2, SCENE_CITY=3, SCENE_DUNGEON=4,
                     SCENE_INV=5, SCENE_TALENTS=6, SCENE_SMITH=7, SCENE_JEWELER=8, SCENE_TAVERN=9, SCENE_DEAD=10;
    static final float WORLD_W=2400, WORLD_H=2400;

    Thread thread; volatile boolean running; SurfaceHolder holder;
    Context ctx; SharedPreferences prefs;
    int scene = SCENE_MENU;
    int selectedClass=0, selectedSpec=0;
    Hero hero;
    List<Enemy> enemies=new ArrayList<>();
    List<Proj> projs=new ArrayList<>();
    List<Part> parts=new ArrayList<>();
    List<Drop> drops=new ArrayList<>();
    List<Companion> companions=new ArrayList<>();
    List<Pool> pools=new ArrayList<>();
    List<Room> rooms=new ArrayList<>();
    List<Corridor> corridors=new ArrayList<>();
    List<Portal> portals=new ArrayList<>();
    List<Talent> talents=new ArrayList<>();
    List<FNum> fnums=new ArrayList<>();
    List<Item> bag=new ArrayList<>();
    int gold=0, kills=0, wave=0, dungeonTier=0;
    float spawnTimer=0, shake=0, time=0, camX=0, camY=0;
    SoundEngine sound;
    Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    Paint tp=new Paint(Paint.ANTI_ALIAS_FLAG);
    int W=1080, H=1920;
    Random rng=new Random();

    public GameView(Context context) {
        super(context);
        ctx = context;
        holder = getHolder();
        prefs = ctx.getSharedPreferences("ashen", 0);
        sound = new SoundEngine();
        tp.setTextAlign(Paint.Align.CENTER);
        initPortals();
        initTalents();
        loadGame();
    }

    void initPortals() {
        portals.add(new Portal("Cemetery", Color.rgb(140,160,180), 1));
        portals.add(new Portal("Ruins", Color.rgb(180,160,110), 2));
        portals.add(new Portal("Cavern", Color.rgb(140,100,70), 3));
        portals.add(new Portal("Crypt", Color.rgb(110,90,160), 4));
        portals.add(new Portal("Hellrift", Color.rgb(220,60,60), 5));
    }

    void initTalents() {
        talents.add(new Talent("Might","dmg",4,5,100));
        talents.add(new Talent("Vitality","hp",30,5,100));
        talents.add(new Talent("Wisdom","regen",2,5,120));
        talents.add(new Talent("Agility","speed",15,5,80));
        talents.add(new Talent("Precision","crit",0.05f,5,150));
        talents.add(new Talent("Fury","atkSpeed",0.05f,5,150));
        talents.add(new Talent("Fortune","gold",0.1f,5,100));
        talents.add(new Talent("Armor","armor",0.05f,5,120));
    }

    // ===== LOOP =====
    public void run() {
        long last = System.currentTimeMillis();
        while (running) {
            if (!holder.getSurface().isValid()) continue;
            long now = System.currentTimeMillis();
            float dt = Math.min(0.1f, (now-last)/1000f);
            last = now;
            try { update(dt); } catch (Exception e) { e.printStackTrace(); }
            Canvas c = holder.lockCanvas();
            if (c != null) {
                W = c.getWidth(); H = c.getHeight();
                try { draw(c); } catch (Exception e) { e.printStackTrace(); }
                holder.unlockCanvasAndPost(c);
            }
        }
    }
    public void resume() { running=true; thread=new Thread(this); thread.start(); }
    public void pause() { running=false; try { if (thread!=null) thread.join(); } catch (Exception e) {} }

    // ===== UPDATE =====
    void update(float dt) {
        time += dt;
        if (shake > 0) shake -= dt*3;
        for (int i=parts.size()-1; i>=0; i--) {
            Part pa = parts.get(i);
            pa.x += pa.vx*dt; pa.y += pa.vy*dt; pa.life -= dt;
            if (pa.life<=0) parts.remove(i);
        }
        for (int i=fnums.size()-1; i>=0; i--) {
            FNum f = fnums.get(i);
            f.y -= 60*dt; f.life -= dt;
            if (f.life<=0) fnums.remove(i);
        }
        if (hero != null) {
            for (Ability a : hero.abilities) if (a.timer > 0) a.timer -= dt;
        }
        if (scene == SCENE_DUNGEON) updateDungeon(dt);
    }

    void updateDungeon(float dt) {
        if (hero == null || hero.hp <= 0) { sound.play("dead"); scene = SCENE_DEAD; return; }

        // Regen
        hero.hp = Math.min(hero.maxHp, hero.hp + hero.regen*dt);
        for (Companion c : companions) {
            if (c.heal > 0) {
                c.healCd -= dt;
                if (c.healCd <= 0) {
                    for (Companion o : companions) if (o.hp < o.maxHp) o.hp = Math.min(o.maxHp, o.hp + c.heal);
                    c.healCd = 2f;
                }
            }
        }

        // Movement
        float dx = hero.tx - hero.x, dy = hero.ty - hero.y;
        float d = (float)Math.sqrt(dx*dx+dy*dy);
        if (d > 5) {
            float spd = hero.speed * (hero.evadeTimer > 0 ? 1.5f : 1f);
            hero.x += dx/d * spd * dt;
            hero.y += dy/d * spd * dt;
        }
        hero.x = clamp(hero.x, 40, WORLD_W-40);
        hero.y = clamp(hero.y, 40, WORLD_H-40);
        if (hero.evadeTimer > 0) hero.evadeTimer -= dt;

        camX = clamp(hero.x - W/2f, 0, Math.max(0, WORLD_W-W));
        camY = clamp(hero.y - H/2f, 0, Math.max(0, WORLD_H-H));

        // Attack
        hero.atkCd -= dt;
        if (hero.atkCd <= 0) {
            Enemy t = nearestEnemy(hero.x, hero.y);
            if (t != null) {
                float ex=t.x-hero.x, ey=t.y-hero.y;
                float ed=(float)Math.sqrt(ex*ex+ey*ey)+0.01f;
                boolean crit = rng.nextFloat() < hero.crit;
                float dmg = hero.dmg * (crit ? 2f : 1f);
                projs.add(new Proj(hero.x, hero.y, ex/ed*500, ey/ed*500, dmg, hero.color, false, crit));
                hero.atkCd = hero.atkSpeed * (hero.rallyTimer > 0 ? 0.5f : 1f);
                sound.play(crit ? "crit" : "hit");
                fnums.add(new FNum(t.x, t.y-20, crit?dmg*2:dmg, crit, false));
            }
        }
        if (hero.rallyTimer > 0) hero.rallyTimer -= dt;

        // Companions
        for (int i = companions.size()-1; i >= 0; i--) {
            Companion c = companions.get(i);
            if (c.temporary) {
                c.life -= dt;
                if (c.life <= 0) { companions.remove(i); continue; }
            }
            float cdx=hero.x-c.x, cdy=hero.y-c.y;
            float cd=(float)Math.sqrt(cdx*cdx+cdy*cdy);
            if (cd > 80) { c.x += cdx/cd*c.speed*dt; c.y += cdy/cd*c.speed*dt; }
            c.atkCd -= dt;
            if (c.atkCd <= 0) {
                Enemy t = nearestEnemy(c.x, c.y);
                if (t != null) {
                    float ex=t.x-c.x, ey=t.y-c.y;
                    float ed=(float)Math.sqrt(ex*ex+ey*ey)+0.01f;
                    projs.add(new Proj(c.x, c.y, ex/ed*450, ey/ed*450, c.dmg, c.color, false, false));
                    c.atkCd = c.atkSpeed;
                }
            }
        }

        // Spawning
        spawnTimer -= dt;
        if (spawnTimer <= 0 && enemies.size() < 10 && wave < 3) {
            spawnEnemy();
            spawnTimer = 1.4f - dungeonTier*0.1f;
        }

        // Enemy update
        for (int i=enemies.size()-1; i>=0; i--) {
            Enemy e = enemies.get(i);
            updateEnemy(e, dt);
            if (e.hp <= 0) {
                enemies.remove(i);
                kills++;
                gold += (int)(e.gold * hero.goldMult);
                gainXp(e.isBoss ? 100 + dungeonTier*50 : 15 + dungeonTier*8);
                sound.play(e.isBoss ? "boss" : "kill");
                explode(e.x, e.y, e.color, e.isBoss ? 40 : 12);
                if (e.isBoss) { shake = 1f; wave = 3; scene = SCENE_CITY; sound.play("levelup"); saveGame(); return; }
                maybeDropItem(e.x, e.y, e.isBoss ? 3 : 1);
                if (enemies.isEmpty()) {
                    if (wave < 2) { wave++; spawnTimer = 0.8f; }
                    else if (wave == 2 && !bossAlive()) { wave = 3; spawnBoss(); }
                }
            }
        }

        // Pools
        for (int i=pools.size()-1; i>=0; i--) {
            Pool pl = pools.get(i);
            pl.life -= dt;
            pl.r = Math.min(pl.maxR, pl.r + 100*dt);
            if (pl.life <= 0) { pools.remove(i); continue; }
            float hx=pl.x-hero.x, hy=pl.y-hero.y;
            if (hx*hx+hy*hy < pl.r*pl.r && pl.hitCd <= 0) {
                hero.hp -= pl.dmg;
                fnums.add(new FNum(hero.x, hero.y-30, pl.dmg, true, true));
                pl.hitCd = 0.5f;
                shake = Math.max(shake, 0.2f);
            }
            if (pl.hitCd > 0) pl.hitCd -= dt;
        }

        // Projectiles
        for (int i=projs.size()-1; i>=0; i--) {
            Proj pr = projs.get(i);
            pr.x += pr.vx*dt; pr.y += pr.vy*dt; pr.life -= dt;
            if (pr.life<=0 || pr.x<0 || pr.x>WORLD_W || pr.y<0 || pr.y>WORLD_H) { projs.remove(i); continue; }
            if (pr.hostile) {
                float hx=pr.x-hero.x, hy=pr.y-hero.y;
                if (hx*hx+hy*hy < 900) {
                    if (hero.evadeTimer <= 0) {
                        float dmg = pr.dmg * (1 - hero.armor);
                        hero.hp -= dmg;
                        fnums.add(new FNum(hero.x, hero.y-30, dmg, false, true));
                    }
                    explode(pr.x, pr.y, pr.color, 5);
                    shake = Math.max(shake, 0.3f);
                    projs.remove(i);
                }
            } else {
                boolean hit = false;
                for (Enemy e : enemies) {
                    float ex=pr.x-e.x, ey=pr.y-e.y;
                    if (ex*ex+ey*ey < e.r*e.r) {
                        e.hp -= pr.dmg;
                        e.flash = 0.15f;
                        explode(pr.x, pr.y, pr.color, 3);
                        fnums.add(new FNum(e.x, e.y-20, pr.dmg, pr.crit, false));
                        // Lifesteal
                        if (hero.lifesteal > 0) hero.hp = Math.min(hero.maxHp, hero.hp + pr.dmg * hero.lifesteal);
                        // Chain lightning
                        if (pr.fromPlayer && hero.chainChance > 0 && rng.nextFloat() < hero.chainChance) {
                            Enemy n = secondNearest(e.x, e.y, e);
                            if (n != null) {
                                n.hp -= pr.dmg * 0.5f;
                                projs.add(new Proj(e.x, e.y, (n.x-e.x)*3, (n.y-e.y)*3, pr.dmg*0.5f, Color.CYAN, false, false));
                            }
                        }
                        if (!pr.pierce) { projs.remove(i); hit = true; break; }
                    }
                }
                if (!hit && pr.pierce) {
                    // continue
                }
            }
        }
    }

    Enemy secondNearest(float x, float y, Enemy exclude) {
        Enemy best = null; float bd = Float.MAX_VALUE;
        for (Enemy e : enemies) {
            if (e == exclude) continue;
            float dx=e.x-x, dy=e.y-y, d=dx*dx+dy*dy;
            if (d < bd && d < 400*400) { bd = d; best = e; }
        }
        return best;
    }

    void updateEnemy(Enemy e, float dt) {
        e.flash -= dt;
        float dx=hero.x-e.x, dy=hero.y-e.y;
        float d=(float)Math.sqrt(dx*dx+dy*dy)+0.01f;

        if (e.isBoss) { updateBoss(e, dt, dx, dy, d); return; }

        switch (e.type) {
            case 0: e.atkCd -= dt; if (e.atkCd<=0) { e.x+=dx/d*80; e.y+=dy/d*80; e.atkCd=0.7f; } break;
            case 1: e.x+=dx/d*e.speed*dt; e.y+=dy/d*e.speed*dt; break;
            case 2:
                if (d>220) { e.x+=dx/d*e.speed*dt; e.y+=dy/d*e.speed*dt; }
                e.atkCd -= dt;
                if (e.atkCd<=0) { projs.add(new Proj(e.x,e.y,dx/d*240,dy/d*240,e.dmg,Color.WHITE,true,false)); e.atkCd=1.8f; }
                break;
            case 3: e.x+=dx/d*e.speed*1.6f*dt; e.y+=dy/d*e.speed*1.6f*dt; break;
            case 4:
                e.atkCd -= dt;
                if (e.atkCd<=0) {
                    float a=rng.nextFloat()*6.28f;
                    e.x=clamp(hero.x+(float)Math.cos(a)*200, 50, WORLD_W-50);
                    e.y=clamp(hero.y+(float)Math.sin(a)*200, 50, WORLD_H-50);
                    e.atkCd=3f; explode(e.x,e.y,e.color,8);
                }
                e.x+=dx/d*e.speed*dt; e.y+=dy/d*e.speed*dt;
                break;
            case 5:
                if (d>260) { e.x+=dx/d*e.speed*dt; e.y+=dy/d*e.speed*dt; }
                e.atkCd -= dt;
                if (e.atkCd<=0) {
                    float base=(float)Math.atan2(dy,dx);
                    for (int i=-1;i<=1;i++) projs.add(new Proj(e.x,e.y,(float)Math.cos(base+i*0.3f)*240,(float)Math.sin(base+i*0.3f)*240,e.dmg,Color.MAGENTA,true,false));
                    e.atkCd=2.4f;
                }
                break;
            case 6:
                e.x+=dx/d*e.speed*dt; e.y+=dy/d*e.speed*dt;
                e.atkCd -= dt;
                if (e.atkCd<=0) {
                    for (Enemy o : enemies) {
                        float ox=o.x-e.x, oy=o.y-e.y;
                        if (ox*ox+oy*oy < 250*250) o.hp = Math.min(o.maxHp, o.hp+10);
                    }
                    e.atkCd=3f;
                }
                break;
            case 7: e.x+=dx/d*e.speed*0.5f*dt; e.y+=dy/d*e.speed*0.5f*dt; break;
        }
    }

    void updateBoss(Enemy e, float dt, float dx, float dy, float d) {
        e.atkCd -= dt;
        switch (e.bossType) {
            case 0: // Summoner
                if (d > 250) { e.x+=dx/d*e.speed*dt; e.y+=dy/d*e.speed*dt; }
                if (e.atkCd <= 0) {
                    for (int i=0;i<3;i++) {
                        float a = rng.nextFloat()*6.28f;
                        spawnMinion(e.x+(float)Math.cos(a)*60, e.y+(float)Math.sin(a)*60);
                    }
                    e.atkCd = 5f;
                }
                e.spellCd -= dt;
                if (e.spellCd <= 0) {
                    projs.add(new Proj(e.x,e.y,dx/d*280,dy/d*280,e.dmg,Color.MAGENTA,true,false));
                    e.spellCd = 1.5f;
                }
                break;
            case 1: // Charger
                e.chargeCd -= dt;
                if (e.charging) {
                    e.x += e.chargeVx*dt; e.y += e.chargeVy*dt;
                    e.x = clamp(e.x, 50, WORLD_W-50);
                    e.y = clamp(e.y, 50, WORLD_H-50);
                    e.chargeTime -= dt;
                    if (e.chargeTime <= 0) e.charging = false;
                    if (d < 80) { hero.hp -= e.dmg*(1-hero.armor); fnums.add(new FNum(hero.x, hero.y-30, e.dmg, false, true)); e.chargeCd = 4f; e.charging = false; }
                } else {
                    if (d > 120) { e.x+=dx/d*e.speed*dt; e.y+=dy/d*e.speed*dt; }
                    if (e.chargeCd <= 0) {
                        e.charging = true;
                        e.chargeTime = 1.2f;
                        e.chargeVx = dx/d * 600;
                        e.chargeVy = dy/d * 600;
                    }
                }
                break;
            case 2: // Bomber (fire pools)
                if (d > 220) { e.x+=dx/d*e.speed*dt; e.y+=dy/d*e.speed*dt; }
                if (e.atkCd <= 0) {
                    Pool pl = new Pool();
                    pl.x = hero.x; pl.y = hero.y;
                    pl.r = 30; pl.maxR = 120;
                    pl.dmg = e.dmg*0.5f;
                    pl.life = 3f; pl.hitCd = 0.5f;
                    pools.add(pl);
                    e.atkCd = 2.5f;
                }
                e.spellCd -= dt;
                if (e.spellCd <= 0) {
                    for (int i=0;i<6;i++) {
                        float a = i*1.05f + time;
                        projs.add(new Proj(e.x,e.y,(float)Math.cos(a)*180,(float)Math.sin(a)*180,e.dmg*0.7f,Color.ORANGE,true,false));
                    }
                    e.spellCd = 3f;
                }
                break;
            case 3: // Caster (rotating orbs)
                if (d > 260) { e.x+=dx/d*e.speed*dt; e.y+=dy/d*e.speed*dt; }
                e.spellCd -= dt;
                if (e.spellCd <= 0) {
                    int orbs = 12;
                    for (int i=0;i<orbs;i++) {
                        float a = i * (float)(Math.PI*2/orbs) + time*0.5f;
                        projs.add(new Proj(e.x,e.y,(float)Math.cos(a)*200,(float)Math.sin(a)*200,e.dmg*0.8f,Color.rgb(150,100,255),true,false));
                    }
                    e.spellCd = 2.5f;
                }
                if (e.atkCd <= 0) {
                    projs.add(new Proj(e.x,e.y,dx/d*300,dy/d*300,e.dmg,Color.WHITE,true,false));
                    e.atkCd = 1f;
                }
                break;
            case 4: // Demon Lord
                boolean phase2 = e.hp < e.maxHp * 0.5f;
                if (d > 180) { e.x+=dx/d*e.speed*dt; e.y+=dy/d*e.speed*dt; }
                if (e.atkCd <= 0) {
                    int shots = phase2 ? 16 : 10;
                    for (int i=0;i<shots;i++) {
                        float a = (float)(i*Math.PI*2/shots + time);
                        projs.add(new Proj(e.x,e.y,(float)Math.cos(a)*220,(float)Math.sin(a)*220,e.dmg*0.7f,Color.RED,true,false));
                    }
                    e.atkCd = phase2 ? 1.8f : 2.5f;
                }
                e.spellCd -= dt;
                if (e.spellCd <= 0) {
                    if (phase2) {
                        for (int i=0;i<4;i++) {
                            float a=rng.nextFloat()*6.28f;
                            spawnMinion(e.x+(float)Math.cos(a)*80, e.y+(float)Math.sin(a)*80);
                        }
                        e.spellCd = 6f;
                    } else {
                        Pool pl = new Pool();
                        pl.x = hero.x; pl.y = hero.y; pl.r = 40; pl.maxR = 130;
                        pl.dmg = e.dmg*0.6f; pl.life = 3f; pl.hitCd = 0.5f;
                        pools.add(pl);
                        e.spellCd = 3.5f;
                    }
                }
                break;
        }
    }

    void spawnMinion(float x, float y) {
        Enemy m = new Enemy();
        m.x = x; m.y = y; m.type = 0;
        m.maxHp = m.hp = 40 + dungeonTier*15;
        m.dmg = 8 + dungeonTier*3;
        m.r = 20; m.speed = 90; m.gold = 5;
        m.color = Color.rgb(200, 80, 80);
        m.atkCd = 1f;
        enemies.add(m);
    }

    void spawnEnemy() {
        int maxT = Math.min(8, 2 + dungeonTier);
        int type = rng.nextInt(maxT);
        float x, y;
        int side = rng.nextInt(4);
        if (side==0) { x=50+rng.nextInt((int)WORLD_W-100); y=50; }
        else if (side==1) { x=50+rng.nextInt((int)WORLD_W-100); y=WORLD_H-50; }
        else if (side==2) { x=50; y=50+rng.nextInt((int)WORLD_H-100); }
        else { x=WORLD_W-50; y=50+rng.nextInt((int)WORLD_H-100); }
        Enemy e = new Enemy();
        e.x = x; e.y = y; e.type = type;
        float s = 1 + dungeonTier*0.7f + wave*0.15f;
        e.maxHp = e.hp = 40*s;
        e.dmg = 8*s; e.r = 26;
        e.speed = 60 + dungeonTier*15 + rng.nextInt(30);
        e.gold = 12 + dungeonTier*8;
        e.color = enemyColor(type);
        e.atkCd = 1 + rng.nextFloat();
        enemies.add(e);
    }

    int enemyColor(int t) {
        switch (t) {
            case 0: return Color.rgb(80,200,80);
            case 1: return Color.rgb(140,190,110);
            case 2: return Color.rgb(225,225,205);
            case 3: return Color.rgb(150,90,60);
            case 4: return Color.rgb(110,110,180);
            case 5: return Color.rgb(210,60,60);
            case 6: return Color.rgb(180,140,60);
            case 7: return Color.rgb(120,120,120);
        }
        return Color.RED;
    }

    void spawnBoss() {
        Enemy b = new Enemy();
        b.x = WORLD_W/2; b.y = 200;
        b.isBoss = true;
        b.bossType = dungeonTier;
        float s = 1 + dungeonTier*0.9f;
        b.maxHp = b.hp = 400*s;
        b.dmg = 18*s;
        b.r = 70;
        b.speed = 70 + dungeonTier*8;
        b.gold = 300 + dungeonTier*150;
        b.color = bossColor(dungeonTier);
        b.atkCd = 2f; b.spellCd = 3f; b.chargeCd = 2f;
        b.charging = false;
        enemies.add(b);
        sound.play("boss");
    }

    int bossColor(int t) {
        switch (t) {
            case 0: return Color.rgb(180,140,220);
            case 1: return Color.rgb(200,180,120);
            case 2: return Color.rgb(255,120,40);
            case 3: return Color.rgb(120,80,220);
            case 4: return Color.rgb(255,40,40);
        }
        return Color.RED;
    }

    boolean bossAlive() { for (Enemy e : enemies) if (e.isBoss) return true; return false; }

    Enemy nearestEnemy(float x, float y) {
        Enemy best=null; float bd=Float.MAX_VALUE;
        for (Enemy e : enemies) {
            float dx=e.x-x, dy=e.y-y, d=dx*dx+dy*dy;
            if (d < bd) { bd=d; best=e; }
        }
        return best;
    }

    void explode(float x, float y, int color, int n) {
        for (int i=0;i<n;i++) {
            Part pa = new Part();
            pa.x=x; pa.y=y;
            float a=rng.nextFloat()*6.28f, sp=60+rng.nextFloat()*250;
            pa.vx=(float)Math.cos(a)*sp;
            pa.vy=(float)Math.sin(a)*sp;
            pa.life=pa.maxLife=0.4f+rng.nextFloat()*0.5f;
            pa.color=color;
            parts.add(pa);
        }
    }

    void gainXp(int amount) {
        hero.xp += amount;
        while (hero.xp >= hero.xpNeed) {
            hero.xp -= hero.xpNeed;
            hero.level++;
            hero.talentPoints++;
            hero.maxHp += 20;
            hero.hp = hero.maxHp;
            hero.dmg += 3;
            hero.xpNeed = 100 + hero.level*50;
            sound.play("levelup");
            fnums.add(new FNum(hero.x, hero.y-60, "LEVEL UP!", false, false, true));
        }
    }

    // ===== ITEMS =====
    void maybeDropItem(float x, float y, int chances) {
        for (int i=0;i<chances;i++) {
            if (rng.nextFloat() < 0.35f) {
                Drop d = new Drop();
                d.x = x + (rng.nextFloat()-0.5f)*60;
                d.y = y + (rng.nextFloat()-0.5f)*60;
                d.item = Item.generate(rng, dungeonTier, hero.classId);
                drops.add(d);
            }
        }
    }

    void pickupDrop(Drop d) {
        if (bag.size() >= 30) return;
        bag.add(d.item);
        drops.remove(d);
        sound.play("item");
    }

    void equipItem(Item it) {
        Item old = hero.equip[it.slot];
        if (old != null) hero.removeItem(old);
        hero.equip[it.slot] = it;
        hero.applyItem(it);
        bag.remove(it);
        sound.play("coin");
    }

    void unequipItem(int slot) {
        Item it = hero.equip[slot];
        if (it == null) return;
        hero.removeItem(it);
        hero.equip[slot] = null;
        bag.add(it);
    }

    // ===== ABILITIES =====
    void useAbility(int idx) {
        if (hero == null || idx < 0 || idx > 2) return;
        Ability a = hero.abilities[idx];
        if (a.timer > 0) return;
        a.timer = a.cooldown;
        switch (hero.classId) {
            case C_WARRIOR: warriorAbility(idx, a); break;
            case C_MAGE: mageAbility(idx, a); break;
            case C_HUNTER: hunterAbility(idx, a); break;
            case C_NECRO: necroAbility(idx, a); break;
        }
        sound.play("click");
    }

    void warriorAbility(int idx, Ability a) {
        if (idx == 0) { // Whirlwind
            float dmg = hero.dmg * 2.5f * (hero.spec == 0 ? 1.5f : 1f);
            for (Enemy e : enemies) {
                float ex=e.x-hero.x, ey=e.y-hero.y;
                if (ex*ex+ey*ey < 200*200) {
                    e.hp -= dmg; e.flash = 0.15f;
                    fnums.add(new FNum(e.x, e.y-20, dmg, false, false));
                }
            }
            explode(hero.x, hero.y, hero.color, 20);
            shake = 0.5f;
        } else if (idx == 1) { // Charge
            float dx = hero.tx-hero.x, dy = hero.ty-hero.y;
            float d = (float)Math.sqrt(dx*dx+dy*dy);
            if (d > 10) {
                float range = Math.min(400, d);
                float nx = hero.x + dx/d*range;
                float ny = hero.y + dy/d*range;
                nx = clamp(nx, 40, WORLD_W-40);
                ny = clamp(ny, 40, WORLD_H-40);
                for (Enemy e : enemies) {
                    if (Math.abs(e.x-nx) < 100 && Math.abs(e.y-ny) < 100) {
                        e.hp -= hero.dmg*2; e.flash = 0.15f;
                        fnums.add(new FNum(e.x, e.y-20, hero.dmg*2, false, false));
                    }
                }
                hero.x = nx; hero.y = ny;
                explode(nx, ny, hero.color, 15);
            }
        } else { // Rally
            float heal = hero.maxHp * (hero.spec == 1 ? 0.6f : 0.4f);
            hero.hp = Math.min(hero.maxHp, hero.hp + heal);
            hero.rallyTimer = 3f;
            fnums.add(new FNum(hero.x, hero.y-40, heal, false, false));
            explode(hero.x, hero.y, Color.GREEN, 20);
        }
    }

    void mageAbility(int idx, Ability a) {
        if (idx == 0) { // Fireball
            Enemy t = nearestEnemy(hero.x, hero.y);
            float tx = t != null ? t.x : hero.tx;
            float ty = t != null ? t.y : hero.ty;
            float dx = tx-hero.x, dy = ty-hero.y;
            float d = (float)Math.sqrt(dx*dx+dy*dy)+0.01f;
            float dmg = hero.dmg * (hero.spec == 0 ? 4f : 3f);
            projs.add(new Proj(hero.x, hero.y, dx/d*400, dy/d*400, dmg, Color.ORANGE, false, false));
            explode(hero.x, hero.y, Color.ORANGE, 10);
        } else if (idx == 1) { // Frost Nova
            float dmg = hero.dmg * 1.5f;
            float radius = hero.spec == 1 ? 280 : 200;
            for (Enemy e : enemies) {
                float ex=e.x-hero.x, ey=e.y-hero.y;
                if (ex*ex+ey*ey < radius*radius) {
                    e.hp -= dmg; e.flash = 0.15f;
                    e.slowTimer = 3f;
                    fnums.add(new FNum(e.x, e.y-20, dmg, false, false));
                }
            }
            explode(hero.x, hero.y, Color.CYAN, 25);
        } else { // Teleport
            hero.x = clamp(hero.tx, 40, WORLD_W-40);
            hero.y = clamp(hero.ty, 40, WORLD_H-40);
            explode(hero.x, hero.y, hero.color, 15);
        }
    }

    void hunterAbility(int idx, Ability a) {
        if (idx == 0) { // Multi-shot
            int arrows = hero.spec == 0 ? 6 : 5;
            Enemy t = nearestEnemy(hero.x, hero.y);
            float tx = t != null ? t.x : hero.tx;
            float ty = t != null ? t.y : hero.ty;
            float base = (float)Math.atan2(ty-hero.y, tx-hero.x);
            float dmg = hero.dmg * 1.3f;
            for (int i=0;i<arrows;i++) {
                float a = base + (i - arrows/2f) * 0.15f;
                projs.add(new Proj(hero.x, hero.y, (float)Math.cos(a)*550, (float)Math.sin(a)*550, dmg, hero.color, false, false));
            }
        } else if (idx == 1) { // Trap
            Pool pl = new Pool();
            pl.x = hero.x + (hero.tx-hero.x)*0.5f;
            pl.y = hero.y + (hero.ty-hero.y)*0.5f;
            pl.r = 60; pl.maxR = 60;
            pl.dmg = 0; // we'll apply slow instead
            pl.life = 5f; pl.hitCd = 1f;
            pl.isTrap = true;
            pools.add(pl);
        } else { // Evasion
            hero.evadeTimer = hero.spec == 2 ? 4f : 3f;
            explode(hero.x, hero.y, Color.WHITE, 15);
        }
    }

    void necroAbility(int idx, Ability a) {
        if (idx == 0) { // Summon Skeleton
            int count = hero.spec == 0 ? 2 : 1;
            for (int i=0;i<count;i++) {
                Companion c = new Companion();
                c.x = hero.x + (rng.nextFloat()-0.5f)*60;
                c.y = hero.y + (rng.nextFloat()-0.5f)*60;
                c.maxHp = c.hp = 80;
                c.dmg = 15 + hero.level*3;
                c.speed = 220; c.atkSpeed = 0.6f; c.atkCd = 0;
                c.color = Color.rgb(220,220,220);
                c.name = "Skeleton";
                c.temporary = true;
                c.life = 15f;
                c.heal = 0;
                companions.add(c);
            }
        } else if (idx == 1) { // Bone Spear
            Enemy t = nearestEnemy(hero.x, hero.y);
            float tx = t != null ? t.x : hero.tx;
            float ty = t != null ? t.y : hero.ty;
            float dx = tx-hero.x, dy = ty-hero.y;
            float d = (float)Math.sqrt(dx*dx+dy*dy)+0.01f;
            float dmg = hero.dmg * 3f;
            Proj pr = new Proj(hero.x, hero.y, dx/d*500, dy/d*500, dmg, Color.WHITE, false, false);
            pr.pierce = true;
            projs.add(pr);
        } else { // Life Drain
            float radius = 200;
            float totalDmg = 0;
            for (Enemy e : enemies) {
                float ex=e.x-hero.x, ey=e.y-hero.y;
                if (ex*ex+ey*ey < radius*radius) {
                    float dmg = hero.dmg * 2f;
                    e.hp -= dmg; e.flash = 0.15f;
                    totalDmg += dmg;
                    fnums.add(new FNum(e.x, e.y-20, dmg, false, false));
                }
            }
            float heal = totalDmg * (hero.spec == 1 ? 0.7f : 0.5f);
            hero.hp = Math.min(hero.maxHp, hero.hp + heal);
            if (heal > 0) fnums.add(new FNum(hero.x, hero.y-40, heal, false, false));
            explode(hero.x, hero.y, Color.RED, 20);
        }
    }

    // ===== TALENTS =====
    void buyTalent(int idx) {
        if (idx<0 || idx>=talents.size()) return;
        Talent t = talents.get(idx);
        if (t.rank >= t.maxRank || gold < t.cost || hero.talentPoints <= 0) return;
        gold -= t.cost;
        hero.talentPoints--;
        t.rank++;
        switch (t.stat) {
            case "dmg": hero.dmg += t.value; break;
            case "hp": hero.maxHp += t.value; hero.hp += t.value; break;
            case "regen": hero.regen += t.value; break;
            case "speed": hero.speed += t.value; break;
            case "crit": hero.crit += t.value; break;
            case "atkSpeed": hero.atkSpeed = Math.max(0.15f, hero.atkSpeed - t.value); break;
            case "gold": hero.goldMult += t.value; break;
            case "armor": hero.armor = Math.min(0.7f, hero.armor + t.value); break;
        }
        sound.play("levelup");
    }

    // ===== SCENES =====
    void createHero() {
        hero = new Hero(selectedClass, selectedSpec);
        hero.x = W/2f; hero.y = H/2f;
        hero.tx = hero.x; hero.ty = hero.y;
        gold = 200;
        bag.clear();
        companions.clear();
        scene = SCENE_CITY;
    }

    void startDungeon(int portalIdx) {
        dungeonTier = portals.get(portalIdx).tier;
        wave = 1;
        enemies.clear(); projs.clear(); parts.clear(); drops.clear(); pools.clear(); fnums.clear();
        rooms.clear(); corridors.clear();
        generateDungeon();
        if (!rooms.isEmpty()) {
            Room r = rooms.get(0);
            hero.x = r.cx; hero.y = r.cy;
            hero.tx = hero.x; hero.ty = hero.y;
        }
        hero.hp = hero.maxHp;
        spawnTimer = 0.5f;
        scene = SCENE_DUNGEON;
        sound.play("portal");
    }

    void generateDungeon() {
        int gridSize = 3 + dungeonTier/2;
        int roomCount = 5 + dungeonTier;
        for (int attempt=0; attempt<80 && rooms.size()<roomCount; attempt++) {
            Room r = new Room();
            int gx = rng.nextInt(gridSize), gy = rng.nextInt(gridSize);
            float size = 400 + rng.nextInt(200);
            r.x = gx * 750 + 100;
            r.y = gy * 750 + 100;
            r.w = size; r.h = size;
            r.cx = r.x + size/2; r.cy = r.y + size/2;
            boolean overlap = false;
            for (Room o : rooms) {
                if (Math.abs(o.cx-r.cx) < o.w/2+r.w/2+100 && Math.abs(o.cy-r.cy) < o.h/2+r.h/2+100) { overlap = true; break; }
            }
            if (!overlap) rooms.add(r);
        }
        // Connect adjacent rooms with L-corridors
        for (int i=0;i<rooms.size();i++) {
            for (int j=i+1;j<rooms.size();j++) {
                Room a = rooms.get(i), b = rooms.get(j);
                float dd = (float)Math.sqrt((a.cx-b.cx)*(a.cx-b.cx) + (a.cy-b.cy)*(a.cy-b.cy));
                if (dd < 900) {
                    Corridor h = new Corridor();
                    h.x = Math.min(a.cx, b.cx);
                    h.y = a.cy - 40;
                    h.w = Math.abs(b.cx - a.cx);
                    h.h = 80;
                    corridors.add(h);
                    Corridor v = new Corridor();
                    v.x = b.cx - 40;
                    v.y = Math.min(a.cy, b.cy);
                    v.w = 80;
                    v.h = Math.abs(b.cy - a.cy);
                    corridors.add(v);
                }
            }
        }
    }

    // ===== DRAW =====
    void draw(Canvas c) {
        c.save();
        if (shake > 0) c.translate((rng.nextFloat()-0.5f)*shake*30, (rng.nextFloat()-0.5f)*shake*30);
        switch (scene) {
            case SCENE_MENU: drawMenu(c); break;
            case SCENE_CLASS: drawClassSelect(c); break;
            case SCENE_SPEC: drawSpecSelect(c); break;
            case SCENE_CITY: drawCity(c); break;
            case SCENE_DUNGEON: drawDungeon(c); break;
            case SCENE_INV: drawInventory(c); break;
            case SCENE_TALENTS: drawTalents(c); break;
            case SCENE_SMITH: drawSmith(c); break;
            case SCENE_JEWELER: drawJeweler(c); break;
            case SCENE_TAVERN: drawTavern(c); break;
            case SCENE_DEAD: drawDead(c); break;
        }
        c.restore();
    }

    void drawMenu(Canvas c) {
        Paint bg = new Paint();
        bg.setShader(new RadialGradient(W/2f, H/2f, H*0.8f, Color.rgb(50,30,80), Color.rgb(8,4,16), Shader.TileMode.CLAMP));
        c.drawRect(0,0,W,H,bg);
        tp.setTextSize(H*0.09f); tp.setColor(Color.rgb(255,210,110));
        tp.setFakeBoldText(true);
        tp.setShadowLayer(12,0,0,Color.rgb(255,100,0));
        c.drawText("ASHEN", W/2f, H*0.35f, tp);
        c.drawText("CRUSADE", W/2f, H*0.45f, tp);
        tp.clearShadowLayer();
        tp.setTextSize(H*0.025f); tp.setColor(Color.LTGRAY); tp.setFakeBoldText(false);
        c.drawText("A Diablo-style ARPG", W/2f, H*0.55f, tp);
        if (hero != null) drawButton(c, W/2f, H*0.72f, W*0.55f, 130, "CONTINUE", Color.rgb(100,200,100));
        drawButton(c, W/2f, H*0.85f, W*0.55f, 120, "NEW GAME", Color.rgb(100,150,200));
    }

    void drawClassSelect(Canvas c) {
        c.drawColor(Color.rgb(20,15,30));
        tp.setTextSize(H*0.045f); tp.setColor(Color.rgb(255,210,110)); tp.setFakeBoldText(true);
        c.drawText("Choose Class", W/2f, 160, tp);
        String[] names = {"WARRIOR","MAGE","HUNTER","NECROMANCER"};
        String[] descs = {"Brutal melee","Arcane power","Ranged master","Dark lord"};
        int[] colors = {Color.rgb(200,60,60),Color.rgb(80,130,220),Color.rgb(80,180,80),Color.rgb(140,80,200)};
        for (int i=0;i<4;i++) {
            float cy = H*0.28f + i*H*0.145f;
            drawButton(c, W/2f, cy, W*0.72f, H*0.11f, names[i], colors[i]);
            tp.setTextSize(H*0.022f); tp.setColor(Color.LTGRAY); tp.setFakeBoldText(false);
            c.drawText(descs[i], W/2f, cy+H*0.045f, tp);
        }
    }

    void drawSpecSelect(Canvas c) {
        c.drawColor(Color.rgb(20,15,30));
        tp.setTextSize(H*0.045f); tp.setColor(Color.rgb(255,210,110)); tp.setFakeBoldText(true);
        c.drawText("Choose Spec", W/2f, 160, tp);
        String[][] specs = {
            {"Berserker","Guardian","Champion"},
            {"Pyromancer","Cryomancer","Stormcaller"},
            {"Ranger","Beastmaster","Assassin"},
            {"Summoner","Bloodmage","Cursemaster"}
        };
        String[][] descs = {
            {"+DMG, -HP","+HP, +armor","balanced"},
            {"fire burst","ice slow","chain lightning"},
            {"+range,+crit","pet bonus","+speed,+crit"},
            {"skeleton army","lifesteal","curse aura"}
        };
        int[] colors = {Color.rgb(200,60,60),Color.rgb(80,130,220),Color.rgb(80,180,80),Color.rgb(140,80,200)};
        for (int i=0;i<3;i++) {
            float cy = H*0.28f + i*H*0.19f;
            drawButton(c, W/2f, cy, W*0.72f, H*0.11f, specs[selectedClass][i], colors[selectedClass]);
            tp.setTextSize(H*0.022f); tp.setColor(Color.LTGRAY); tp.setFakeBoldText(false);
            c.drawText(descs[selectedClass][i], W/2f, cy+H*0.05f, tp);
        }
    }

    void drawCity(Canvas c) {
        Paint bg = new Paint();
        bg.setShader(new LinearGradient(0,0,0,H, Color.rgb(40,30,60), Color.rgb(12,8,22), Shader.TileMode.CLAMP));
        c.drawRect(0,0,W,H,bg);
        for (int i=0;i<40;i++) {
            float x = (i*137.5f) % W;
            float y = (i*73.3f) % (H*0.25f);
            p.setColor(Color.WHITE);
            p.setAlpha((int)(100+100*(float)Math.sin(time+i)));
            c.drawCircle(x, y, 2, p);
        }
        tp.setTextSize(H*0.05f); tp.setColor(Color.rgb(255,210,110)); tp.setFakeBoldText(true);
        tp.setShadowLayer(8,0,0,Color.rgb(255,100,0));
        c.drawText("THE CITY", W/2f, H*0.08f, tp);
        tp.clearShadowLayer();
        tp.setTextSize(H*0.023f); tp.setColor(Color.rgb(255,220,100)); tp.setFakeBoldText(false);
        c.drawText("Gold: "+gold+"   Kills: "+kills+"   Lv "+hero.level, W/2f, H*0.12f, tp);
        float sy = H*0.20f, step = H*0.095f;
        for (int i=0;i<portals.size();i++) {
            Portal po = portals.get(i);
            float cy = sy + i*step;
            drawPortal(c, W/2f-W*0.18f, cy, po);
            tp.setTextAlign(Paint.Align.LEFT); tp.setTextSize(H*0.028f); tp.setColor(Color.WHITE); tp.setFakeBoldText(true);
            c.drawText(po.name+" (Tier "+po.tier+")", W/2f-W*0.05f, cy+H*0.01f, tp);
            tp.setTextAlign(Paint.Align.CENTER);
        }
        drawButton(c, W*0.20f, H-180, W*0.34f, 100, "Inventory", Color.rgb(120,90,180));
        drawButton(c, W*0.50f, H-180, W*0.34f, 100, "Talents", Color.rgb(150,100,200));
        drawButton(c, W*0.80f, H-180, W*0.34f, 100, "Smith", Color.rgb(200,130,50));
        drawButton(c, W*0.30f, H-60, W*0.34f, 90, "Jeweler", Color.rgb(70,130,220));
        drawButton(c, W*0.70f, H-60, W*0.34f, 90, "Tavern", Color.rgb(200,150,90));
    }

    void drawPortal(Canvas c, float x, float y, Portal po) {
        p.setColor(po.color); p.setAlpha(80);
        p.setMaskFilter(new BlurMaskFilter(25, BlurMaskFilter.Blur.NORMAL));
        c.drawCircle(x, y, 55, p);
        p.setMaskFilter(null);
        p.setShader(new RadialGradient(x, y, 45, po.color, Color.BLACK, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, 45, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(4); p.setColor(Color.WHITE);
        c.drawCircle(x, y, 50, p);
        p.setStyle(Paint.Style.FILL);
        for (int i=0;i<3;i++) {
            float a = time*2 + i*2.1f;
            p.setColor(Color.WHITE); p.setAlpha(200);
            c.drawCircle(x+(float)Math.cos(a)*20, y+(float)Math.sin(a)*20, 4, p);
        }
    }

    void drawDungeon(Canvas c) {
        c.drawColor(Color.rgb(15,12,20));
        c.save();
        c.translate(-camX, -camY);
        // Corridors
        for (Corridor co : corridors) {
            p.setColor(Color.rgb(35,28,45));
            c.drawRect(co.x, co.y, co.x+co.w, co.y+co.h, p);
        }
        // Rooms
        for (Room r : rooms) {
            p.setShader(new RadialGradient(r.cx, r.cy, r.w, Color.rgb(55,45,70), Color.rgb(25,18,35), Shader.TileMode.CLAMP));
            c.drawRect(r.x, r.y, r.x+r.w, r.y+r.h, p);
            p.setShader(null);
            // Grid
            p.setColor(Color.rgb(80,70,100)); p.setAlpha(60);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1);
            for (float gx=r.x;gx<=r.x+r.w;gx+=50) c.drawLine(gx, r.y, gx, r.y+r.h, p);
            for (float gy=r.y;gy<=r.y+r.h;gy+=50) c.drawLine(r.x, gy, r.x+r.w, gy, p);
            // Walls
            p.setColor(Color.rgb(100,90,130)); p.setAlpha(200);
            p.setStrokeWidth(4);
            c.drawRect(r.x, r.y, r.x+r.w, r.y+r.h, p);
            p.setStyle(Paint.Style.FILL); p.setAlpha(255);
        }
        // Pools
        for (Pool pl : pools) {
            if (pl.isTrap) {
                p.setColor(Color.rgb(150,90,30)); p.setAlpha(180);
                c.drawCircle(pl.x, pl.y, pl.r, p);
                p.setColor(Color.YELLOW); p.setAlpha(100);
                c.drawCircle(pl.x, pl.y, pl.r*0.6f, p);
            } else {
                p.setColor(Color.rgb(255,80,20)); p.setAlpha(150);
                p.setMaskFilter(new BlurMaskFilter(15, BlurMaskFilter.Blur.NORMAL));
                c.drawCircle(pl.x, pl.y, pl.r, p);
                p.setMaskFilter(null);
                p.setColor(Color.YELLOW); p.setAlpha(180);
                c.drawCircle(pl.x, pl.y, pl.r*0.7f, p);
            }
        }
        // Drops
        for (Drop d : drops) drawDrop(c, d);
        // Enemies
        for (Enemy e : enemies) drawEnemy(c, e);
        // Companions
        for (Companion comp : companions) drawCompanion(c, comp);
        // Hero
        drawHero(c);
        // Projectiles
        for (Proj pr : projs) {
            p.setColor(pr.color); p.setAlpha(150);
            p.setMaskFilter(new BlurMaskFilter(10, BlurMaskFilter.Blur.NORMAL));
            c.drawCircle(pr.x, pr.y, 14, p);
            p.setMaskFilter(null);
            p.setColor(Color.WHITE);
            c.drawCircle(pr.x, pr.y, 5, p);
        }
        // Particles
        for (Part pa : parts) {
            float a = pa.life/pa.maxLife;
            p.setColor(pa.color); p.setAlpha((int)(255*a));
            c.drawCircle(pa.x, pa.y, 4*a+2, p);
        }
        // Floating numbers
        for (FNum f : fnums) {
            tp.setTextSize(f.big ? 50 : 30);
            tp.setColor(f.color);
            tp.setFakeBoldText(true);
            float alpha = Math.min(1, f.life*2);
            tp.setAlpha((int)(255*alpha));
            c.drawText(f.text, f.x, f.y, tp);
            tp.setAlpha(255);
        }
        c.restore();

        drawHud(c);
        drawAbilityBar(c);
    }

    void drawHero(Canvas c) {
        if (hero == null) return;
        p.setColor(hero.color); p.setAlpha(60);
        p.setMaskFilter(new BlurMaskFilter(30, BlurMaskFilter.Blur.NORMAL));
        c.drawCircle(hero.x, hero.y, 45, p);
        p.setMaskFilter(null);
        if (hero.evadeTimer > 0) { p.setColor(Color.CYAN); p.setAlpha(80); c.drawCircle(hero.x, hero.y, 55, p); p.setAlpha(255); }
        if (hero.rallyTimer > 0) { p.setColor(Color.GREEN); p.setAlpha(80); c.drawCircle(hero.x, hero.y, 50, p); p.setAlpha(255); }
        p.setColor(hero.color);
        c.drawCircle(hero.x, hero.y, 28, p);
        p.setColor(Color.WHITE); p.setAlpha(110);
        c.drawCircle(hero.x-8, hero.y-8, 10, p);
        p.setAlpha(255);
        drawEquipment(c, hero);
        drawBar(c, hero.x-32, hero.y-62, 64, 10, hero.hp/hero.maxHp, Color.GREEN);
    }

    void drawEquipment(Canvas c, Hero h) {
        float ang = (float)Math.atan2(h.ty-h.y, h.tx-h.x);
        if (h.equip[SLOT_WEAPON] != null) {
            Item w = h.equip[SLOT_WEAPON];
            p.setColor(w.rarityColor()); p.setStrokeWidth(6); p.setStyle(Paint.Style.STROKE);
            float ex = h.x+(float)Math.cos(ang)*40, ey = h.y+(float)Math.sin(ang)*40;
            c.drawLine(h.x, h.y, ex, ey, p);
            p.setStyle(Paint.Style.FILL);
        }
        if (h.equip[SLOT_HELM] != null) {
            p.setColor(h.equip[SLOT_HELM].rarityColor()); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(4);
            c.drawArc(new RectF(h.x-20, h.y-30, h.x+20, h.y-5), 180, 180, false, p);
            p.setStyle(Paint.Style.FILL);
        }
        if (h.equip[SLOT_CHEST] != null) {
            p.setColor(h.equip[SLOT_CHEST].rarityColor()); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3);
            c.drawCircle(h.x, h.y, 26, p);
            p.setStyle(Paint.Style.FILL);
        }
        if (h.equip[SLOT_BOOTS] != null) {
            p.setColor(h.equip[SLOT_BOOTS].rarityColor());
            c.drawRect(h.x-18, h.y+20, h.x-8, h.y+30, p);
            c.drawRect(h.x+8, h.y+20, h.x+18, h.y+30, p);
        }
        if (h.equip[SLOT_RING] != null) {
            p.setColor(h.equip[SLOT_RING].rarityColor());
            c.drawCircle(h.x+25, h.y-5, 5, p);
        }
        if (h.equip[SLOT_AMULET] != null) {
            p.setColor(h.equip[SLOT_AMULET].rarityColor());
            c.drawCircle(h.x, h.y+8, 4, p);
        }
    }

    void drawEnemy(Canvas c, Enemy e) {
        if (e.isBoss) {
            p.setColor(e.color); p.setAlpha(80);
            p.setMaskFilter(new BlurMaskFilter(35, BlurMaskFilter.Blur.NORMAL));
            c.drawCircle(e.x, e.y, e.r+30, p);
            p.setMaskFilter(null); p.setAlpha(255);
        }
        p.setColor(e.flash > 0 ? Color.WHITE : e.color);
        c.drawCircle(e.x, e.y, e.r, p);
        p.setColor(Color.WHITE); p.setAlpha(90);
        c.drawCircle(e.x-e.r*0.3f, e.y-e.r*0.3f, e.r*0.28f, p);
        p.setAlpha(255);
        p.setColor(Color.BLACK);
        c.drawCircle(e.x-8, e.y-4, 3, p);
        c.drawCircle(e.x+8, e.y-4, 3, p);
        drawBar(c, e.x-e.r, e.y-e.r-18, e.r*2, 8, e.hp/e.maxHp, e.isBoss ? Color.MAGENTA : Color.RED);
        if (e.isBoss) {
            tp.setTextSize(24); tp.setColor(Color.RED); tp.setFakeBoldText(true);
            c.drawText("BOSS", e.x, e.y-e.r-28, tp);
        }
    }

    void drawCompanion(Canvas c, Companion comp) {
        p.setColor(comp.color);
        c.drawCircle(comp.x, comp.y, 18, p);
        p.setColor(Color.WHITE); p.setAlpha(100);
        c.drawCircle(comp.x-5, comp.y-5, 6, p);
        p.setAlpha(255);
        drawBar(c, comp.x-20, comp.y-32, 40, 6, comp.hp/comp.maxHp, Color.CYAN);
    }

    void drawDrop(Canvas c, Drop d) {
        Paint beam = new Paint();
        beam.setShader(new LinearGradient(d.x, d.y-200, d.x, d.y,
                Color.argb(0,255,255,255),
                Color.argb(120, Color.red(d.item.rarityColor()), Color.green(d.item.rarityColor()), Color.blue(d.item.rarityColor())),
                Shader.TileMode.CLAMP));
        c.drawRect(d.x-12, d.y-200, d.x+12, d.y, beam);
        drawItemIcon(c, d.x, d.y-20, 24, d.item);
        tp.setTextSize(20); tp.setColor(d.item.rarityColor()); tp.setFakeBoldText(true);
        c.drawText(d.item.name, d.x, d.y+30, tp);
    }

    void drawItemIcon(Canvas c, float cx, float cy, float r, Item it) {
        p.setColor(it.rarityColor()); p.setAlpha(80);
        c.drawCircle(cx, cy, r+4, p);
        p.setAlpha(255);
        switch (it.slot) {
            case SLOT_WEAPON:
                p.setColor(Color.LTGRAY); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(4);
                c.drawLine(cx-r*0.6f, cy+r*0.6f, cx+r*0.6f, cy-r*0.6f, p);
                p.setStyle(Paint.Style.FILL); break;
            case SLOT_HELM:
                p.setColor(Color.LTGRAY);
                c.drawArc(new RectF(cx-r*0.7f, cy-r*0.5f, cx+r*0.7f, cy+r*0.5f), 180, 180, true, p);
                break;
            case SLOT_CHEST:
                p.setColor(Color.LTGRAY);
                c.drawRoundRect(new RectF(cx-r*0.6f, cy-r*0.7f, cx+r*0.6f, cy+r*0.7f), 6, 6, p);
                break;
            case SLOT_BOOTS:
                p.setColor(Color.LTGRAY);
                c.drawRect(cx-r*0.5f, cy, cx-r*0.1f, cy+r*0.6f, p);
                c.drawRect(cx+r*0.1f, cy, cx+r*0.5f, cy+r*0.6f, p);
                break;
            case SLOT_RING:
                p.setColor(Color.LTGRAY); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(4);
                c.drawCircle(cx, cy, r*0.5f, p);
                p.setStyle(Paint.Style.FILL); break;
            case SLOT_AMULET:
                p.setColor(Color.LTGRAY); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3);
                c.drawCircle(cx, cy-r*0.2f, r*0.3f, p);
                c.drawLine(cx, cy-r*0.8f, cx, cy-r*0.5f, p);
                p.setStyle(Paint.Style.FILL); break;
        }
        p.setColor(it.rarityColor());
        c.drawCircle(cx+r*0.5f, cy+r*0.5f, 4, p);
    }

    void drawBar(Canvas c, float x, float y, float w, float h, float pct, int color) {
        p.setColor(Color.rgb(30,0,0));
        c.drawRect(x, y, x+w, y+h, p);
        p.setColor(color);
        c.drawRect(x, y, x+w*Math.max(0,Math.min(1,pct)), y+h, p);
    }

    void drawHud(Canvas c) {
        p.setColor(Color.argb(180,0,0,0));
        c.drawRect(0,0,W,130,p);
        tp.setTextSize(30); tp.setColor(Color.WHITE); tp.setFakeBoldText(true);
        tp.setTextAlign(Paint.Align.LEFT);
        c.drawText("HP "+(int)hero.hp+"/"+(int)hero.maxHp, 20, 45, tp);
        c.drawText("Lv "+hero.level, 20, 90, tp);
        tp.setTextAlign(Paint.Align.RIGHT);
        c.drawText("Gold "+gold, W-20, 45, tp);
        c.drawText("Wave "+wave+"/3", W-20, 90, tp);
        tp.setTextAlign(Paint.Align.CENTER);
        // XP bar
        p.setColor(Color.rgb(30,30,50));
        c.drawRect(0, 130, W, 145, p);
        p.setColor(Color.rgb(100,200,255));
        c.drawRect(0, 130, W*(hero.xp/(float)hero.xpNeed), 145, p);
        // Return
        drawButton(c, W-80, 60, 120, 70, "EXIT", Color.rgb(120,60,60));
    }

    void drawAbilityBar(Canvas c) {
        if (hero == null) return;
        float bh = 130;
        float by = H - bh/2 - 20;
        float bw = (W - 80) / 3f;
        for (int i=0;i<3;i++) {
            Ability a = hero.abilities[i];
            float cx = 40 + bw/2 + i*bw;
            boolean ready = a.timer <= 0;
            // Button bg
            p.setColor(ready ? a.color : Color.rgb(60,60,60));
            c.drawRoundRect(new RectF(cx-bw/2+10, by-50, cx+bw/2-10, by+50), 15, 15, p);
            // Cooldown overlay
            if (!ready) {
                float pct = a.timer / a.cooldown;
                p.setColor(Color.argb(180, 0,0,0));
                c.drawRect(cx-bw/2+10, by-50, cx-bw/2+10 + (bw-20)*(1-pct), by+50, p);
            }
            // Pulse when ready
            if (ready) {
                p.setColor(a.color); p.setAlpha((int)(60+40*(float)Math.sin(time*5)));
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(4);
                c.drawRoundRect(new RectF(cx-bw/2+10, by-50, cx+bw/2-10, by+50), 15, 15, p);
                p.setStyle(Paint.Style.FILL); p.setAlpha(255);
            }
            tp.setTextSize(28); tp.setColor(Color.WHITE); tp.setFakeBoldText(true);
            c.drawText(a.name, cx, by-10, tp);
            tp.setTextSize(20);
            if (!ready) c.drawText((int)a.timer + "s", cx, by+30, tp);
            else c.drawText("READY", cx, by+30, tp);
        }
    }

    void drawInventory(Canvas c) {
        c.drawColor(Color.rgb(20,15,30));
        tp.setTextSize(H*0.045f); tp.setColor(Color.rgb(255,210,110)); tp.setFakeBoldText(true);
        c.drawText("INVENTORY", W/2f, 100, tp);
        tp.setTextSize(28); tp.setColor(Color.WHITE); tp.setTextAlign(Paint.Align.LEFT);
        c.drawText("Equipped:", 40, 180, tp);
        String[] slotNames = {"Weapon","Helm","Chest","Boots","Ring","Amulet"};
        for (int i=0;i<6;i++) {
            float cy = 230 + i*110;
            p.setColor(Color.rgb(50,40,70));
            c.drawRoundRect(new RectF(40, cy-40, 220, cy+40), 8, 8, p);
            if (hero.equip[i] != null) {
                p.setColor(hero.equip[i].rarityColor());
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3);
                c.drawRoundRect(new RectF(40, cy-40, 220, cy+40), 8, 8, p);
                p.setStyle(Paint.Style.FILL);
                drawItemIcon(c, 130, cy, 26, hero.equip[i]);
                tp.setTextSize(20); tp.setColor(hero.equip[i].rarityColor()); tp.setFakeBoldText(true);
                tp.setTextAlign(Paint.Align.LEFT);
                c.drawText(hero.equip[i].name, 240, cy, tp);
                if (!hero.equip[i].affixes.isEmpty()) {
                    tp.setTextSize(16); tp.setColor(Color.LTGRAY); tp.setFakeBoldText(false);
                    c.drawText(hero.equip[i].affixes.get(0), 240, cy+25, tp);
                }
            } else {
                tp.setTextSize(20); tp.setColor(Color.GRAY); tp.setFakeBoldText(false);
                tp.setTextAlign(Paint.Align.CENTER);
                c.drawText("("+slotNames[i]+")", 130, cy+5, tp);
            }
        }
        tp.setTextSize(28); tp.setColor(Color.WHITE); tp.setTextAlign(Paint.Align.LEFT);
        c.drawText("Bag ("+bag.size()+"/30):", 40, 950, tp);
        for (int i=0;i<bag.size() && i<15;i++) {
            Item it = bag.get(i);
            float cx = 60 + (i%5)*200;
            float cy = 1050 + (i/5)*200;
            p.setColor(Color.rgb(50,40,70));
            c.drawRoundRect(new RectF(cx, cy-40, cx+180, cy+140), 8, 8, p);
            p.setColor(it.rarityColor());
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3);
            c.drawRoundRect(new RectF(cx, cy-40, cx+180, cy+140), 8, 8, p);
            p.setStyle(Paint.Style.FILL);
            drawItemIcon(c, cx+90, cy+20, 35, it);
            tp.setTextSize(18); tp.setColor(it.rarityColor()); tp.setFakeBoldText(true);
            tp.setTextAlign(Paint.Align.CENTER);
            c.drawText(it.name, cx+90, cy+90, tp);
            tp.setTextSize(14); tp.setColor(Color.LTGRAY); tp.setFakeBoldText(false);
            c.drawText(it.stats, cx+90, cy+115, tp);
        }
        drawButton(c, W/2f, H-80, W*0.5f, 90, "CLOSE", Color.rgb(100,100,100));
    }

    void drawTalents(Canvas c) {
        c.drawColor(Color.rgb(25,15,35));
        tp.setTextSize(H*0.045f); tp.setColor(Color.rgb(180,130,255)); tp.setFakeBoldText(true);
        c.drawText("TALENTS", W/2f, 100, tp);
        tp.setTextSize(30); tp.setColor(Color.rgb(255,220,100)); tp.setFakeBoldText(false);
        c.drawText("Points: "+hero.talentPoints+"  Gold: "+gold, W/2f, 160, tp);
        for (int i=0;i<talents.size();i++) {
            Talent t = talents.get(i);
            float cy = 240 + i*120;
            int bg = t.rank >= t.maxRank ? Color.rgb(60,60,60) : Color.rgb(90,60,140);
            drawButton(c, W/2f, cy, W*0.85f, 100, t.name+" ["+t.rank+"/"+t.maxRank+"] - "+t.cost+"g", bg);
            tp.setTextSize(20); tp.setColor(Color.LTGRAY); tp.setFakeBoldText(false);
            c.drawText("+"+(t.value*(int)t.value==t.value?(int)t.value:t.value)+" "+t.stat, W/2f, cy+30, tp);
        }
        drawButton(c, W/2f, H-80, W*0.5f, 90, "BACK", Color.rgb(100,100,100));
    }

    void drawSmith(Canvas c) {
        c.drawColor(Color.rgb(35,20,10));
        tp.setTextSize(H*0.045f); tp.setColor(Color.rgb(255,180,100)); tp.setFakeBoldText(true);
        c.drawText("BLACKSMITH", W/2f, 100, tp);
        tp.setTextSize(30); tp.setColor(Color.rgb(255,220,100)); tp.setFakeBoldText(false);
        c.drawText("Gold: "+gold, W/2f, 160, tp);
        c.drawText("DMG: "+(int)hero.dmg+"  Crit: "+(int)(hero.crit*100)+"%", W/2f, 210, tp);
        drawButton(c, W/2f, 360, W*0.75f, 130, "UPGRADE WEAPON (+5 dmg)", Color.rgb(200,100,50));
        tp.setTextSize(24); tp.setColor(Color.LTGRAY);
        c.drawText("100 gold", W/2f, 470, tp);
        drawButton(c, W/2f, 600, W*0.75f, 130, "ENCHANT (+3% crit)", Color.rgb(180,60,180));
        tp.setTextSize(24);
        c.drawText("200 gold", W/2f, 710, tp);
        drawButton(c, W/2f, H-80, W*0.5f, 90, "BACK", Color.rgb(100,100,100));
    }

    void drawJeweler(Canvas c) {
        c.drawColor(Color.rgb(20,25,40));
        tp.setTextSize(H*0.045f); tp.setColor(Color.rgb(150,200,255)); tp.setFakeBoldText(true);
        c.drawText("JEWELER", W/2f, 100, tp);
        tp.setTextSize(30); tp.setColor(Color.rgb(255,220,100)); tp.setFakeBoldText(false);
        c.drawText("Gold: "+gold, W/2f, 160, tp);
        c.drawText("HP: "+(int)hero.maxHp+"  Regen: "+(int)hero.regen, W/2f, 210, tp);
        drawButton(c, W/2f, 360, W*0.75f, 130, "ADD RUBY (+30 HP)", Color.rgb(200,60,100));
        tp.setTextSize(24); tp.setColor(Color.LTGRAY);
        c.drawText("120 gold", W/2f, 470, tp);
        drawButton(c, W/2f, 600, W*0.75f, 130, "ADD SAPPHIRE (+2 regen)", Color.rgb(60,130,220));
        tp.setTextSize(24);
        c.drawText("150 gold", W/2f, 710, tp);
        drawButton(c, W/2f, H-80, W*0.5f, 90, "BACK", Color.rgb(100,100,100));
    }

    void drawTavern(Canvas c) {
        c.drawColor(Color.rgb(35,25,20));
        tp.setTextSize(H*0.045f); tp.setColor(Color.rgb(255,200,120)); tp.setFakeBoldText(true);
        c.drawText("TAVERN", W/2f, 100, tp);
        tp.setTextSize(30); tp.setColor(Color.rgb(255,220,100)); tp.setFakeBoldText(false);
        c.drawText("Gold: "+gold+"  Companions: "+companions.size()+"/3", W/2f, 160, tp);
        String[] names = {"Warrior","Mage","Healer"};
        int[] costs = {150,200,180};
        int[] colors = {Color.rgb(200,80,80),Color.rgb(80,140,220),Color.rgb(80,200,120)};
        for (int i=0;i<3;i++) {
            float cy = 280 + i*140;
            drawButton(c, W/2f, cy, W*0.72f, 110, names[i]+" - "+costs[i]+"g", colors[i]);
        }
        drawButton(c, W/2f, H-80, W*0.5f, 90, "BACK", Color.rgb(100,100,100));
    }

    void drawDead(Canvas c) {
        c.drawColor(Color.rgb(30,0,0));
        tp.setTextSize(H*0.09f); tp.setColor(Color.RED); tp.setFakeBoldText(true);
        tp.setShadowLayer(15,0,0,Color.rgb(255,100,0));
        c.drawText("YOU DIED", W/2f, H*0.4f, tp);
        tp.clearShadowLayer();
        tp.setTextSize(H*0.035f); tp.setColor(Color.WHITE); tp.setFakeBoldText(false);
        c.drawText("Kills: "+kills, W/2f, H*0.55f, tp);
        c.drawText("Gold: "+gold, W/2f, H*0.60f, tp);
        c.drawText("Level: "+hero.level, W/2f, H*0.65f, tp);
        drawButton(c, W/2f, H*0.78f, W*0.6f, 110, "CONTINUE", Color.rgb(100,200,100));
    }

    void drawButton(Canvas c, float cx, float cy, float w, float h, String label, int color) {
        p.setColor(Color.argb(120,0,0,0));
        c.drawRoundRect(new RectF(cx-w/2+4, cy-h/2+4, cx+w/2+4, cy+h/2+4), 15, 15, p);
        p.setColor(color);
        c.drawRoundRect(new RectF(cx-w/2, cy-h/2, cx+w/2, cy+h/2), 15, 15, p);
        p.setColor(Color.argb(70,255,255,255));
        c.drawRoundRect(new RectF(cx-w/2, cy-h/2, cx+w/2, cy-h/4), 15, 15, p);
        tp.setTextSize(h*0.4f); tp.setColor(Color.WHITE); tp.setFakeBoldText(true);
        tp.setShadowLayer(3,2,2,Color.BLACK);
        c.drawText(label, cx, cy+h*0.14f, tp);
        tp.clearShadowLayer();
    }

    // ===== INPUT =====
    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_DOWN) {
            handleTap(ev.getX(), ev.getY());
            return true;
        }
        return super.onTouchEvent(ev);
    }

    void handleTap(float x, float y) {
        switch (scene) {
            case SCENE_MENU:
                if (hero != null && y > H*0.65f && y < H*0.80f) { scene = SCENE_CITY; sound.play("click"); return; }
                if (y > H*0.80f && y < H*0.93f) { hero = null; scene = SCENE_CLASS; sound.play("click"); return; }
                break;
            case SCENE_CLASS:
                for (int i=0;i<4;i++) {
                    float cy = H*0.28f + i*H*0.145f;
                    if (y > cy-H*0.06f && y < cy+H*0.06f) { selectedClass = i; scene = SCENE_SPEC; sound.play("click"); return; }
                }
                break;
            case SCENE_SPEC:
                for (int i=0;i<3;i++) {
                    float cy = H*0.28f + i*H*0.19f;
                    if (y > cy-H*0.06f && y < cy+H*0.06f) { selectedSpec = i; createHero(); sound.play("levelup"); return; }
                }
                break;
            case SCENE_CITY: handleCityTap(x, y); break;
            case SCENE_DUNGEON: handleDungeonTap(x, y); break;
            case SCENE_INV: handleInvTap(x, y); break;
            case SCENE_TALENTS:
                for (int i=0;i<talents.size();i++) {
                    float cy = 240 + i*120;
                    if (y > cy-50 && y < cy+50) { buyTalent(i); return; }
                }
                if (y > H-125 && y < H-35) scene = SCENE_CITY;
                break;
            case SCENE_SMITH:
                if (y > 295 && y < 425 && gold >= 100) { gold -= 100; hero.dmg += 5; sound.play("levelup"); }
                else if (y > 535 && y < 665 && gold >= 200) { gold -= 200; hero.crit += 0.03f; sound.play("levelup"); }
                else if (y > H-125) scene = SCENE_CITY;
                break;
            case SCENE_JEWELER:
                if (y > 295 && y < 425 && gold >= 120) { gold -= 120; hero.maxHp += 30; hero.hp += 30; sound.play("levelup"); }
                else if (y > 535 && y < 665 && gold >= 150) { gold -= 150; hero.regen += 2; sound.play("levelup"); }
                else if (y > H-125) scene = SCENE_CITY;
                break;
            case SCENE_TAVERN:
                for (int i=0;i<3;i++) {
                    float cy = 280 + i*140;
                    if (y > cy-55 && y < cy+55) { hireCompanion(i); return; }
                }
                if (y > H-125) scene = SCENE_CITY;
                break;
            case SCENE_DEAD:
                if (y > H*0.72f && y < H*0.85f) { reset(); scene = SCENE_MENU; }
                break;
        }
    }

    void handleCityTap(float x, float y) {
        float sy = H*0.20f, step = H*0.095f;
        for (int i=0;i<portals.size();i++) {
            float cy = sy + i*step;
            if (y > cy-step/2 && y < cy+step/2) { startDungeon(i); return; }
        }
        if (y > H-230 && y < H-130) {
            if (x < W*0.37f) scene = SCENE_INV;
            else if (x < W*0.67f) scene = SCENE_TALENTS;
            else scene = SCENE_SMITH;
            return;
        }
        if (y > H-105 && y < H-15) {
            if (x < W/2f) scene = SCENE_JEWELER;
            else scene = SCENE_TAVERN;
        }
    }

    void handleDungeonTap(float x, float y) {
        // Exit
        if (x > W-140 && y < 100) { scene = SCENE_CITY; saveGame(); return; }
        // Ability bar
        if (y > H - 170) {
            float bw = (W - 80) / 3f;
            int idx = (int)((x - 40) / bw);
            if (idx >= 0 && idx < 3) { useAbility(idx); return; }
        }
        // Pickup
        for (int i=drops.size()-1;i>=0;i--) {
            Drop d = drops.get(i);
            if (Math.abs(d.x-(x+camX)) < 80 && Math.abs(d.y-(y+camY)) < 80) {
                pickupDrop(d);
                return;
            }
        }
        // Move
        if (hero != null) {
            hero.tx = clamp(x+camX, 40, WORLD_W-40);
            hero.ty = clamp(y+camY, 40, WORLD_H-40);
        }
    }

    void handleInvTap(float x, float y) {
        if (y > H-125 && y < H-35) { scene = SCENE_CITY; return; }
        for (int i=0;i<6;i++) {
            float cy = 230 + i*110;
            if (x > 40 && x < 220 && y > cy-40 && y < cy+40) { unequipItem(i); return; }
        }
        for (int i=0;i<bag.size() && i<15;i++) {
            float cx = 60 + (i%5)*200;
            float cy = 1050 + (i/5)*200;
            if (x > cx && x < cx+180 && y > cy-40 && y < cy+140) { equipItem(bag.get(i)); return; }
        }
    }

    void hireCompanion(int idx) {
        if (companions.size() >= 3) return;
        int[] costs = {150,200,180};
        if (gold < costs[idx]) return;
        gold -= costs[idx];
        Companion c = new Companion();
        c.x = hero.x+60; c.y = hero.y;
        switch (idx) {
            case 0: c.maxHp=c.hp=150; c.dmg=12; c.speed=200; c.atkSpeed=0.8f; c.color=Color.rgb(200,80,80); c.name="Warrior"; break;
            case 1: c.maxHp=c.hp=80; c.dmg=18; c.speed=180; c.atkSpeed=0.6f; c.color=Color.rgb(80,140,220); c.name="Mage"; break;
            case 2: c.maxHp=c.hp=100; c.dmg=8; c.speed=220; c.atkSpeed=0.5f; c.color=Color.rgb(80,200,120); c.name="Healer"; c.heal=8; break;
        }
        c.atkCd = 0; c.healCd = 0; c.temporary = false;
        companions.add(c);
        sound.play("coin");
    }

    void reset() {
        hero = null; gold = 0; kills = 0;
        enemies.clear(); projs.clear(); parts.clear(); drops.clear(); companions.clear(); pools.clear();
        prefs.edit().clear().apply();
    }
    float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    // ===== SAVE/LOAD =====
    void saveGame() {
        if (hero == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("classId", hero.classId);
            o.put("spec", hero.spec);
            o.put("level", hero.level);
            o.put("xp", hero.xp);
            o.put("xpNeed", hero.xpNeed);
            o.put("talentPoints", hero.talentPoints);
            o.put("gold", gold);
            o.put("kills", kills);
            // Hero stats (rebuild from equipment)
            JSONObject hs = new JSONObject();
            hs.put("maxHp", hero.maxHp);
            hs.put("dmg", hero.dmg);
            hs.put("regen", hero.regen);
            hs.put("speed", hero.speed);
            hs.put("crit", hero.crit);
            hs.put("atkSpeed", hero.atkSpeed);
            hs.put("armor", hero.armor);
            hs.put("goldMult", hero.goldMult);
            o.put("hero", hs);
            // Equipment
            JSONArray eq = new JSONArray();
            for (Item it : hero.equip) {
                if (it == null) eq.put(JSONObject.NULL);
                else eq.put(itemToJson(it));
            }
            o.put("equip", eq);
            // Bag
            JSONArray ba = new JSONArray();
            for (Item it : bag) ba.put(itemToJson(it));
            o.put("bag", ba);
            // Talents ranks
            JSONArray tr = new JSONArray();
            for (Talent t : talents) tr.put(t.rank);
            o.put("talents", tr);
            prefs.edit().putString("save", o.toString()).apply();
        } catch (Exception e) {}
    }

    JSONObject itemToJson(Item it) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("name", it.name);
        o.put("stats", it.stats);
        o.put("slot", it.slot);
        o.put("rarity", it.rarity);
        o.put("hp", it.hp);
        o.put("dmg", it.dmg);
        o.put("crit", it.crit);
        o.put("speed", it.speed);
        o.put("regen", it.regen);
        o.put("armor", it.armor);
        o.put("lifesteal", it.lifesteal);
        o.put("chain", it.chain);
        JSONArray af = new JSONArray();
        for (String a : it.affixes) af.put(a);
        o.put("affixes", af);
        return o;
    }

    Item itemFromJson(JSONObject o) throws JSONException {
        Item it = new Item();
        it.name = o.getString("name");
        it.stats = o.getString("stats");
        it.slot = o.getInt("slot");
        it.rarity = o.getInt("rarity");
        it.hp = (float)o.getDouble("hp");
        it.dmg = (float)o.getDouble("dmg");
        it.crit = (float)o.getDouble("crit");
        it.speed = (float)o.getDouble("speed");
        it.regen = (float)o.getDouble("regen");
        it.armor = (float)o.getDouble("armor");
        it.lifesteal = (float)o.getDouble("lifesteal");
        it.chain = (float)o.getDouble("chain");
        JSONArray af = o.getJSONArray("affixes");
        for (int i=0;i<af.length();i++) it.affixes.add(af.getString(i));
        return it;
    }

    void loadGame() {
        String s = prefs.getString("save", null);
        if (s == null) return;
        try {
            JSONObject o = new JSONObject(s);
            Hero h = new Hero(o.getInt("classId"), o.getInt("spec"));
            h.level = o.getInt("level");
            h.xp = o.getInt("xp");
            h.xpNeed = o.getInt("xpNeed");
            h.talentPoints = o.getInt("talentPoints");
            JSONObject hs = o.getJSONObject("hero");
            h.maxHp = (float)hs.getDouble("maxHp");
            h.dmg = (float)hs.getDouble("dmg");
            h.regen = (float)hs.getDouble("regen");
            h.speed = (float)hs.getDouble("speed");
            h.crit = (float)hs.getDouble("crit");
            h.atkSpeed = (float)hs.getDouble("atkSpeed");
            h.armor = (float)hs.getDouble("armor");
            h.goldMult = (float)hs.getDouble("goldMult");
            h.hp = h.maxHp;
            h.x = 540; h.y = 960; h.tx = h.x; h.ty = h.y;
            JSONArray eq = o.getJSONArray("equip");
            for (int i=0;i<eq.length() && i<6;i++) {
                if (!eq.isNull(i)) {
                    h.equip[i] = itemFromJson(eq.getJSONObject(i));
                    h.applyItem(h.equip[i]);
                }
            }
            JSONArray ba = o.getJSONArray("bag");
            for (int i=0;i<ba.length();i++) bag.add(itemFromJson(ba.getJSONObject(i)));
            JSONArray tr = o.getJSONArray("talents");
            for (int i=0;i<tr.length() && i<talents.size();i++) talents.get(i).rank = tr.getInt(i);
            gold = o.getInt("gold");
            kills = o.getInt("kills");
            hero = h;
        } catch (Exception e) {}
    }

    // ===== DATA CLASSES =====
    static class Hero {
        int classId, spec;
        float x, y, tx, ty;
        float hp, maxHp, dmg, crit, atkSpeed, atkCd, speed, regen, armor, goldMult;
        float lifesteal = 0, chainChance = 0;
        float rallyTimer = 0, evadeTimer = 0;
        int color, level=1, xp=0, xpNeed=100, talentPoints=0;
        Item[] equip = new Item[6];
        Ability[] abilities = new Ability[3];

        Hero(int c, int s) {
            classId = c; spec = s;
            switch (c) {
                case C_WARRIOR: maxHp=250; dmg=16; atkSpeed=0.5f; speed=200; color=Color.rgb(200,60,60); armor=0.15f; break;
                case C_MAGE: maxHp=150; dmg=26; atkSpeed=0.7f; speed=180; color=Color.rgb(80,130,220); armor=0.05f; break;
                case C_HUNTER: maxHp=180; dmg=20; atkSpeed=0.35f; speed=240; color=Color.rgb(80,180,80); armor=0.10f; break;
                case C_NECRO: maxHp=170; dmg=22; atkSpeed=0.6f; speed=190; color=Color.rgb(140,80,200); armor=0.08f; break;
            }
            if (c==C_WARRIOR) {
                if (s==0) { dmg*=1.25f; maxHp*=0.85f; }
                else if (s==1) { maxHp*=1.4f; armor+=0.15f; dmg*=0.85f; }
                else { dmg*=1.1f; maxHp*=1.1f; atkSpeed*=0.9f; }
            } else if (c==C_MAGE) {
                if (s==0) dmg*=1.3f;
                else if (s==1) { armor+=0.1f; dmg*=1.15f; }
                else { atkSpeed*=0.85f; dmg*=1.2f; }
            } else if (c==C_HUNTER) {
                if (s==0) { crit+=0.15f; dmg*=1.15f; }
                else if (s==1) maxHp*=1.15f;
                else { speed*=1.2f; crit+=0.1f; }
            } else {
                if (s==0) dmg*=1.15f;
                else if (s==1) regen+=3;
                else { dmg*=1.2f; armor+=0.05f; }
            }
            hp = maxHp;
            regen = 1; crit = 0; atkCd = 0; goldMult = 1;
            setupAbilities();
        }

        void setupAbilities() {
            switch (classId) {
                case C_WARRIOR:
                    abilities[0] = new Ability("Whirlwind","AoE", 3f, Color.rgb(200,60,60));
                    abilities[1] = new Ability("Charge","Dash", 6f, Color.rgb(200,120,60));
                    abilities[2] = new Ability("Rally","Heal", 15f, Color.rgb(80,200,100));
                    break;
                case C_MAGE:
                    abilities[0] = new Ability("Fireball","Burst", 3f, Color.rgb(220,120,40));
                    abilities[1] = new Ability("Frost Nova","Slow", 8f, Color.rgb(80,180,220));
                    abilities[2] = new Ability("Teleport","Blink", 10f, Color.rgb(120,80,220));
                    break;
                case C_HUNTER:
                    abilities[0] = new Ability("Multi-shot","Burst", 4f, Color.rgb(100,200,100));
                    abilities[1] = new Ability("Trap","Ground", 8f, Color.rgb(180,140,60));
                    abilities[2] = new Ability("Evasion","Dodge", 15f, Color.rgb(200,200,100));
                    break;
                case C_NECRO:
                    abilities[0] = new Ability("Summon","Pet", 12f, Color.rgb(180,180,180));
                    abilities[1] = new Ability("Bone Spear","Pierce", 5f, Color.rgb(220,220,220));
                    abilities[2] = new Ability("Life Drain","Drain", 10f, Color.rgb(180,60,120));
                    break;
            }
        }

        void applyItem(Item it) {
            maxHp += it.hp; dmg += it.dmg; crit += it.crit; speed += it.speed;
            regen += it.regen; armor = Math.min(0.75f, armor + it.armor);
            lifesteal += it.lifesteal; chainChance += it.chain;
            if (hp > maxHp) hp = maxHp;
        }

        void removeItem(Item it) {
            maxHp -= it.hp; dmg -= it.dmg; crit -= it.crit; speed -= it.speed;
            regen -= it.regen; armor = Math.max(0, armor - it.armor);
            lifesteal -= it.lifesteal; chainChance -= it.chain;
            if (hp > maxHp) hp = maxHp;
        }
    }

    static class Ability {
        String name, desc;
        float cooldown, timer;
        int color;
        Ability(String n, String d, float cd, int col) { name=n; desc=d; cooldown=cd; color=col; timer=0; }
    }

    static class Enemy {
        float x, y, hp, maxHp, dmg, r, speed, atkCd, flash, spellCd, chargeCd, chargeVx, chargeVy, chargeTime, slowTimer;
        int type, gold, color, bossType;
        boolean isBoss, charging;
    }

    static class Proj {
        float x, y, vx, vy, dmg, life = 3;
        int color;
        boolean hostile, crit, pierce, fromPlayer;
        Proj(float x, float y, float vx, float vy, float dmg, int color, boolean hostile, boolean crit) {
            this.x=x; this.y=y; this.vx=vx; this.vy=vy; this.dmg=dmg; this.color=color;
            this.hostile=hostile; this.crit=crit; this.fromPlayer = !hostile;
        }
    }

    static class Part { float x, y, vx, vy, life, maxLife; int color; }

    static class Pool {
        float x, y, r, maxR, dmg, life = 3, hitCd = 0.5f;
        boolean isTrap;
    }

    static class Drop { float x, y; Item item; }

    static class Companion {
        float x, y, hp, maxHp, dmg, speed, atkSpeed, atkCd, heal, healCd = 0, life = 0;
        int color;
        String name;
        boolean temporary;
    }

    static class Portal { String name; int color, tier; Portal(String n, int c, int t){name=n;color=c;tier=t;} }
    static class Room { float x, y, w, h, cx, cy; }
    static class Corridor { float x, y, w, h; }

    static class Talent {
        String name, stat; float value; int rank, maxRank, cost;
        Talent(String n, String s, float v, int m, int c){name=n;stat=s;value=v;maxRank=m;cost=c;}
    }

    static class FNum {
        float x, y, life = 1.2f;
        String text;
        int color;
        boolean big;
        FNum(float x, float y, float val, boolean crit, boolean hostile) { this(x,y,val,crit,hostile,false); }
        FNum(float x, float y, float val, boolean crit, boolean hostile, boolean txt) {
            this.x=x; this.y=y;
            this.text = "-"+(int)val;
            this.color = hostile ? Color.RED : (crit ? Color.YELLOW : Color.WHITE);
            this.big = crit;
        }
        FNum(float x, float y, String txt, boolean crit, boolean hostile, boolean isText) {
            this.x=x; this.y=y; this.text=txt; this.color=Color.GREEN; this.big=true;
        }
    }

    static class Item {
        String name, stats;
        int slot, rarity;
        float hp, dmg, crit, speed, regen, armor;
        float lifesteal = 0, chain = 0;
        List<String> affixes = new ArrayList<>();

        int rarityColor() {
            switch (rarity) {
                case R_COMMON: return Color.rgb(200,200,200);
                case R_MAGIC: return Color.rgb(100,150,255);
                case R_RARE: return Color.rgb(255,220,100);
                case R_LEGEND: return Color.rgb(255,130,50);
            }
            return Color.WHITE;
        }

        static Item generate(Random rng, int tier, int classId) {
            Item it = new Item();
            it.slot = rng.nextInt(6);
            float rr = rng.nextFloat();
            it.rarity = rr < 0.05f+tier*0.02f ? R_LEGEND :
                        rr < 0.15f+tier*0.05f ? R_RARE :
                        rr < 0.4f ? R_MAGIC : R_COMMON;
            float s = 1 + tier*0.4f;
            String[] wn = {"Rusty Blade","Iron Sword","Steel Blade","Runed Weapon","Dragonfang","Soulreaper"};
            String[] hn = {"Cloth Cap","Leather Helm","Iron Helm","Steel Helm","Crown","Demon Mask"};
            String[] cn = {"Tunic","Leather Armor","Chainmail","Plate","Dragonhide","Runic Armor"};
            String[] bn = {"Sandals","Leather Boots","Iron Greaves","Steel Boots","Winged Boots","Hellwalkers"};
            String[] rn = {"Simple Ring","Silver Ring","Gold Ring","Jeweled Ring","Seal of Power","Signet of Kings"};
            String[] an = {"Wooden Charm","Silver Pendant","Gold Amulet","Jeweled Amulet","Heart of Fire","Soulstone"};
            int ni = Math.min(5, tier + (it.rarity >= R_RARE ? 1 : 0));
            switch (it.slot) {
                case SLOT_WEAPON: it.name=wn[ni]; it.dmg=(8+rng.nextInt(10))*s; break;
                case SLOT_HELM: it.name=hn[ni]; it.hp=(20+rng.nextInt(20))*s; it.armor=0.03f*s; break;
                case SLOT_CHEST: it.name=cn[ni]; it.hp=(40+rng.nextInt(30))*s; it.armor=0.05f*s; break;
                case SLOT_BOOTS: it.name=bn[ni]; it.speed=10+rng.nextInt(20); it.armor=0.02f*s; break;
                case SLOT_RING: it.name=rn[ni]; it.dmg=(3+rng.nextInt(5))*s; it.crit=0.02f*s; break;
                case SLOT_AMULET: it.name=an[ni]; it.hp=(15+rng.nextInt(15))*s; it.regen=1+rng.nextInt(2); break;
            }
            if (it.rarity >= R_MAGIC) { it.dmg*=1.2f; it.hp*=1.2f; }
            if (it.rarity >= R_RARE) { it.dmg*=1.25f; it.hp*=1.25f; it.crit+=0.02f; }
            if (it.rarity == R_LEGEND) { it.dmg*=1.3f; it.hp*=1.3f; it.regen+=2; }
            // Affixes
            int numAffixes = it.rarity == R_COMMON ? 0 : it.rarity == R_MAGIC ? 1 : it.rarity == R_RARE ? 2 : 3;
            String[] affixPool = {"of the Bear","of Fury","of Speed","of the Titan","of Flames","of Storms","of the Vampire"};
            for (int i=0;i<numAffixes;i++) {
                String af = affixPool[rng.nextInt(affixPool.length)];
                if (it.affixes.contains(af)) continue;
                it.affixes.add(af);
                switch (af) {
                    case "of the Bear": it.hp += 30*s; break;
                    case "of Fury": it.dmg += 5*s; break;
                    case "of Speed": it.speed += 15; break;
                    case "of the Titan": it.armor += 0.03f; break;
                    case "of the Vampire": it.lifesteal += 0.05f; break;
                    case "of Storms": it.chain += 0.15f; break;
                    case "of Flames": it.dmg += 8*s; break;
                }
            }
            StringBuilder sb = new StringBuilder();
            if (it.dmg > 0) sb.append("+").append((int)it.dmg).append(" dmg ");
            if (it.hp > 0) sb.append("+").append((int)it.hp).append(" hp ");
            if (it.crit > 0) sb.append("+").append((int)(it.crit*100)).append("% crit ");
            if (it.speed > 0) sb.append("+").append((int)it.speed).append(" spd ");
            if (it.regen > 0) sb.append("+").append((int)it.regen).append(" regen ");
            if (it.armor > 0) sb.append("+").append((int)(it.armor*100)).append("% arm ");
            it.stats = sb.toString().trim();
            return it;
        }
    }

    // ===== SOUND =====
    static class SoundEngine {
        int sr = 22050;
        Map<String, short[]> sounds = new HashMap<>();
        boolean enabled = true;
        SoundEngine() {
            sounds.put("hit", tone(180, 0.08f, 0.25f));
            sounds.put("crit", tone(420, 0.12f, 0.35f));
            sounds.put("kill", tone(140, 0.15f, 0.3f));
            sounds.put("boss", tone(70, 0.4f, 0.5f));
            sounds.put("dead", arp(new int[]{400,300,200,100}, 0.12f, 0.4f));
            sounds.put("levelup", arp(new int[]{523,659,784,1047}, 0.08f, 0.4f));
            sounds.put("coin", arp(new int[]{880,1320}, 0.06f, 0.3f));
            sounds.put("portal", arp(new int[]{200,300,400,500}, 0.1f, 0.3f));
            sounds.put("click", tone(600, 0.03f, 0.2f));
            sounds.put("item", arp(new int[]{660,880,1320}, 0.05f, 0.35f));
        }
        short[] tone(int freq, float dur, float vol) {
            int n = (int)(dur*sr); short[] b = new short[n];
            for (int i=0;i<n;i++) {
                float t = i/(float)sr, env = (float)Math.exp(-4f*i/n);
                b[i] = (short)(Math.sin(2*Math.PI*freq*t)*env*vol*Short.MAX_VALUE);
            }
            return b;
        }
        short[] arp(int[] freqs, float durEach, float vol) {
            int n = (int)(durEach*freqs.length*sr);
            short[] b = new short[n];
            int spn = (int)(durEach*sr);
            for (int i=0;i<n;i++) {
                int ni = Math.min(freqs.length-1, i/spn);
                float t = (i%spn)/(float)sr, env = (float)Math.exp(-3f*(i%spn)/spn);
                b[i] = (short)(Math.sin(2*Math.PI*freqs[ni]*t)*env*vol*Short.MAX_VALUE);
            }
            return b;
        }
        void play(String name) {
            if (!enabled) return;
            final short[] d = sounds.get(name);
            if (d == null) return;
            try {
                final AudioTrack t = new AudioTrack(AudioManager.STREAM_MUSIC, sr,
                        AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                        d.length*2, AudioTrack.MODE_STATIC);
                t.write(d, 0, d.length);
                t.play();
                new Thread(() -> {
                    try { Thread.sleep((long)(d.length*1000L/sr)+100); } catch (Exception e) {}
                    try { t.stop(); t.release(); } catch (Exception e) {}
                }).start();
            } catch (Exception e) {}
        }
    }
}
