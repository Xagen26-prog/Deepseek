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
    static final int ORANGE = Color.rgb(255, 165, 0);

    Thread thread;
    volatile boolean running;
    SurfaceHolder holder;
    Context ctx;
    SharedPreferences prefs;

    int scene = SCENE_MENU;
    int selectedClass = 0, selectedSpec = 0;
    Hero hero;

    List<Enemy> enemies = new ArrayList<>();
    List<Proj> projs = new ArrayList<>();
    List<Part> parts = new ArrayList<>();
    List<Drop> drops = new ArrayList<>();
    List<Companion> companions = new ArrayList<>();
    List<Pool> pools = new ArrayList<>();
    List<Room> rooms = new ArrayList<>();
    List<Corridor> corridors = new ArrayList<>();
    List<Portal> portals = new ArrayList<>();
    List<Talent> talents = new ArrayList<>();
    List<FNum> fnums = new ArrayList<>();
    List<Item> bag = new ArrayList<>();
    List<Interactable> cityInteractables = new ArrayList<>();

    int gold = 0, kills = 0, wave = 0, dungeonTier = 0;
    int lastInteraction = -1;
    int layoutW = -1, layoutH = -1;
    float spawnTimer = 0, shake = 0, time = 0, camX = 0, camY = 0;

    SoundEngine sound;
    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    Paint overlayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    Path tmpPath = new Path();
    int W = 1080, H = 1920;
    Random rng = new Random();

    boolean joyActive = false;
    float joyCx = 0, joyCy = 0, joyDx = 0, joyDy = 0;
    static final float JOY_RADIUS = 130f;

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

    public void run() {
        long last = System.currentTimeMillis();
        while (running) {
            if (!holder.getSurface().isValid()) {
                try { Thread.sleep(16); } catch (Exception e) {}
                continue;
            }
            long now = System.currentTimeMillis();
            float dt = Math.min(0.1f, (now - last) / 1000f);
            last = now;
            try { update(dt); } catch (Exception e) { e.printStackTrace(); }
            Canvas c = holder.lockCanvas();
            if (c != null) {
                int cw = c.getWidth(), ch = c.getHeight();
                if (cw > 0 && ch > 0) { W = cw; H = ch; }
                if (W > 0 && H > 0) {
                    try { render(c); } catch (Exception e) { e.printStackTrace(); }
                }
                holder.unlockCanvasAndPost(c);
            }
        }
    }

    public void resume() {
        if (running) return;
        running = true;
        thread = new Thread(this);
        thread.start();
    }

    public void pause() {
        running = false;
        if (thread != null) {
            try { thread.join(); } catch (Exception e) {}
            thread = null;
        }
    }

    void update(float dt) {
        time += dt;
        if (shake > 0) shake -= dt * 3;

        for (int i = parts.size() - 1; i >= 0; i--) {
            Part pa = parts.get(i);
            pa.x += pa.vx * dt;
            pa.y += pa.vy * dt;
            pa.life -= dt;
            if (pa.life <= 0) parts.remove(i);
        }
        for (int i = fnums.size() - 1; i >= 0; i--) {
            FNum f = fnums.get(i);
            f.y -= 60 * dt;
            f.life -= dt;
            if (f.life <= 0) fnums.remove(i);
        }
        if (hero != null) {
            for (Ability a : hero.abilities) if (a.timer > 0) a.timer -= dt;
        }
        if (scene == SCENE_DUNGEON) updateDungeon(dt);
        else if (scene == SCENE_CITY) updateCity(dt);
    }

    boolean isWalkable(float x, float y) {
        for (Room r : rooms) {
            if (x > r.x + 20 && x < r.x + r.w - 20 && y > r.y + 20 && y < r.y + r.h - 20) return true;
        }
        for (Corridor c : corridors) {
            if (x > c.x + 14 && x < c.x + c.w - 14 && y > c.y + 14 && y < c.y + c.h - 14) return true;
        }
        return false;
    }

    void updateDungeon(float dt) {
        if (hero == null || hero.hp <= 0) {
            sound.play("dead");
            scene = SCENE_DEAD;
            return;
        }

        hero.hp = Math.min(hero.maxHp, hero.hp + hero.regen * dt);

        for (Companion c : companions) {
            if (c.heal > 0) {
                c.healCd -= dt;
                if (c.healCd <= 0) {
                    for (Companion o : companions) {
                        if (o.hp < o.maxHp) o.hp = Math.min(o.maxHp, o.hp + c.heal);
                    }
                    c.healCd = 2f;
                }
            }
        }

        float mag = (float) Math.sqrt(joyDx * joyDx + joyDy * joyDy);
        float spd = hero.speed * (hero.evadeTimer > 0 ? 1.5f : 1f);
        if (mag > 0.1f) {
            float nx = hero.x + joyDx * spd * dt;
            float ny = hero.y + joyDy * spd * dt;
            nx = clamp(nx, 40, WORLD_W - 40);
            ny = clamp(ny, 40, WORLD_H - 40);
            if (isWalkable(nx, ny)) {
                hero.x = nx;
                hero.y = ny;
            } else if (isWalkable(nx, hero.y)) {
                hero.x = nx;
            } else if (isWalkable(hero.x, ny)) {
                hero.y = ny;
            }
            hero.facing = (float) Math.atan2(joyDy, joyDx);
        } else {
            Enemy t = nearestEnemy(hero.x, hero.y);
            if (t != null) hero.facing = (float) Math.atan2(t.y - hero.y, t.x - hero.x);
        }

        hero.tx = hero.x + (float) Math.cos(hero.facing) * 100;
        hero.ty = hero.y + (float) Math.sin(hero.facing) * 100;
        if (hero.evadeTimer > 0) hero.evadeTimer -= dt;

        camX = clamp(hero.x - W / 2f, 0, Math.max(0, WORLD_W - W));
        camY = clamp(hero.y - H / 2f, 0, Math.max(0, WORLD_H - H));

        for (int i = drops.size() - 1; i >= 0; i--) {
            Drop d = drops.get(i);
            float dx = d.x - hero.x, dy = d.y - hero.y;
            if (dx * dx + dy * dy < 55 * 55) pickupDrop(d);
        }

        hero.atkCd -= dt;
        if (hero.atkCd <= 0) {
            Enemy t = nearestEnemy(hero.x, hero.y);
            if (t != null) {
                float ex = t.x - hero.x, ey = t.y - hero.y;
                float ed = (float) Math.sqrt(ex * ex + ey * ey) + 0.01f;
                boolean crit = rng.nextFloat() < hero.crit;
                float dmg = hero.dmg * (crit ? 2f : 1f);
                projs.add(new Proj(hero.x, hero.y, ex / ed * 500, ey / ed * 500, dmg, hero.color, false, crit));
                hero.atkCd = hero.atkSpeed * (hero.rallyTimer > 0 ? 0.5f : 1f);
                sound.play(crit ? "crit" : "hit");
                fnums.add(new FNum(t.x, t.y - 20, crit ? dmg * 2 : dmg, crit, false));
            }
        }
        if (hero.rallyTimer > 0) hero.rallyTimer -= dt;

        for (int i = companions.size() - 1; i >= 0; i--) {
            Companion c = companions.get(i);
            if (c.temporary) {
                c.life -= dt;
                if (c.life <= 0) {
                    companions.remove(i);
                    continue;
                }
            }
            float cdx = hero.x - c.x, cdy = hero.y - c.y;
            float cd = (float) Math.sqrt(cdx * cdx + cdy * cdy);
            if (cd > 80) {
                c.x += cdx / cd * c.speed * dt;
                c.y += cdy / cd * c.speed * dt;
            }
            c.atkCd -= dt;
            if (c.atkCd <= 0) {
                Enemy t = nearestEnemy(c.x, c.y);
                if (t != null) {
                    float ex = t.x - c.x, ey = t.y - c.y;
                    float ed = (float) Math.sqrt(ex * ex + ey * ey) + 0.01f;
                    projs.add(new Proj(c.x, c.y, ex / ed * 450, ey / ed * 450, c.dmg, c.color, false, false));
                    c.atkCd = c.atkSpeed;
                }
            }
        }

        spawnTimer -= dt;
        if (spawnTimer <= 0 && enemies.size() < 10 && wave < 3) {
            spawnEnemy();
            spawnTimer = 1.4f - dungeonTier * 0.1f;
        }

        for (int i = enemies.size() - 1; i >= 0; i--) {
            Enemy e = enemies.get(i);
            updateEnemy(e, dt);
            if (e.hp <= 0) {
                enemies.remove(i);
                kills++;
                gold += (int) (e.gold * hero.goldMult);
                gainXp(e.isBoss ? 100 + dungeonTier * 50 : 15 + dungeonTier * 8);
                sound.play(e.isBoss ? "boss" : "kill");
                explode(e.x, e.y, e.color, e.isBoss ? 40 : 12);
                if (e.isBoss) {
                    shake = 1f;
                    sound.play("levelup");
                    returnToCity();
                    return;
                }
                maybeDropItem(e.x, e.y, e.isBoss ? 3 : 1);
                if (enemies.isEmpty()) {
                    if (wave < 2) {
                        wave++;
                        spawnTimer = 0.8f;
                    } else if (wave == 2 && !bossAlive()) {
                        wave = 3;
                        spawnBoss();
                    }
                }
            }
        }

        for (int i = pools.size() - 1; i >= 0; i--) {
            Pool pl = pools.get(i);
            pl.life -= dt;
            pl.r = Math.min(pl.maxR, pl.r + 100 * dt);
            if (pl.life <= 0) {
                pools.remove(i);
                continue;
            }
            float hx = pl.x - hero.x, hy = pl.y - hero.y;
            if (hx * hx + hy * hy < pl.r * pl.r && pl.hitCd <= 0) {
                if (!pl.isTrap) {
                    hero.hp -= pl.dmg;
                    fnums.add(new FNum(hero.x, hero.y - 30, pl.dmg, true, true));
                    shake = Math.max(shake, 0.2f);
                }
                pl.hitCd = 0.5f;
            }
            if (pl.hitCd > 0) pl.hitCd -= dt;
        }

        for (int i = projs.size() - 1; i >= 0; i--) {
            Proj pr = projs.get(i);
            pr.x += pr.vx * dt;
            pr.y += pr.vy * dt;
            pr.life -= dt;
            if (pr.life <= 0 || pr.x < 0 || pr.x > WORLD_W || pr.y < 0 || pr.y > WORLD_H) {
                projs.remove(i);
                continue;
            }
            if (pr.hostile) {
                float hx = pr.x - hero.x, hy = pr.y - hero.y;
                if (hx * hx + hy * hy < 900) {
                    if (hero.evadeTimer <= 0) {
                        float dmg = pr.dmg * (1 - hero.armor);
                        hero.hp -= dmg;
                        fnums.add(new FNum(hero.x, hero.y - 30, dmg, false, true));
                    }
                    explode(pr.x, pr.y, pr.color, 5);
                    shake = Math.max(shake, 0.3f);
                    projs.remove(i);
                }
            } else {
                boolean removed = false;
                for (Enemy e : enemies) {
                    float ex = pr.x - e.x, ey = pr.y - e.y;
                    if (ex * ex + ey * ey < e.r * e.r) {
                        e.hp -= pr.dmg;
                        e.flash = 0.15f;
                        explode(pr.x, pr.y, pr.color, 3);
                        fnums.add(new FNum(e.x, e.y - 20, pr.dmg, pr.crit, false));
                        if (hero.lifesteal > 0) {
                            hero.hp = Math.min(hero.maxHp, hero.hp + pr.dmg * hero.lifesteal);
                        }
                        if (pr.fromPlayer && hero.chainChance > 0 && rng.nextFloat() < hero.chainChance) {
                            Enemy n = secondNearest(e.x, e.y, e);
                            if (n != null) {
                                n.hp -= pr.dmg * 0.5f;
                                projs.add(new Proj(e.x, e.y, (n.x - e.x) * 3, (n.y - e.y) * 3, pr.dmg * 0.5f, Color.CYAN, false, false));
                            }
                        }
                        if (!pr.pierce) {
                            projs.remove(i);
                            removed = true;
                            break;
                        }
                    }
                }
                if (removed) continue;
            }
        }
    }

    Enemy secondNearest(float x, float y, Enemy exclude) {
        Enemy best = null;
        float bd = Float.MAX_VALUE;
        for (Enemy e : enemies) {
            if (e == exclude) continue;
            float dx = e.x - x, dy = e.y - y, d = dx * dx + dy * dy;
            if (d < bd && d < 400 * 400) {
                bd = d;
                best = e;
            }
        }
        return best;
    }

    void updateEnemy(Enemy e, float dt) {
        e.flash -= dt;
        if (e.slowTimer > 0) e.slowTimer -= dt;
        float slow = e.slowTimer > 0 ? 0.5f : 1f;
        float dx = hero.x - e.x, dy = hero.y - e.y;
        float d = (float) Math.sqrt(dx * dx + dy * dy) + 0.01f;

        if (e.isBoss) {
            updateBoss(e, dt, dx, dy, d);
            return;
        }

        switch (e.type) {
            case 0:
                e.atkCd -= dt;
                if (e.atkCd <= 0) {
                    e.x += dx / d * 80;
                    e.y += dy / d * 80;
                    e.atkCd = 0.7f;
                }
                break;
            case 1:
                e.x += dx / d * e.speed * slow * dt;
                e.y += dy / d * e.speed * slow * dt;
                break;
            case 2:
                if (d > 220) {
                    e.x += dx / d * e.speed * slow * dt;
                    e.y += dy / d * e.speed * slow * dt;
                }
                e.atkCd -= dt;
                if (e.atkCd <= 0) {
                    projs.add(new Proj(e.x, e.y, dx / d * 240, dy / d * 240, e.dmg, Color.WHITE, true, false));
                    e.atkCd = 1.8f;
                }
                break;
            case 3:
                e.x += dx / d * e.speed * 1.6f * slow * dt;
                e.y += dy / d * e.speed * 1.6f * slow * dt;
                break;
            case 4:
                e.atkCd -= dt;
                if (e.atkCd <= 0) {
                    float a = rng.nextFloat() * 6.28f;
                    e.x = clamp(hero.x + (float) Math.cos(a) * 200, 50, WORLD_W - 50);
                    e.y = clamp(hero.y + (float) Math.sin(a) * 200, 50, WORLD_H - 50);
                    e.atkCd = 3f;
                    explode(e.x, e.y, e.color, 8);
                }
                e.x += dx / d * e.speed * slow * dt;
                e.y += dy / d * e.speed * slow * dt;
                break;
            case 5:
                if (d > 260) {
                    e.x += dx / d * e.speed * slow * dt;
                    e.y += dy / d * e.speed * slow * dt;
                }
                e.atkCd -= dt;
                if (e.atkCd <= 0) {
                    float base = (float) Math.atan2(dy, dx);
                    for (int i = -1; i <= 1; i++) {
                        projs.add(new Proj(e.x, e.y,
                                (float) Math.cos(base + i * 0.3f) * 240,
                                (float) Math.sin(base + i * 0.3f) * 240,
                                e.dmg, Color.MAGENTA, true, false));
                    }
                    e.atkCd = 2.4f;
                }
                break;
            case 6:
                e.x += dx / d * e.speed * slow * dt;
                e.y += dy / d * e.speed * slow * dt;
                e.atkCd -= dt;
                if (e.atkCd <= 0) {
                    for (Enemy o : enemies) {
                        float ox = o.x - e.x, oy = o.y - e.y;
                        if (ox * ox + oy * oy < 250 * 250) o.hp = Math.min(o.maxHp, o.hp + 10);
                    }
                    e.atkCd = 3f;
                }
                break;
            case 7:
                e.x += dx / d * e.speed * 0.5f * slow * dt;
                e.y += dy / d * e.speed * 0.5f * slow * dt;
                break;
        }
    }

    void updateBoss(Enemy e, float dt, float dx, float dy, float d) {
        e.atkCd -= dt;
        switch (e.bossType) {
            case 0:
                if (d > 250) {
                    e.x += dx / d * e.speed * dt;
                    e.y += dy / d * e.speed * dt;
                }
                if (e.atkCd <= 0) {
                    for (int i = 0; i < 3; i++) {
                        float a = rng.nextFloat() * 6.28f;
                        spawnMinion(e.x + (float) Math.cos(a) * 60, e.y + (float) Math.sin(a) * 60);
                    }
                    e.atkCd = 5f;
                }
                e.spellCd -= dt;
                if (e.spellCd <= 0) {
                    projs.add(new Proj(e.x, e.y, dx / d * 280, dy / d * 280, e.dmg, Color.MAGENTA, true, false));
                    e.spellCd = 1.5f;
                }
                break;
            case 1:
                e.chargeCd -= dt;
                if (e.charging) {
                    e.x += e.chargeVx * dt;
                    e.y += e.chargeVy * dt;
                    e.x = clamp(e.x, 50, WORLD_W - 50);
                    e.y = clamp(e.y, 50, WORLD_H - 50);
                    e.chargeTime -= dt;
                    if (e.chargeTime <= 0) e.charging = false;
                    if (d < 80) {
                        hero.hp -= e.dmg * (1 - hero.armor);
                        fnums.add(new FNum(hero.x, hero.y - 30, e.dmg, false, true));
                        e.chargeCd = 4f;
                        e.charging = false;
                    }
                } else {
                    if (d > 120) {
                        e.x += dx / d * e.speed * dt;
                        e.y += dy / d * e.speed * dt;
                    }
                    if (e.chargeCd <= 0) {
                        e.charging = true;
                        e.chargeTime = 1.2f;
                        e.chargeVx = dx / d * 600;
                        e.chargeVy = dy / d * 600;
                    }
                }
                break;
            case 2:
                if (d > 220) {
                    e.x += dx / d * e.speed * dt;
                    e.y += dy / d * e.speed * dt;
                }
                if (e.atkCd <= 0) {
                    Pool pl = new Pool();
                    pl.x = hero.x;
                    pl.y = hero.y;
                    pl.r = 30;
                    pl.maxR = 120;
                    pl.dmg = e.dmg * 0.5f;
                    pl.life = 3f;
                    pl.hitCd = 0.5f;
                    pools.add(pl);
                    e.atkCd = 2.5f;
                }
                e.spellCd -= dt;
                if (e.spellCd <= 0) {
                    for (int i = 0; i < 6; i++) {
                        float a = i * 1.05f + time;
                        projs.add(new Proj(e.x, e.y,
                                (float) Math.cos(a) * 180,
                                (float) Math.sin(a) * 180,
                                e.dmg * 0.7f, ORANGE, true, false));
                    }
                    e.spellCd = 3f;
                }
                break;
            case 3:
                if (d > 260) {
                    e.x += dx / d * e.speed * dt;
                    e.y += dy / d * e.speed * dt;
                }
                e.spellCd -= dt;
                if (e.spellCd <= 0) {
                    int orbs = 12;
                    for (int i = 0; i < orbs; i++) {
                        float a = i * (float) (Math.PI * 2 / orbs) + time * 0.5f;
                        projs.add(new Proj(e.x, e.y,
                                (float) Math.cos(a) * 200,
                                (float) Math.sin(a) * 200,
                                e.dmg * 0.8f, Color.rgb(150, 100, 255), true, false));
                    }
                    e.spellCd = 2.5f;
                }
                if (e.atkCd <= 0) {
                    projs.add(new Proj(e.x, e.y, dx / d * 300, dy / d * 300, e.dmg, Color.WHITE, true, false));
                    e.atkCd = 1f;
                }
                break;
            case 4:
                boolean phase2 = e.hp < e.maxHp * 0.5f;
                if (d > 180) {
                    e.x += dx / d * e.speed * dt;
                    e.y += dy / d * e.speed * dt;
                }
                if (e.atkCd <= 0) {
                    int shots = phase2 ? 16 : 10;
                    for (int i = 0; i < shots; i++) {
                        float a = (float) (i * Math.PI * 2 / shots + time);
                        projs.add(new Proj(e.x, e.y,
                                (float) Math.cos(a) * 220,
                                (float) Math.sin(a) * 220,
                                e.dmg * 0.7f, Color.RED, true, false));
                    }
                    e.atkCd = phase2 ? 1.8f : 2.5f;
                }
                e.spellCd -= dt;
                if (e.spellCd <= 0) {
                    if (phase2) {
                        for (int i = 0; i < 4; i++) {
                            float a = rng.nextFloat() * 6.28f;
                            spawnMinion(e.x + (float) Math.cos(a) * 80, e.y + (float) Math.sin(a) * 80);
                        }
                        e.spellCd = 6f;
                    } else {
                        Pool pl = new Pool();
                        pl.x = hero.x;
                        pl.y = hero.y;
                        pl.r = 40;
                        pl.maxR = 130;
                        pl.dmg = e.dmg * 0.6f;
                        pl.life = 3f;
                        pl.hitCd = 0.5f;
                        pools.add(pl);
                        e.spellCd = 3.5f;
                    }
                }
                break;
        }
    }

    void spawnMinion(float x, float y) {
        Enemy m = new Enemy();
        m.x = x;
        m.y = y;
        m.type = 0;
        m.maxHp = m.hp = 40 + dungeonTier * 15;
        m.dmg = 8 + dungeonTier * 3;
        m.r = 20;
        m.speed = 90;
        m.gold = 5;
        m.color = Color.rgb(200, 80, 80);
        m.atkCd = 1f;
        enemies.add(m);
    }

    void spawnEnemy() {
        if (rooms.isEmpty()) return;
        Room r = null;
        for (int tries = 0; tries < 6; tries++) {
            Room cand = rooms.get(rng.nextInt(rooms.size()));
            float dx = cand.cx - hero.x, dy = cand.cy - hero.y;
            if (dx * dx + dy * dy > 400 * 400) {
                r = cand;
                break;
            }
        }
        if (r == null) r = rooms.get(rng.nextInt(rooms.size()));
        float x = r.x + 60 + rng.nextFloat() * Math.max(1, r.w - 120);
        float y = r.y + 60 + rng.nextFloat() * Math.max(1, r.h - 120);

        int maxT = Math.min(8, 2 + dungeonTier);
        int type = rng.nextInt(maxT);
        Enemy e = new Enemy();
        e.x = x;
        e.y = y;
        e.type = type;
        float s = 1 + dungeonTier * 0.7f + wave * 0.15f;
        e.maxHp = e.hp = 40 * s;
        e.dmg = 8 * s;
        e.r = 26;
        e.speed = 60 + dungeonTier * 15 + rng.nextInt(30);
        e.gold = 12 + dungeonTier * 8;
        e.color = enemyColor(type);
        e.atkCd = 1 + rng.nextFloat();
        enemies.add(e);
    }

    int enemyColor(int t) {
        switch (t) {
            case 0: return Color.rgb(80, 200, 80);
            case 1: return Color.rgb(140, 190, 110);
            case 2: return Color.rgb(225, 225, 205);
            case 3: return Color.rgb(150, 90, 60);
            case 4: return Color.rgb(110, 110, 180);
            case 5: return Color.rgb(210, 60, 60);
            case 6: return Color.rgb(180, 140, 60);
            case 7: return Color.rgb(120, 120, 120);
        }
        return Color.RED;
    }

    void spawnBoss() {
        if (rooms.isEmpty()) return;
        Room far = rooms.get(0);
        float farD = 0;
        for (Room r : rooms) {
            float dx = r.cx - hero.x, dy = r.cy - hero.y;
            float d = dx * dx + dy * dy;
            if (d > farD) {
                farD = d;
                far = r;
            }
        }
        Enemy b = new Enemy();
        b.x = far.cx;
        b.y = far.cy;
        b.isBoss = true;
        b.bossType = Math.min(dungeonTier, 4);
        float s = 1 + dungeonTier * 0.9f;
        b.maxHp = b.hp = 400 * s;
        b.dmg = 18 * s;
        b.r = 70;
        b.speed = 70 + dungeonTier * 8;
        b.gold = 300 + dungeonTier * 150;
        b.color = bossColor(dungeonTier);
        b.atkCd = 2f;
        b.spellCd = 3f;
        b.chargeCd = 2f;
        b.charging = false;
        enemies.add(b);
        sound.play("boss");
    }

    int bossColor(int t) {
        switch (t) {
            case 0: return Color.rgb(180, 140, 220);
            case 1: return Color.rgb(200, 180, 120);
            case 2: return Color.rgb(255, 120, 40);
            case 3: return Color.rgb(120, 80, 220);
            case 4: return Color.rgb(255, 40, 40);
        }
        return Color.RED;
    }

    boolean bossAlive() {
        for (Enemy e : enemies) if (e.isBoss) return true;
        return false;
    }

    Enemy nearestEnemy(float x, float y) {
        Enemy best = null;
        float bd = Float.MAX_VALUE;
        for (Enemy e : enemies) {
            float dx = e.x - x, dy = e.y - y, d = dx * dx + dy * dy;
            if (d < bd) {
                bd = d;
                best = e;
            }
        }
        return best;
    }

    void explode(float x, float y, int color, int n) {
        for (int i = 0; i < n; i++) {
            Part pa = new Part();
            pa.x = x;
            pa.y = y;
            float a = rng.nextFloat() * 6.28f, sp = 60 + rng.nextFloat() * 250;
            pa.vx = (float) Math.cos(a) * sp;
            pa.vy = (float) Math.sin(a) * sp;
            pa.life = pa.maxLife = 0.4f + rng.nextFloat() * 0.5f;
            pa.color = color;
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
            hero.xpNeed = 100 + hero.level * 50;
            sound.play("levelup");
            fnums.add(new FNum(hero.x, hero.y - 60, "LEVEL UP!", false, false, true));
        }
    }

    void maybeDropItem(float x, float y, int chances) {
        for (int i = 0; i < chances; i++) {
            if (rng.nextFloat() < 0.35f) {
                Drop d = new Drop();
                d.x = x + (rng.nextFloat() - 0.5f) * 60;
                d.y = y + (rng.nextFloat() - 0.5f) * 60;
                d.item = Item.generate(rng, dungeonTier, hero.classId);
                drops.add(d);
            }
        }
    }

    void pickupDrop(Drop d) {
        if (bag.size() >= 15) return;
        bag.add(d.item);
        drops.remove(d);
        sound.play("item");
    }

    void equipItem(Item it) {
        Item old = hero.equip[it.slot];
        if (old != null) {
            hero.removeItem(old);
            bag.add(old);
        }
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
        if (idx == 0) {
            float dmg = hero.dmg * 2.5f * (hero.spec == 0 ? 1.5f : 1f);
            for (Enemy e : enemies) {
                float ex = e.x - hero.x, ey = e.y - hero.y;
                if (ex * ex + ey * ey < 200 * 200) {
                    e.hp -= dmg;
                    e.flash = 0.15f;
                    fnums.add(new FNum(e.x, e.y - 20, dmg, false, false));
                }
            }
            explode(hero.x, hero.y, hero.color, 20);
            shake = 0.5f;
        } else if (idx == 1) {
            float dx = (float) Math.cos(hero.facing);
            float dy = (float) Math.sin(hero.facing);
            float range = 380;
            float nx = clamp(hero.x + dx * range, 40, WORLD_W - 40);
            float ny = clamp(hero.y + dy * range, 40, WORLD_H - 40);
            if (isWalkable(nx, ny)) {
                for (Enemy e : enemies) {
                    if (Math.abs(e.x - nx) < 120 && Math.abs(e.y - ny) < 120) {
                        e.hp -= hero.dmg * 2;
                        e.flash = 0.15f;
                        fnums.add(new FNum(e.x, e.y - 20, hero.dmg * 2, false, false));
                    }
                }
                hero.x = nx;
                hero.y = ny;
                explode(nx, ny, hero.color, 15);
            }
        } else {
            float heal = hero.maxHp * (hero.spec == 1 ? 0.6f : 0.4f);
            hero.hp = Math.min(hero.maxHp, hero.hp + heal);
            hero.rallyTimer = 3f;
            fnums.add(new FNum(hero.x, hero.y - 40, heal, false, false));
            explode(hero.x, hero.y, Color.GREEN, 20);
        }
    }

    void mageAbility(int idx, Ability a) {
        if (idx == 0) {
            Enemy t = nearestEnemy(hero.x, hero.y);
            float tx = t != null ? t.x : hero.tx;
            float ty = t != null ? t.y : hero.ty;
            float dx = tx - hero.x, dy = ty - hero.y;
            float d = (float) Math.sqrt(dx * dx + dy * dy) + 0.01f;
            float dmg = hero.dmg * (hero.spec == 0 ? 4f : 3f);
            projs.add(new Proj(hero.x, hero.y, dx / d * 400, dy / d * 400, dmg, ORANGE, false, false));
            explode(hero.x, hero.y, ORANGE, 10);
        } else if (idx == 1) {
            float dmg = hero.dmg * 1.5f;
            float radius = hero.spec == 1 ? 280 : 200;
            for (Enemy e : enemies) {
                float ex = e.x - hero.x, ey = e.y - hero.y;
                if (ex * ex + ey * ey < radius * radius) {
                    e.hp -= dmg;
                    e.flash = 0.15f;
                    e.slowTimer = 3f;
                    fnums.add(new FNum(e.x, e.y - 20, dmg, false, false));
                }
            }
            explode(hero.x, hero.y, Color.CYAN, 25);
        } else {
            float nx = clamp(hero.x + (float) Math.cos(hero.facing) * 300, 40, WORLD_W - 40);
            float ny = clamp(hero.y + (float) Math.sin(hero.facing) * 300, 40, WORLD_H - 40);
            if (isWalkable(nx, ny)) {
                hero.x = nx;
                hero.y = ny;
            }
            explode(hero.x, hero.y, hero.color, 15);
        }
    }

    void hunterAbility(int idx, Ability a) {
        if (idx == 0) {
            int arrows = hero.spec == 0 ? 6 : 5;
            Enemy t = nearestEnemy(hero.x, hero.y);
            float tx = t != null ? t.x : hero.tx;
            float ty = t != null ? t.y : hero.ty;
            float base = (float) Math.atan2(ty - hero.y, tx - hero.x);
            float dmg = hero.dmg * 1.3f;
            for (int i = 0; i < arrows; i++) {
                float ang = base + (i - arrows / 2f) * 0.15f;
                projs.add(new Proj(hero.x, hero.y,
                        (float) Math.cos(ang) * 550,
                        (float) Math.sin(ang) * 550,
                        dmg, hero.color, false, false));
            }
        } else if (idx == 1) {
            Pool pl = new Pool();
            pl.x = hero.x + (float) Math.cos(hero.facing) * 80;
            pl.y = hero.y + (float) Math.sin(hero.facing) * 80;
            pl.r = 60;
            pl.maxR = 60;
            pl.dmg = 0;
            pl.life = 5f;
            pl.hitCd = 1f;
            pl.isTrap = true;
            pools.add(pl);
        } else {
            hero.evadeTimer = hero.spec == 2 ? 4f : 3f;
            explode(hero.x, hero.y, Color.WHITE, 15);
        }
    }

    void necroAbility(int idx, Ability a) {
        if (idx == 0) {
            int count = hero.spec == 0 ? 2 : 1;
            for (int i = 0; i < count; i++) {
                Companion c = new Companion();
                c.x = hero.x + (rng.nextFloat() - 0.5f) * 60;
                c.y = hero.y + (rng.nextFloat() - 0.5f) * 60;
                c.maxHp = c.hp = 80;
                c.dmg = 15 + hero.level * 3;
                c.speed = 220;
                c.atkSpeed = 0.6f;
                c.atkCd = 0;
                c.color = Color.rgb(220, 220, 220);
                c.name = "Skeleton";
                c.temporary = true;
                c.life = 15f;
                c.heal = 0;
                companions.add(c);
            }
        } else if (idx == 1) {
            Enemy t = nearestEnemy(hero.x, hero.y);
            float tx = t != null ? t.x : hero.tx;
            float ty = t != null ? t.y : hero.ty;
            float dx = tx - hero.x, dy = ty - hero.y;
            float d = (float) Math.sqrt(dx * dx + dy * dy) + 0.01f;
            float dmg = hero.dmg * 3f;
            Proj pr = new Proj(hero.x, hero.y, dx / d * 500, dy / d * 500, dmg, Color.WHITE, false, false);
            pr.pierce = true;
            projs.add(pr);
        } else {
            float radius = 200;
            float totalDmg = 0;
            for (Enemy e : enemies) {
                float ex = e.x - hero.x, ey = e.y - hero.y;
                if (ex * ex + ey * ey < radius * radius) {
                    float dmg = hero.dmg * 2f;
                    e.hp -= dmg;
                    e.flash = 0.15f;
                    totalDmg += dmg;
                    fnums.add(new FNum(e.x, e.y - 20, dmg, false, false));
                }
            }
            float heal = totalDmg * (hero.spec == 1 ? 0.7f : 0.5f);
            hero.hp = Math.min(hero.maxHp, hero.hp + heal);
            if (heal > 0) fnums.add(new FNum(hero.x, hero.y - 40, heal, false, false));
            explode(hero.x, hero.y, Color.RED, 20);
        }
    }

    void buyTalent(int idx) {
        if (idx < 0 || idx >= talents.size()) return;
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

    void createHero() {
        hero = new Hero(selectedClass, selectedSpec);
        hero.x = W / 2f;
        hero.y = H * 0.5f;
        hero.tx = hero.x;
        hero.ty = hero.y;
        gold = 200;
        bag.clear();
        companions.clear();
        joyDx = 0;
        joyDy = 0;
        joyActive = false;
        layoutW = -1;
        lastInteraction = -1;
        scene = SCENE_CITY;
    }

    void startDungeon(int portalIdx) {
        dungeonTier = portals.get(portalIdx).tier;
        wave = 1;
        enemies.clear();
        projs.clear();
        parts.clear();
        drops.clear();
        pools.clear();
        fnums.clear();
        rooms.clear();
        corridors.clear();
        generateDungeon();
        if (!rooms.isEmpty()) {
            Room r = rooms.get(0);
            hero.x = r.cx;
            hero.y = r.cy;
        }
        hero.tx = hero.x;
        hero.ty = hero.y;
        hero.facing = (float) Math.PI / 2;
        hero.hp = hero.maxHp;
        spawnTimer = 0.5f;
        joyDx = 0;
        joyDy = 0;
        joyActive = false;
        scene = SCENE_DUNGEON;
        sound.play("portal");
    }

    void returnToCity() {
        hero.x = W / 2f;
        hero.y = H * 0.5f;
        hero.tx = hero.x;
        hero.ty = hero.y;
        hero.facing = (float) Math.PI / 2;
        scene = SCENE_CITY;
        lastInteraction = -1;
        joyDx = 0;
        joyDy = 0;
        joyActive = false;
        saveGame();
    }

    void reviveAtCity() {
        if (hero != null) {
            hero.hp = hero.maxHp;
            gold = (int) (gold * 0.9f);
        }
        returnToCity();
    }

    void generateDungeon() {
        int gridSize = 3 + dungeonTier / 2;
        int roomCount = 5 + dungeonTier;
        for (int attempt = 0; attempt < 80 && rooms.size() < roomCount; attempt++) {
            Room r = new Room();
            int gx = rng.nextInt(gridSize), gy = rng.nextInt(gridSize);
            float size = 420 + rng.nextInt(160);
            r.x = gx * 700 + 100;
            r.y = gy * 700 + 100;
            r.w = size;
            r.h = size;
            r.cx = r.x + size / 2;
            r.cy = r.y + size / 2;
            boolean overlap = false;
            for (Room o : rooms) {
                if (Math.abs(o.cx - r.cx) < o.w / 2 + r.w / 2 + 120 &&
                    Math.abs(o.cy - r.cy) < o.h / 2 + r.h / 2 + 120) {
                    overlap = true;
                    break;
                }
            }
            if (!overlap) rooms.add(r);
        }

        for (int i = 0; i < rooms.size(); i++) {
            Room a = rooms.get(i);
            int bestJ = -1;
            float bestD = Float.MAX_VALUE;
            for (int j = 0; j < rooms.size(); j++) {
                if (i == j) continue;
                Room b = rooms.get(j);
                float d = (a.cx - b.cx) * (a.cx - b.cx) + (a.cy - b.cy) * (a.cy - b.cy);
                if (d < bestD) {
                    bestD = d;
                    bestJ = j;
                }
            }
            if (bestJ != -1) connectRooms(a, rooms.get(bestJ));
        }
    }

    void connectRooms(Room a, Room b) {
        Corridor h = new Corridor();
        h.x = Math.min(a.cx, b.cx);
        h.y = a.cy - 40;
        h.w = Math.abs(b.cx - a.cx);
        h.h = 80;
        if (h.w > 1) corridors.add(h);

        Corridor v = new Corridor();
        v.x = b.cx - 40;
        v.y = Math.min(a.cy, b.cy);
        v.w = 80;
        v.h = Math.abs(b.cy - a.cy);
        if (v.h > 1) corridors.add(v);
    }

    void layoutCity() {
        if (W == layoutW && H == layoutH) return;
        layoutW = W;
        layoutH = H;
        cityInteractables.clear();
        addCity(0, W * 0.22f, 360, 95, 0);
        addCity(1, W * 0.78f, 360, 95, 0);
        addCity(2, W * 0.22f, H * 0.55f, 95, 0);
        for (int i = 0; i < 5; i++) {
            addCity(3, W * 0.14f + i * (W * 0.18f), H * 0.80f, 62, i);
        }
    }

    void addCity(int type, float x, float y, float r, int index) {
        Interactable it = new Interactable();
        it.type = type;
        it.x = x;
        it.y = y;
        it.radius = r;
        it.index = index;
        cityInteractables.add(it);
    }

    void updateCity(float dt) {
        if (hero == null) return;
        layoutCity();
        hero.hp = Math.min(hero.maxHp, hero.hp + hero.regen * dt);

        float mag = (float) Math.sqrt(joyDx * joyDx + joyDy * joyDy);
        float spd = hero.speed * 1.3f;
        if (mag > 0.1f) {
            float nx = clamp(hero.x + joyDx * spd * dt, 70, W - 70);
            float ny = clamp(hero.y + joyDy * spd * dt, 220, H - 180);
            hero.x = nx;
            hero.y = ny;
            hero.facing = (float) Math.atan2(joyDy, joyDx);
        }
        hero.tx = hero.x;
        hero.ty = hero.y;

        int nowNear = -1;
        for (int i = 0; i < cityInteractables.size(); i++) {
            Interactable it = cityInteractables.get(i);
            float dx = it.x - hero.x, dy = it.y - hero.y;
            if (dx * dx + dy * dy < it.radius * it.radius) {
                nowNear = i;
                break;
            }
        }
        if (nowNear == -1) {
            lastInteraction = -1;
        } else if (nowNear != lastInteraction) {
            lastInteraction = nowNear;
            triggerInteraction(cityInteractables.get(nowNear));
        }
    }

    void triggerInteraction(Interactable it) {
        if (it.type == 0) {
            scene = SCENE_SMITH;
            sound.play("click");
        } else if (it.type == 1) {
            scene = SCENE_JEWELER;
            sound.play("click");
        } else if (it.type == 2) {
            scene = SCENE_TAVERN;
            sound.play("click");
        } else if (it.type == 3) {
            if (hero != null) startDungeon(it.index);
        }
    }

    void render(Canvas c) {
        c.save();
        if (shake > 0) {
            c.translate((rng.nextFloat() - 0.5f) * shake * 30,
                        (rng.nextFloat() - 0.5f) * shake * 30);
        }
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
        bg.setShader(new RadialGradient(W / 2f, H / 2f, H * 0.8f,
                Color.rgb(50, 30, 80), Color.rgb(8, 4, 16), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, bg);

        tp.setTextSize(H * 0.09f);
        tp.setColor(Color.rgb(255, 210, 110));
        tp.setFakeBoldText(true);
        tp.setShadowLayer(12, 0, 0, Color.rgb(255, 100, 0));
        c.drawText("ASHEN", W / 2f, H * 0.35f, tp);
        c.drawText("CRUSADE", W / 2f, H * 0.45f, tp);
        tp.clearShadowLayer();

        tp.setTextSize(H * 0.025f);
        tp.setColor(Color.LTGRAY);
        tp.setFakeBoldText(false);
        c.drawText("A Diablo-style ARPG", W / 2f, H * 0.55f, tp);

        if (hero != null) {
            drawButton(c, W / 2f, H * 0.72f, W * 0.55f, 130, "CONTINUE", Color.rgb(100, 200, 100));
        }
        drawButton(c, W / 2f, H * 0.85f, W * 0.55f, 120, "NEW GAME", Color.rgb(100, 150, 200));
    }

    void drawClassSelect(Canvas c) {
        c.drawColor(Color.rgb(20, 15, 30));
        tp.setTextSize(H * 0.045f);
        tp.setColor(Color.rgb(255, 210, 110));
        tp.setFakeBoldText(true);
        c.drawText("Choose Class", W / 2f, 160, tp);

        String[] names = {"WARRIOR", "MAGE", "HUNTER", "NECROMANCER"};
        String[] descs = {"Brutal melee", "Arcane power", "Ranged master", "Dark lord"};
        int[] colors = {
                Color.rgb(200, 60, 60),
                Color.rgb(80, 130, 220),
                Color.rgb(80, 180, 80),
                Color.rgb(140, 80, 200)
        };
        for (int i = 0; i < 4; i++) {
            float cy = H * 0.28f + i * H * 0.145f;
            drawButton(c, W / 2f, cy, W * 0.72f, H * 0.11f, names[i], colors[i]);
            tp.setTextSize(H * 0.022f);
            tp.setColor(Color.LTGRAY);
            tp.setFakeBoldText(false);
            c.drawText(descs[i], W / 2f, cy + H * 0.045f, tp);
        }
    }

    void drawSpecSelect(Canvas c) {
        c.drawColor(Color.rgb(20, 15, 30));
        tp.setTextSize(H * 0.045f);
        tp.setColor(Color.rgb(255, 210, 110));
        tp.setFakeBoldText(true);
        c.drawText("Choose Spec", W / 2f, 160, tp);

        String[][] specs = {
                {"Berserker", "Guardian", "Champion"},
                {"Pyromancer", "Cryomancer", "Stormcaller"},
                {"Ranger", "Beastmaster", "Assassin"},
                {"Summoner", "Bloodmage", "Cursemaster"}
        };
        String[][] descs = {
                {"+DMG, -HP", "+HP, +armor", "balanced"},
                {"fire burst", "ice slow", "chain lightning"},
                {"+range, +crit", "pet bonus", "+speed, +crit"},
                {"skeleton army", "lifesteal", "curse aura"}
        };
        int[] colors = {
                Color.rgb(200, 60, 60),
                Color.rgb(80, 130, 220),
                Color.rgb(80, 180, 80),
                Color.rgb(140, 80, 200)
        };
        for (int i = 0; i < 3; i++) {
            float cy = H * 0.28f + i * H * 0.19f;
            drawButton(c, W / 2f, cy, W * 0.72f, H * 0.11f, specs[selectedClass][i], colors[selectedClass]);
            tp.setTextSize(H * 0.022f);
            tp.setColor(Color.LTGRAY);
            tp.setFakeBoldText(false);
            c.drawText(descs[selectedClass][i], W / 2f, cy + H * 0.05f, tp);
        }
    }

    void drawCity(Canvas c) {
        layoutCity();

        Paint bg = new Paint();
        bg.setShader(new LinearGradient(0, 0, 0, H,
                Color.rgb(50, 38, 70), Color.rgb(18, 12, 30), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, bg);

        p.setColor(Color.argb(40, 200, 180, 220));
        for (int i = 0; i < 250; i++) {
            float gx = (i * 73.13f) % W;
            float gy = 220 + ((i * 47.7f) % Math.max(1, H - 340));
            c.drawCircle(gx, gy, 2, p);
        }

        for (int i = 0; i < 30; i++) {
            float sx = (i * 137.5f) % W;
            float sy = (i * 73.3f) % 200;
            p.setColor(Color.WHITE);
            p.setAlpha((int) (80 + 100 * (float) Math.sin(time * 2 + i)));
            c.drawCircle(sx, sy, 1.5f, p);
        }
        p.setAlpha(255);

        for (Interactable it : cityInteractables) {
            if (it.type == 0) drawSmithBuilding(c, it.x, it.y);
            else if (it.type == 1) drawJewelerBuilding(c, it.x, it.y);
            else if (it.type == 2) drawTavernBuilding(c, it.x, it.y);
            else drawPortal(c, it.x, it.y, portals.get(it.index));
        }

        drawHero(c);

        p.setColor(Color.argb(190, 0, 0, 0));
        c.drawRect(0, 0, W, 200, p);
        p.setColor(Color.argb(200, 255, 200, 100));
        c.drawRect(0, 196, W, 200, p);

        tp.setTextSize(38);
        tp.setColor(Color.rgb(255, 210, 110));
        tp.setFakeBoldText(true);
        c.drawText("THE CITY", W / 2f, 54, tp);

        tp.setTextSize(26);
        tp.setColor(Color.rgb(255, 220, 100));
        tp.setFakeBoldText(false);
        c.drawText("Gold " + gold + "  ·  Lv " + hero.level + "  ·  Kills " + kills, W / 2f, 96, tp);

        drawCircleButton(c, W * 0.14f, 152, 40, "INV", Color.rgb(120, 90, 180));
        drawCircleButton(c, W * 0.86f, 152, 40, "TAL", Color.rgb(150, 100, 200));

        drawJoystick(c);
    }

    void drawSmithBuilding(Canvas c, float x, float y) {
        p.setColor(Color.rgb(255, 120, 40));
        p.setAlpha(70);
        p.setMaskFilter(new BlurMaskFilter(40, BlurMaskFilter.Blur.NORMAL));
        c.drawCircle(x, y - 10, 80, p);
        p.setMaskFilter(null);
        p.setAlpha(255);

        p.setColor(Color.rgb(55, 38, 28));
        c.drawRoundRect(new RectF(x - 75, y + 10, x + 75, y + 55), 12, 12, p);
        p.setColor(Color.rgb(75, 55, 40));
        c.drawRoundRect(new RectF(x - 75, y + 10, x + 75, y + 20), 8, 8, p);

        p.setColor(Color.rgb(85, 85, 95));
        Path anvil = new Path();
        anvil.moveTo(x - 42, y - 32);
        anvil.lineTo(x + 42, y - 32);
        anvil.lineTo(x + 52, y - 10);
        anvil.lineTo(x + 22, y - 10);
        anvil.lineTo(x + 22, y + 10);
        anvil.lineTo(x + 42, y + 10);
        anvil.lineTo(x + 42, y + 22);
        anvil.lineTo(x - 42, y + 22);
        anvil.lineTo(x - 42, y + 10);
        anvil.lineTo(x - 22, y + 10);
        anvil.lineTo(x - 22, y - 10);
        anvil.lineTo(x - 52, y - 10);
        anvil.close();
        c.drawPath(anvil, p);

        p.setColor(Color.rgb(140, 140, 150));
        c.drawRect(x - 42, y - 32, x + 42, y - 27, p);

        float flick = (float) Math.sin(time * 10) * 3;
        p.setColor(Color.rgb(255, 180, 60));
        c.drawCircle(x, y - 50, 14 + flick, p);
        p.setColor(Color.rgb(255, 240, 180));
        c.drawCircle(x, y - 50, 7 + flick * 0.5f, p);

        tp.setTextSize(26);
        tp.setColor(Color.rgb(255, 200, 120));
        tp.setFakeBoldText(true);
        c.drawText("SMITH", x, y + 82, tp);
    }

    void drawJewelerBuilding(Canvas c, float x, float y) {
        p.setColor(Color.rgb(80, 150, 255));
        p.setAlpha(70);
        p.setMaskFilter(new BlurMaskFilter(40, BlurMaskFilter.Blur.NORMAL));
        c.drawCircle(x, y - 10, 80, p);
        p.setMaskFilter(null);
        p.setAlpha(255);

        Path crystal = new Path();
        crystal.moveTo(x, y - 60);
        crystal.lineTo(x + 32, y - 20);
        crystal.lineTo(x + 22, y + 32);
        crystal.lineTo(x - 22, y + 32);
        crystal.lineTo(x - 32, y - 20);
        crystal.close();
        p.setColor(Color.rgb(120, 180, 255));
        c.drawPath(crystal, p);

        Path facet = new Path();
        facet.moveTo(x, y - 60);
        facet.lineTo(x - 32, y - 20);
        facet.lineTo(x, y - 5);
        facet.close();
        p.setColor(Color.rgb(200, 230, 255));
        c.drawPath(facet, p);

        p.setColor(Color.rgb(255, 220, 100));
        c.drawCircle(x, y + 8, 7, p);

        tp.setTextSize(26);
        tp.setColor(Color.rgb(150, 200, 255));
        tp.setFakeBoldText(true);
        c.drawText("JEWELER", x, y + 82, tp);
    }

    void drawTavernBuilding(Canvas c, float x, float y) {
        p.setColor(Color.rgb(200, 150, 80));
        p.setAlpha(70);
        p.setMaskFilter(new BlurMaskFilter(40, BlurMaskFilter.Blur.NORMAL));
        c.drawCircle(x, y - 10, 80, p);
        p.setMaskFilter(null);
        p.setAlpha(255);

        p.setColor(Color.rgb(200, 150, 70));
        c.drawRoundRect(new RectF(x - 38, y - 38, x + 22, y + 38), 8, 8, p);
        p.setColor(Color.rgb(160, 110, 50));
        c.drawRoundRect(new RectF(x - 38, y - 38, x + 22, y - 28), 8, 8, p);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(8);
        p.setColor(Color.rgb(200, 150, 70));
        c.drawArc(new RectF(x + 12, y - 14, x + 52, y + 26), -90, 180, false, p);
        p.setStyle(Paint.Style.FILL);

        p.setColor(Color.rgb(255, 255, 240));
        c.drawCircle(x - 18, y - 40, 16, p);
        c.drawCircle(x + 2, y - 42, 12, p);
        c.drawCircle(x - 36, y - 36, 10, p);

        tp.setTextSize(26);
        tp.setColor(Color.rgb(255, 200, 120));
        tp.setFakeBoldText(true);
        c.drawText("TAVERN", x, y + 82, tp);
    }

    void drawPortal(Canvas c, float x, float y, Portal po) {
        p.setColor(po.color);
        p.setAlpha(70);
        p.setMaskFilter(new BlurMaskFilter(30, BlurMaskFilter.Blur.NORMAL));
        c.drawCircle(x, y, 55, p);
        p.setMaskFilter(null);
        p.setAlpha(255);

        p.setShader(new RadialGradient(x, y, 45, po.color, Color.BLACK, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, 45, p);
        p.setShader(null);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(4);
        p.setColor(Color.WHITE);
        c.drawCircle(x, y, 48, p);
        p.setStyle(Paint.Style.FILL);

        for (int i = 0; i < 4; i++) {
            float a = time * 2 + i * 1.57f;
            p.setColor(Color.WHITE);
            p.setAlpha(200);
            c.drawCircle(x + (float) Math.cos(a) * 25, y + (float) Math.sin(a) * 25, 3, p);
        }
        p.setAlpha(255);

        tp.setTextSize(22);
        tp.setColor(Color.WHITE);
        tp.setFakeBoldText(true);
        c.drawText(po.name, x, y + 72, tp);
        tp.setTextSize(16);
        tp.setColor(Color.LTGRAY);
        tp.setFakeBoldText(false);
        c.drawText("Tier " + po.tier, x, y + 94, tp);
    }

    void drawDungeon(Canvas c) {
        c.drawColor(Color.rgb(10, 8, 16));
        c.save();
        c.translate(-camX, -camY);

        for (Corridor co : corridors) {
            p.setColor(Color.rgb(42, 34, 58));
            c.drawRect(co.x, co.y, co.x + co.w, co.y + co.h, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3);
            p.setColor(Color.rgb(90, 75, 120));
            c.drawRect(co.x, co.y, co.x + co.w, co.y + co.h, p);
            p.setStyle(Paint.Style.FILL);
        }

        for (int i = 0; i < rooms.size(); i++) {
            drawRoom(c, rooms.get(i), i);
        }

        for (Pool pl : pools) {
            if (pl.isTrap) {
                p.setColor(Color.rgb(150, 90, 30));
                p.setAlpha(180);
                c.drawCircle(pl.x, pl.y, pl.r, p);
                p.setColor(Color.YELLOW);
                p.setAlpha(100);
                c.drawCircle(pl.x, pl.y, pl.r * 0.6f, p);
            } else {
                p.setColor(Color.rgb(255, 80, 20));
                p.setAlpha(150);
                p.setMaskFilter(new BlurMaskFilter(15, BlurMaskFilter.Blur.NORMAL));
                c.drawCircle(pl.x, pl.y, pl.r, p);
                p.setMaskFilter(null);
                p.setColor(Color.YELLOW);
                p.setAlpha(180);
                c.drawCircle(pl.x, pl.y, pl.r * 0.7f, p);
            }
            p.setAlpha(255);
        }

        for (Drop d : drops) drawDrop(c, d);
        for (Enemy e : enemies) drawEnemy(c, e);
        for (Companion comp : companions) drawCompanion(c, comp);
        drawHero(c);

        for (Proj pr : projs) {
            p.setColor(pr.color);
            p.setAlpha(150);
            p.setMaskFilter(new BlurMaskFilter(10, BlurMaskFilter.Blur.NORMAL));
            c.drawCircle(pr.x, pr.y, 14, p);
            p.setMaskFilter(null);
            p.setColor(Color.WHITE);
            p.setAlpha(255);
            c.drawCircle(pr.x, pr.y, 5, p);
        }

        for (Part pa : parts) {
            float a = pa.life / pa.maxLife;
            p.setColor(pa.color);
            p.setAlpha((int) (255 * a));
            c.drawCircle(pa.x, pa.y, 4 * a + 2, p);
        }
        p.setAlpha(255);

        for (FNum f : fnums) {
            tp.setTextSize(f.big ? 50 : 30);
            tp.setColor(f.color);
            tp.setFakeBoldText(true);
            float alpha = Math.min(1, f.life * 2);
            tp.setAlpha((int) (255 * alpha));
            c.drawText(f.text, f.x, f.y, tp);
            tp.setAlpha(255);
        }
        c.restore();

        drawHud(c);
        drawAbilityBar(c);
        drawJoystick(c);
    }

    void drawRoom(Canvas c, Room r, int index) {
        Paint floor = new Paint(Paint.ANTI_ALIAS_FLAG);
        floor.setShader(new RadialGradient(r.cx, r.cy, r.w * 0.75f,
                Color.rgb(58, 48, 78), Color.rgb(26, 20, 38), Shader.TileMode.CLAMP));
        c.drawRect(r.x, r.y, r.x + r.w, r.y + r.h, floor);

        p.setColor(Color.argb(40, 150, 130, 180));
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1);
        for (float gx = r.x; gx <= r.x + r.w; gx += 60) c.drawLine(gx, r.y, gx, r.y + r.h, p);
        for (float gy = r.y; gy <= r.y + r.h; gy += 60) c.drawLine(r.x, gy, r.x + r.w, gy, p);
        p.setStyle(Paint.Style.FILL);

        Random dr = new Random((long) (r.x * 31 + r.y * 17 + index));
        for (int i = 0; i < 6; i++) {
            float px = r.x + 50 + dr.nextFloat() * (r.w - 100);
            float py = r.y + 50 + dr.nextFloat() * (r.h - 100);
            float rr = 8 + dr.nextFloat() * 12;
            p.setColor(Color.argb(90, 0, 0, 0));
            c.drawOval(new RectF(px - rr, py + rr * 0.4f, px + rr, py + rr * 1.2f), p);
            p.setColor(Color.rgb(70 + dr.nextInt(30), 60 + dr.nextInt(25), 85 + dr.nextInt(30)));
            c.drawCircle(px, py, rr, p);
            p.setColor(Color.argb(90, 255, 255, 255));
            c.drawCircle(px - rr * 0.3f, py - rr * 0.3f, rr * 0.35f, p);
        }

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(10);
        p.setColor(Color.rgb(70, 55, 95));
        c.drawRect(r.x, r.y, r.x + r.w, r.y + r.h, p);
        p.setStrokeWidth(3);
        p.setColor(Color.rgb(140, 115, 180));
        c.drawRect(r.x + 5, r.y + 5, r.x + r.w - 5, r.y + r.h - 5, p);
        p.setStyle(Paint.Style.FILL);

        drawTorch(c, r.cx, r.y + 20);
        drawTorch(c, r.cx, r.y + r.h - 20);
        drawTorch(c, r.x + 20, r.cy);
        drawTorch(c, r.x + r.w - 20, r.cy);
    }

    void drawTorch(Canvas c, float x, float y) {
        float flick = (float) Math.sin(time * 8 + x * 0.01f) * 0.15f + 1f;
        p.setColor(Color.rgb(255, 180, 80));
        p.setAlpha((int) (55 * flick));
        p.setMaskFilter(new BlurMaskFilter(28, BlurMaskFilter.Blur.NORMAL));
        c.drawCircle(x, y, 32, p);
        p.setMaskFilter(null);
        p.setAlpha(255);
        p.setColor(Color.rgb(255, 220, 100));
        c.drawCircle(x, y, 8 * flick, p);
        p.setColor(Color.rgb(255, 255, 220));
        c.drawCircle(x, y, 4 * flick, p);
    }

    int darker(int col) {
        return Color.rgb((Color.red(col) * 7) / 10,
                (Color.green(col) * 7) / 10,
                (Color.blue(col) * 7) / 10);
    }

    void drawHero(Canvas c) {
        if (hero == null) return;
        p.setColor(hero.color);
        p.setAlpha(50);
        p.setMaskFilter(new BlurMaskFilter(30, BlurMaskFilter.Blur.NORMAL));
        c.drawCircle(hero.x, hero.y, 45, p);
        p.setMaskFilter(null);
        p.setAlpha(255);
        boolean moving = Math.abs(joyDx) + Math.abs(joyDy) > 0.1f;
        drawHeroModel(c, hero.x, hero.y, hero.facing, moving, time * 10, hero);
        drawBar(c, hero.x - 32, hero.y - 62, 64, 10, hero.hp / hero.maxHp, Color.GREEN);
    }

    void drawHeroModel(Canvas c, float x, float y, float facing, boolean moving, float bob, Hero h) {
        p.setColor(Color.argb(90, 0, 0, 0));
        c.drawOval(new RectF(x - 22, y + 18, x + 22, y + 30), p);

        float legOff = moving ? (float) Math.sin(bob) * 5 : 0;
        p.setColor(Color.rgb(40, 30, 55));
        c.drawRoundRect(new RectF(x - 12 + legOff, y + 8, x - 4 + legOff, y + 22), 3, 3, p);
        c.drawRoundRect(new RectF(x + 4 - legOff, y + 8, x + 12 - legOff, y + 22), 3, 3, p);

        if (h.equip[SLOT_BOOTS] != null) {
            p.setColor(h.equip[SLOT_BOOTS].rarityColor());
            c.drawRoundRect(new RectF(x - 14 + legOff, y + 16, x - 4 + legOff, y + 25), 3, 3, p);
            c.drawRoundRect(new RectF(x + 4 - legOff, y + 16, x + 14 - legOff, y + 25), 3, 3, p);
        }

        p.setColor(h.color);
        c.drawRoundRect(new RectF(x - 16, y - 10, x + 16, y + 14), 8, 8, p);

        if (h.equip[SLOT_CHEST] != null) {
            p.setColor(h.equip[SLOT_CHEST].rarityColor());
            p.setAlpha(160);
            c.drawRoundRect(new RectF(x - 13, y - 8, x + 13, y + 10), 6, 6, p);
            p.setAlpha(255);
        }

        p.setColor(darker(h.color));
        c.drawCircle(x - 18, y - 2, 8, p);
        c.drawCircle(x + 18, y - 2, 8, p);

        p.setColor(Color.rgb(230, 200, 170));
        c.drawCircle(x, y - 16, 11, p);

        if (h.equip[SLOT_HELM] != null) {
            p.setColor(h.equip[SLOT_HELM].rarityColor());
            c.drawArc(new RectF(x - 13, y - 28, x + 13, y - 6), 180, 180, true, p);
        }

        float ex = (float) Math.cos(facing) * 4;
        float ey = (float) Math.sin(facing) * 3;
        p.setColor(Color.BLACK);
        c.drawCircle(x - 4 + ex, y - 16 + ey, 2, p);
        c.drawCircle(x + 4 + ex, y - 16 + ey, 2, p);

        int wcol = h.equip[SLOT_WEAPON] != null ? h.equip[SLOT_WEAPON].rarityColor() : Color.rgb(180, 180, 200);
        p.setColor(wcol);
        p.setStrokeWidth(5);
        p.setStrokeCap(Paint.Cap.ROUND);
        float wx = x + 14 + (float) Math.cos(facing) * 24;
        float wy = y + (float) Math.sin(facing) * 24;
        c.drawLine(x + 14, y, wx, wy, p);
        p.setStrokeCap(Paint.Cap.BUTT);

        if (h.equip[SLOT_RING] != null) {
            p.setColor(h.equip[SLOT_RING].rarityColor());
            c.drawCircle(x + 20, y + 4, 3, p);
        }
        if (h.equip[SLOT_AMULET] != null) {
            p.setColor(h.equip[SLOT_AMULET].rarityColor());
            c.drawCircle(x, y + 4, 3, p);
        }
    }

    void drawEnemy(Canvas c, Enemy e) {
        if (e.isBoss) {
            p.setColor(e.color);
            p.setAlpha(80);
            p.setMaskFilter(new BlurMaskFilter(38, BlurMaskFilter.Blur.NORMAL));
            c.drawCircle(e.x, e.y, e.r + 28, p);
            p.setMaskFilter(null);
            p.setAlpha(255);
        }
        if (e.slowTimer > 0) {
            p.setColor(Color.CYAN);
            p.setAlpha(90);
            c.drawCircle(e.x, e.y, e.r + 6, p);
            p.setAlpha(255);
        }
        drawEnemyModel(c, e);
        if (e.flash > 0) {
            p.setColor(Color.WHITE);
            p.setAlpha(180);
            c.drawCircle(e.x, e.y, e.r, p);
            p.setAlpha(255);
        }
        drawBar(c, e.x - e.r, e.y - e.r - 24, e.r * 2, 8, e.hp / e.maxHp,
                e.isBoss ? Color.MAGENTA : Color.RED);
        if (e.isBoss) {
            tp.setTextSize(22);
            tp.setColor(Color.RED);
            tp.setFakeBoldText(true);
            c.drawText("BOSS", e.x, e.y - e.r - 32, tp);
            p.setColor(Color.rgb(255, 200, 50));
            Path crown = new Path();
            float cy = e.y - e.r - 16;
            crown.moveTo(e.x - 30, cy);
            crown.lineTo(e.x - 30, cy - 22);
            crown.lineTo(e.x - 15, cy - 8);
            crown.lineTo(e.x, cy - 28);
            crown.lineTo(e.x + 15, cy - 8);
            crown.lineTo(e.x + 30, cy - 22);
            crown.lineTo(e.x + 30, cy);
            crown.close();
            c.drawPath(crown, p);
        }
    }

    void drawEnemyModel(Canvas c, Enemy e) {
        float x = e.x, y = e.y, r = e.r;
        p.setColor(Color.argb(80, 0, 0, 0));
        c.drawOval(new RectF(x - r * 0.8f, y + r * 0.5f, x + r * 0.8f, y + r * 0.95f), p);
        switch (e.type) {
            case 0: drawSlime(c, x, y, r, e); break;
            case 1: drawGoblin(c, x, y, r, e); break;
            case 2: drawSkeleton(c, x, y, r, e); break;
            case 3: drawOrc(c, x, y, r, e); break;
            case 4: drawWraith(c, x, y, r, e); break;
            case 5: drawDemon(c, x, y, r, e); break;
            case 6: drawCultist(c, x, y, r, e); break;
            case 7: drawGolem(c, x, y, r, e); break;
        }
    }

    void drawSlime(Canvas c, float x, float y, float r, Enemy e) {
        float wob = (float) Math.sin(time * 3 + x * 0.02f) * 3;
        p.setColor(e.color);
        c.drawCircle(x, y, r * 0.9f + wob * 0.3f, p);
        c.drawCircle(x - r * 0.4f, y + r * 0.2f, r * 0.62f, p);
        c.drawCircle(x + r * 0.4f, y + r * 0.2f, r * 0.62f, p);
        p.setColor(Color.argb(130, 255, 255, 255));
        c.drawCircle(x - r * 0.3f, y - r * 0.3f, r * 0.35f, p);
        p.setColor(Color.BLACK);
        c.drawCircle(x - r * 0.25f, y - r * 0.05f, r * 0.12f, p);
        c.drawCircle(x + r * 0.25f, y - r * 0.05f, r * 0.12f, p);
    }

    void drawGoblin(Canvas c, float x, float y, float r, Enemy e) {
        p.setColor(darker(e.color));
        Path earL = new Path();
        earL.moveTo(x - r * 0.4f, y - r * 0.5f);
        earL.lineTo(x - r * 0.95f, y - r * 0.9f);
        earL.lineTo(x - r * 0.25f, y - r * 0.85f);
        earL.close();
        c.drawPath(earL, p);

        Path earR = new Path();
        earR.moveTo(x + r * 0.4f, y - r * 0.5f);
        earR.lineTo(x + r * 0.95f, y - r * 0.9f);
        earR.lineTo(x + r * 0.25f, y - r * 0.85f);
        earR.close();
        c.drawPath(earR, p);

        p.setColor(e.color);
        c.drawRoundRect(new RectF(x - r * 0.6f, y - r * 0.3f, x + r * 0.6f, y + r * 0.85f), 6, 6, p);
        c.drawCircle(x, y - r * 0.5f, r * 0.55f, p);

        p.setColor(Color.YELLOW);
        c.drawCircle(x - r * 0.2f, y - r * 0.5f, r * 0.13f, p);
        c.drawCircle(x + r * 0.2f, y - r * 0.5f, r * 0.13f, p);
        p.setColor(Color.BLACK);
        c.drawCircle(x - r * 0.2f, y - r * 0.5f, r * 0.06f, p);
        c.drawCircle(x + r * 0.2f, y - r * 0.5f, r * 0.06f, p);
    }

    void drawSkeleton(Canvas c, float x, float y, float r, Enemy e) {
        p.setColor(Color.rgb(230, 230, 220));
        c.drawCircle(x, y - r * 0.3f, r * 0.55f, p);
        p.setColor(Color.BLACK);
        c.drawCircle(x - r * 0.2f, y - r * 0.35f, r * 0.15f, p);
        c.drawCircle(x + r * 0.2f, y - r * 0.35f, r * 0.15f, p);

        p.setColor(Color.rgb(230, 230, 220));
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(5);
        c.drawLine(x, y - r * 0.05f, x, y + r * 0.6f, p);
        c.drawLine(x - r * 0.4f, y + r * 0.15f, x + r * 0.4f, y + r * 0.15f, p);
        c.drawLine(x - r * 0.4f, y + r * 0.3f, x + r * 0.4f, y + r * 0.3f, p);
        c.drawLine(x - r * 0.4f, y + r * 0.45f, x + r * 0.4f, y + r * 0.45f, p);
        c.drawLine(x - r * 0.3f, y + r * 0.15f, x - r * 0.5f, y + r * 0.55f, p);
        c.drawLine(x + r * 0.3f, y + r * 0.15f, x + r * 0.5f, y + r * 0.55f, p);
        p.setStyle(Paint.Style.FILL);
    }

    void drawOrc(Canvas c, float x, float y, float r, Enemy e) {
        p.setColor(e.color);
        c.drawRoundRect(new RectF(x - r * 0.8f, y - r * 0.4f, x + r * 0.8f, y + r * 0.9f), 12, 12, p);
        c.drawCircle(x, y - r * 0.5f, r * 0.6f, p);

        p.setColor(Color.WHITE);
        Path tuskL = new Path();
        tuskL.moveTo(x - r * 0.28f, y - r * 0.25f);
        tuskL.lineTo(x - r * 0.38f, y + 0.02f);
        tuskL.lineTo(x - r * 0.1f, y - r * 0.18f);
        tuskL.close();
        c.drawPath(tuskL, p);

        Path tuskR = new Path();
        tuskR.moveTo(x + r * 0.28f, y - r * 0.25f);
        tuskR.lineTo(x + r * 0.38f, y + 0.02f);
        tuskR.lineTo(x + r * 0.1f, y - r * 0.18f);
        tuskR.close();
        c.drawPath(tuskR, p);

        p.setColor(Color.RED);
        c.drawCircle(x - r * 0.25f, y - r * 0.55f, r * 0.12f, p);
        c.drawCircle(x + r * 0.25f, y - r * 0.55f, r * 0.12f, p);
    }

    void drawWraith(Canvas c, float x, float y, float r, Enemy e) {
        float f = (float) Math.sin(time * 3 + x * 0.01f) * 5;
        p.setColor(e.color);
        p.setAlpha(170);
        Path body = new Path();
        body.moveTo(x - r * 0.7f, y - r * 0.2f);
        body.quadTo(x - r * 0.7f, y - r * 0.9f, x, y - r * 0.9f + f);
        body.quadTo(x + r * 0.7f, y - r * 0.9f + f, x + r * 0.7f, y - r * 0.2f);
        body.lineTo(x + r * 0.7f, y + r * 0.4f);
        for (int i = 0; i < 4; i++) {
            float wx = x + r * 0.7f - (i + 1) * r * 0.35f;
            body.quadTo(wx + r * 0.17f, y + r * 0.75f + f, wx, y + r * 0.4f);
        }
        body.close();
        c.drawPath(body, p);
        p.setAlpha(255);
        p.setColor(Color.rgb(255, 255, 200));
        c.drawCircle(x - r * 0.2f, y - r * 0.4f, r * 0.13f, p);
        c.drawCircle(x + r * 0.2f, y - r * 0.4f, r * 0.13f, p);
    }

    void drawDemon(Canvas c, float x, float y, float r, Enemy e) {
        p.setColor(Color.rgb(60, 20, 20));
        Path hornL = new Path();
        hornL.moveTo(x - r * 0.4f, y - r * 0.85f);
        hornL.lineTo(x - r * 0.62f, y - r * 1.35f);
        hornL.lineTo(x - r * 0.2f, y - r * 0.95f);
        hornL.close();
        c.drawPath(hornL, p);

        Path hornR = new Path();
        hornR.moveTo(x + r * 0.4f, y - r * 0.85f);
        hornR.lineTo(x + r * 0.62f, y - r * 1.35f);
        hornR.lineTo(x + r * 0.2f, y - r * 0.95f);
        hornR.close();
        c.drawPath(hornR, p);

        p.setColor(e.color);
        c.drawRoundRect(new RectF(x - r * 0.7f, y - r * 0.3f, x + r * 0.7f, y + r * 0.85f), 8, 8, p);
        c.drawCircle(x, y - r * 0.45f, r * 0.55f, p);

        p.setColor(Color.YELLOW);
        c.drawCircle(x - r * 0.2f, y - r * 0.45f, r * 0.11f, p);
        c.drawCircle(x + r * 0.2f, y - r * 0.45f, r * 0.11f, p);
    }

    void drawCultist(Canvas c, float x, float y, float r, Enemy e) {
        p.setColor(e.color);
        Path robe = new Path();
        robe.moveTo(x, y - r * 0.9f);
        robe.lineTo(x - r * 0.85f, y + r * 0.85f);
        robe.lineTo(x + r * 0.85f, y + r * 0.85f);
        robe.close();
        c.drawPath(robe, p);

        p.setColor(darker(e.color));
        c.drawCircle(x, y - r * 0.5f, r * 0.5f, p);

        p.setColor(Color.rgb(255, 200, 50));
        c.drawCircle(x - r * 0.15f, y - r * 0.5f, r * 0.09f, p);
        c.drawCircle(x + r * 0.15f, y - r * 0.5f, r * 0.09f, p);

        p.setColor(Color.rgb(120, 80, 40));
        p.setStrokeWidth(4);
        p.setStyle(Paint.Style.STROKE);
        c.drawLine(x + r * 0.65f, y - r * 0.85f, x + r * 0.75f, y + r * 0.85f, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.rgb(255, 150, 50));
        c.drawCircle(x + r * 0.7f, y - r * 0.95f, r * 0.16f, p);
    }

    void drawGolem(Canvas c, float x, float y, float r, Enemy e) {
        p.setColor(e.color);
        c.drawRoundRect(new RectF(x - r * 0.9f, y - r * 0.55f, x + r * 0.9f, y + r * 0.85f), 8, 8, p);
        c.drawRoundRect(new RectF(x - r * 0.6f, y - r * 1.1f, x + r * 0.6f, y - r * 0.35f), 8, 8, p);

        p.setColor(Color.rgb(60, 60, 60));
        p.setStrokeWidth(2);
        p.setStyle(Paint.Style.STROKE);
        c.drawLine(x - r * 0.35f, y - r * 0.5f, x - r * 0.1f, y - r * 0.15f, p);
        c.drawLine(x + r * 0.15f, y - r * 0.4f, x + r * 0.4f, y - r * 0.05f, p);
        c.drawLine(x - r * 0.5f, y + 0.1f, x - r * 0.3f, y + 0.4f, p);
        p.setStyle(Paint.Style.FILL);

        p.setColor(Color.rgb(255, 100, 0));
        c.drawCircle(x - r * 0.25f, y - r * 0.72f, r * 0.11f, p);
        c.drawCircle(x + r * 0.25f, y - r * 0.72f, r * 0.11f, p);
    }

    void drawCompanion(Canvas c, Companion comp) {
        p.setColor(Color.argb(80, 0, 0, 0));
        c.drawOval(new RectF(comp.x - 16, comp.y + 12, comp.x + 16, comp.y + 22), p);
        p.setColor(comp.color);
        c.drawCircle(comp.x, comp.y, 18, p);
        p.setColor(Color.WHITE);
        p.setAlpha(110);
        c.drawCircle(comp.x - 5, comp.y - 5, 6, p);
        p.setAlpha(255);
        drawBar(c, comp.x - 20, comp.y - 32, 40, 6, comp.hp / comp.maxHp, Color.CYAN);
    }

    void drawDrop(Canvas c, Drop d) {
        float pulse = (float) Math.sin(time * 4 + d.x * 0.01f) * 0.3f + 1f;
        p.setColor(d.item.rarityColor());
        p.setAlpha(60);
        c.drawOval(new RectF(d.x - 30 * pulse, d.y + 10, d.x + 30 * pulse, d.y + 30), p);
        p.setAlpha(255);

        Paint beam = new Paint();
        beam.setShader(new LinearGradient(d.x, d.y - 160, d.x, d.y + 20,
                Color.argb(0, 255, 255, 255),
                Color.argb(100, Color.red(d.item.rarityColor()),
                        Color.green(d.item.rarityColor()),
                        Color.blue(d.item.rarityColor())),
                Shader.TileMode.CLAMP));
        c.drawRect(d.x - 10, d.y - 160, d.x + 10, d.y + 20, beam);

        float bob = (float) Math.sin(time * 3 + d.x * 0.02f) * 4;
        drawItemIcon(c, d.x, d.y - 15 + bob, 22, d.item);

        tp.setTextSize(18);
        tp.setColor(d.item.rarityColor());
        tp.setFakeBoldText(true);
        c.drawText(d.item.name, d.x, d.y + 42, tp);
    }

    void drawItemIcon(Canvas c, float cx, float cy, float r, Item it) {
        p.setColor(it.rarityColor());
        p.setAlpha(80);
        c.drawCircle(cx, cy, r + 4, p);
        p.setAlpha(255);
        switch (it.slot) {
            case SLOT_WEAPON:
                p.setColor(Color.LTGRAY);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(4);
                c.drawLine(cx - r * 0.6f, cy + r * 0.6f, cx + r * 0.6f, cy - r * 0.6f, p);
                p.setStyle(Paint.Style.FILL);
                break;
            case SLOT_HELM:
                p.setColor(Color.LTGRAY);
                c.drawArc(new RectF(cx - r * 0.7f, cy - r * 0.5f, cx + r * 0.7f, cy + r * 0.5f), 180, 180, true, p);
                break;
            case SLOT_CHEST:
                p.setColor(Color.LTGRAY);
                c.drawRoundRect(new RectF(cx - r * 0.6f, cy - r * 0.7f, cx + r * 0.6f, cy + r * 0.7f), 6, 6, p);
                break;
            case SLOT_BOOTS:
                p.setColor(Color.LTGRAY);
                c.drawRect(cx - r * 0.5f, cy, cx - r * 0.1f, cy + r * 0.6f, p);
                c.drawRect(cx + r * 0.1f, cy, cx + r * 0.5f, cy + r * 0.6f, p);
                break;
            case SLOT_RING:
                p.setColor(Color.LTGRAY);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(4);
                c.drawCircle(cx, cy, r * 0.5f, p);
                p.setStyle(Paint.Style.FILL);
                break;
            case SLOT_AMULET:
                p.setColor(Color.LTGRAY);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(3);
                c.drawCircle(cx, cy - r * 0.2f, r * 0.3f, p);
                c.drawLine(cx, cy - r * 0.8f, cx, cy - r * 0.5f, p);
                p.setStyle(Paint.Style.FILL);
                break;
        }
        p.setColor(it.rarityColor());
        c.drawCircle(cx + r * 0.5f, cy + r * 0.5f, 4, p);
    }

    void drawBar(Canvas c, float x, float y, float w, float h, float pct, int color) {
        p.setColor(Color.rgb(30, 0, 0));
        c.drawRect(x, y, x + w, y + h, p);
        p.setColor(color);
        c.drawRect(x, y, x + w * Math.max(0, Math.min(1, pct)), y + h, p);
    }

    void drawHud(Canvas c) {
        p.setColor(Color.argb(190, 0, 0, 0));
        c.drawRect(0, 0, W, 150, p);
        p.setColor(Color.argb(200, 255, 200, 100));
        c.drawRect(0, 146, W, 150, p);

        tp.setTextSize(28);
        tp.setColor(Color.WHITE);
        tp.setFakeBoldText(true);
        tp.setTextAlign(Paint.Align.LEFT);
        c.drawText("HP " + (int) hero.hp + "/" + (int) hero.maxHp, 20, 42, tp);
        c.drawText("Lv " + hero.level, 20, 86, tp);
        tp.setTextAlign(Paint.Align.RIGHT);
        c.drawText("Gold " + gold, W - 20, 42, tp);
        c.drawText("Wave " + wave + "/3", W - 20, 86, tp);
        tp.setTextAlign(Paint.Align.CENTER);

        p.setColor(Color.rgb(30, 30, 50));
        c.drawRect(0, 150, W, 165, p);
        p.setColor(Color.rgb(100, 200, 255));
        c.drawRect(0, 150, W * (hero.xp / (float) hero.xpNeed), 165, p);

        drawCircleButton(c, W - 75, 75, 45, "X", Color.rgb(150, 60, 60));
    }

    void drawAbilityBar(Canvas c) {
        if (hero == null) return;
        for (int i = 0; i < 3; i++) {
            Ability a = hero.abilities[i];
            float bx = W - 80 - i * 110;
            float by = H - 80;
            float r = 52;
            boolean ready = a.timer <= 0;

            p.setColor(Color.argb(120, 0, 0, 0));
            c.drawCircle(bx + 3, by + 3, r + 4, p);

            p.setColor(ready ? a.color : Color.rgb(55, 55, 70));
            c.drawCircle(bx, by, r, p);

            if (!ready) {
                float pct = a.timer / a.cooldown;
                overlayPaint.setColor(Color.argb(160, 0, 0, 0));
                overlayPaint.setStyle(Paint.Style.FILL);
                tmpPath.reset();
                tmpPath.moveTo(bx, by);
                tmpPath.arcTo(new RectF(bx - r, by - r, bx + r, by + r), -90, 360 * pct, false);
                tmpPath.close();
                c.drawPath(tmpPath, overlayPaint);
            }

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(ready ? 4 : 2);
            p.setColor(ready ? Color.WHITE : Color.rgb(100, 100, 120));
            c.drawCircle(bx, by, r, p);
            p.setStyle(Paint.Style.FILL);

            if (ready) {
                p.setColor(a.color);
                p.setAlpha((int) (70 + 50 * (float) Math.sin(time * 5)));
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(3);
                c.drawCircle(bx, by, r + 6 + (float) Math.sin(time * 5) * 3, p);
                p.setStyle(Paint.Style.FILL);
                p.setAlpha(255);
            }

            tp.setTextSize(26);
            tp.setColor(Color.WHITE);
            tp.setFakeBoldText(true);
            c.drawText(a.shortName, bx, by + 6, tp);

            if (!ready) {
                tp.setTextSize(18);
                tp.setColor(Color.YELLOW);
                c.drawText((int) Math.ceil(a.timer) + "", bx, by + 26, tp);
            }
        }
    }

    void drawJoystick(Canvas c) {
        float bx = joyActive ? joyCx : 180;
        float by = joyActive ? joyCy : H - 200;

        p.setColor(Color.argb(35, 255, 255, 255));
        c.drawCircle(bx, by, JOY_RADIUS, p);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(5);
        p.setColor(Color.argb(120, 255, 255, 255));
        c.drawCircle(bx, by, JOY_RADIUS, p);
        p.setStyle(Paint.Style.FILL);

        p.setColor(Color.argb(220, 255, 220, 100));
        c.drawCircle(bx + joyDx * JOY_RADIUS, by + joyDy * JOY_RADIUS, 50, p);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3);
        p.setColor(Color.WHITE);
        c.drawCircle(bx + joyDx * JOY_RADIUS, by + joyDy * JOY_RADIUS, 50, p);
        p.setStyle(Paint.Style.FILL);
    }

    void drawCircleButton(Canvas c, float x, float y, float r, String label, int color) {
        p.setColor(Color.argb(120, 0, 0, 0));
        c.drawCircle(x + 3, y + 3, r + 3, p);
        p.setColor(color);
        c.drawCircle(x, y, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3);
        p.setColor(Color.WHITE);
        c.drawCircle(x, y, r, p);
        p.setStyle(Paint.Style.FILL);

        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(r * 0.75f);
        tp.setColor(Color.WHITE);
        tp.setFakeBoldText(true);
        c.drawText(label, x, y + r * 0.28f, tp);
    }

    void drawInventory(Canvas c) {
        c.drawColor(Color.rgb(18, 14, 26));

        p.setColor(Color.argb(200, 0, 0, 0));
        c.drawRect(0, 0, W, 100, p);

        tp.setTextSize(46);
        tp.setColor(Color.rgb(255, 210, 110));
        tp.setFakeBoldText(true);
        c.drawText("INVENTORY", W / 2f, 65, tp);

        float charX = W / 2f;
        float charY = H * 0.32f;

        p.setColor(Color.rgb(35, 26, 48));
        c.drawCircle(charX, charY + 30, 140, p);
        p.setColor(Color.rgb(55, 42, 75));
        c.drawCircle(charX, charY + 30, 110, p);
        p.setColor(Color.argb(120, 255, 220, 120));
        c.drawCircle(charX, charY + 30, 70, p);

        if (hero != null) {
            c.save();
            c.translate(charX, charY);
            c.scale(2.2f, 2.2f);
            drawHeroModel(c, 0, 0, (float) Math.PI / 2, false, 0, hero);
            c.restore();
        }

        float helmY = H * 0.16f;
        float midY = H * 0.30f;
        float midY2 = H * 0.42f;
        float bootsY = H * 0.52f;

        drawInvSlot(c, W * 0.50f, helmY, SLOT_HELM, "HELM");
        drawInvSlot(c, W * 0.13f, midY, SLOT_WEAPON, "WEAPON");
        drawInvSlot(c, W * 0.87f, midY, SLOT_RING, "RING");
        drawInvSlot(c, W * 0.13f, midY2, SLOT_CHEST, "CHEST");
        drawInvSlot(c, W * 0.87f, midY2, SLOT_AMULET, "AMULET");
        drawInvSlot(c, W * 0.50f, bootsY, SLOT_BOOTS, "BOOTS");

        if (hero != null) {
            tp.setTextSize(22);
            tp.setColor(Color.LTGRAY);
            tp.setFakeBoldText(false);
            c.drawText("DMG " + (int) hero.dmg + "  ·  HP " + (int) hero.maxHp
                    + "  ·  Crit " + (int) (hero.crit * 100) + "%  ·  Armor " + (int) (hero.armor * 100) + "%",
                    W / 2f, H * 0.58f - 30, tp);
        }

        tp.setTextSize(28);
        tp.setColor(Color.WHITE);
        tp.setFakeBoldText(true);
        tp.setTextAlign(Paint.Align.LEFT);
        c.drawText("BAG " + bag.size() + "/15", 25, H * 0.58f + 10, tp);
        tp.setTextAlign(Paint.Align.CENTER);

        int cols = 5;
        float bagGap = 10;
        float cellW = (W - 60) / (float) cols;
        float bagStartY = H * 0.58f + 30;
        float availableH = H - 120 - bagStartY;
        float cellH = availableH / 3f - bagGap;
        float cell = Math.min(cellW, cellH);
        if (cell < 40) cell = 40;
        float startX = (W - (cols * cell + (cols - 1) * bagGap)) / 2f;

        for (int i = 0; i < 15; i++) {
            int col = i % cols, row = i / cols;
            float sx = startX + col * (cell + bagGap);
            float sy = bagStartY + row * (cell + bagGap);

            p.setColor(Color.rgb(35, 28, 50));
            c.drawRoundRect(new RectF(sx, sy, sx + cell, sy + cell), 8, 8, p);
            p.setColor(Color.rgb(65, 55, 88));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2);
            c.drawRoundRect(new RectF(sx, sy, sx + cell, sy + cell), 8, 8, p);
            p.setStyle(Paint.Style.FILL);

            if (i < bag.size()) {
                Item it = bag.get(i);
                p.setColor(it.rarityColor());
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(3);
                c.drawRoundRect(new RectF(sx, sy, sx + cell, sy + cell), 8, 8, p);
                p.setStyle(Paint.Style.FILL);
                drawItemIcon(c, sx + cell / 2, sy + cell / 2, cell * 0.32f, it);
            }
        }

        drawButton(c, W / 2f, H - 80, W * 0.5f, 80, "CLOSE", Color.rgb(100, 100, 100));
    }

    void drawInvSlot(Canvas c, float x, float y, int slot, String label) {
        float sz = Math.min(110, W * 0.13f);
        p.setColor(Color.argb(120, 0, 0, 0));
        c.drawRoundRect(new RectF(x - sz / 2 + 3, y - sz / 2 + 3, x + sz / 2 + 3, y + sz / 2 + 3), 10, 10, p);
        p.setColor(Color.rgb(35, 28, 50));
        c.drawRoundRect(new RectF(x - sz / 2, y - sz / 2, x + sz / 2, y + sz / 2), 10, 10, p);

        Item it = hero != null ? hero.equip[slot] : null;
        if (it != null) {
            p.setColor(it.rarityColor());
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3);
            c.drawRoundRect(new RectF(x - sz / 2, y - sz / 2, x + sz / 2, y + sz / 2), 10, 10, p);
            p.setStyle(Paint.Style.FILL);
            drawItemIcon(c, x, y, sz * 0.38f, it);
        } else {
            p.setColor(Color.rgb(65, 55, 88));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2);
            c.drawRoundRect(new RectF(x - sz / 2, y - sz / 2, x + sz / 2, y + sz / 2), 10, 10, p);
            p.setStyle(Paint.Style.FILL);
            tp.setTextSize(18);
            tp.setColor(Color.rgb(110, 100, 140));
            tp.setFakeBoldText(true);
            c.drawText(label, x, y + 6, tp);
        }
    }

    void drawTalents(Canvas c) {
        c.drawColor(Color.rgb(25, 15, 35));
        tp.setTextSize(H * 0.045f);
        tp.setColor(Color.rgb(180, 130, 255));
        tp.setFakeBoldText(true);
        c.drawText("TALENTS", W / 2f, 100, tp);

        tp.setTextSize(30);
        tp.setColor(Color.rgb(255, 220, 100));
        tp.setFakeBoldText(false);
        c.drawText("Points: " + hero.talentPoints + "  Gold: " + gold, W / 2f, 160, tp);

        for (int i = 0; i < talents.size(); i++) {
            Talent t = talents.get(i);
            float cy = 240 + i * 110;
            int bg = t.rank >= t.maxRank ? Color.rgb(60, 60, 60) : Color.rgb(90, 60, 140);
            drawButton(c, W / 2f, cy, W * 0.85f, 95,
                    t.name + " [" + t.rank + "/" + t.maxRank + "] - " + t.cost + "g", bg);

            tp.setTextSize(18);
            tp.setColor(Color.LTGRAY);
            tp.setFakeBoldText(false);
            c.drawText("+" + (t.value * (int) t.value == t.value ? (int) t.value : t.value) + " " + t.stat,
                    W / 2f, cy + 28, tp);
        }

        drawButton(c, W / 2f, H - 80, W * 0.5f, 90, "BACK", Color.rgb(100, 100, 100));
    }

    void drawSmith(Canvas c) {
        c.drawColor(Color.rgb(35, 20, 10));
        tp.setTextSize(H * 0.045f);
        tp.setColor(Color.rgb(255, 180, 100));
        tp.setFakeBoldText(true);
        c.drawText("BLACKSMITH", W / 2f, 100, tp);

        tp.setTextSize(30);
        tp.setColor(Color.rgb(255, 220, 100));
        tp.setFakeBoldText(false);
        c.drawText("Gold: " + gold, W / 2f, 160, tp);
        c.drawText("DMG: " + (int) hero.dmg + "  Crit: " + (int) (hero.crit * 100) + "%", W / 2f, 210, tp);

        drawButton(c, W / 2f, 360, W * 0.75f, 130, "UPGRADE WEAPON (+5 dmg)", Color.rgb(200, 100, 50));
        tp.setTextSize(24);
        tp.setColor(Color.LTGRAY);
        c.drawText("100 gold", W / 2f, 470, tp);

        drawButton(c, W / 2f, 600, W * 0.75f, 130, "ENCHANT (+3% crit)", Color.rgb(180, 60, 180));
        tp.setTextSize(24);
        c.drawText("200 gold", W / 2f, 710, tp);

        drawButton(c, W / 2f, H - 80, W * 0.5f, 90, "BACK", Color.rgb(100, 100, 100));
    }

    void drawJeweler(Canvas c) {
        c.drawColor(Color.rgb(20, 25, 40));
        tp.setTextSize(H * 0.045f);
        tp.setColor(Color.rgb(150, 200, 255));
        tp.setFakeBoldText(true);
        c.drawText("JEWELER", W / 2f, 100, tp);

        tp.setTextSize(30);
        tp.setColor(Color.rgb(255, 220, 100));
        tp.setFakeBoldText(false);
        c.drawText("Gold: " + gold, W / 2f, 160, tp);
        c.drawText("HP: " + (int) hero.maxHp + "  Regen: " + (int) hero.regen, W / 2f, 210, tp);

        drawButton(c, W / 2f, 360, W * 0.75f, 130, "ADD RUBY (+30 HP)", Color.rgb(200, 60, 100));
        tp.setTextSize(24);
        tp.setColor(Color.LTGRAY);
        c.drawText("120 gold", W / 2f, 470, tp);

        drawButton(c, W / 2f, 600, W * 0.75f, 130, "ADD SAPPHIRE (+2 regen)", Color.rgb(60, 130, 220));
        tp.setTextSize(24);
        c.drawText("150 gold", W / 2f, 710, tp);

        drawButton(c, W / 2f, H - 80, W * 0.5f, 90, "BACK", Color.rgb(100, 100, 100));
    }

    void drawTavern(Canvas c) {
        c.drawColor(Color.rgb(35, 25, 20));
        tp.setTextSize(H * 0.045f);
        tp.setColor(Color.rgb(255, 200, 120));
        tp.setFakeBoldText(true);
        c.drawText("TAVERN", W / 2f, 100, tp);

        tp.setTextSize(30);
        tp.setColor(Color.rgb(255, 220, 100));
        tp.setFakeBoldText(false);
        c.drawText("Gold: " + gold + "  Companions: " + companions.size() + "/3", W / 2f, 160, tp);

        String[] names = {"Warrior", "Mage", "Healer"};
        int[] costs = {150, 200, 180};
        int[] colors = {
                Color.rgb(200, 80, 80),
                Color.rgb(80, 140, 220),
                Color.rgb(80, 200, 120)
        };
        for (int i = 0; i < 3; i++) {
            float cy = 280 + i * 140;
            drawButton(c, W / 2f, cy, W * 0.72f, 110, names[i] + " - " + costs[i] + "g", colors[i]);
        }

        drawButton(c, W / 2f, H - 80, W * 0.5f, 90, "BACK", Color.rgb(100, 100, 100));
    }

    void drawDead(Canvas c) {
        c.drawColor(Color.rgb(30, 0, 0));
        tp.setTextSize(H * 0.09f);
        tp.setColor(Color.RED);
        tp.setFakeBoldText(true);
        tp.setShadowLayer(15, 0, 0, Color.rgb(255, 100, 0));
        c.drawText("YOU DIED", W / 2f, H * 0.4f, tp);
        tp.clearShadowLayer();

        tp.setTextSize(H * 0.035f);
        tp.setColor(Color.WHITE);
        tp.setFakeBoldText(false);
        c.drawText("Kills: " + kills, W / 2f, H * 0.55f, tp);
        c.drawText("Gold: " + gold, W / 2f, H * 0.60f, tp);
        c.drawText("Level: " + hero.level, W / 2f, H * 0.65f, tp);

        drawButton(c, W / 2f, H * 0.78f, W * 0.6f, 110, "CONTINUE", Color.rgb(100, 200, 100));
    }

    void drawButton(Canvas c, float cx, float cy, float w, float h, String label, int color) {
        p.setColor(Color.argb(120, 0, 0, 0));
        c.drawRoundRect(new RectF(cx - w / 2 + 4, cy - h / 2 + 4, cx + w / 2 + 4, cy + h / 2 + 4), 15, 15, p);
        p.setColor(color);
        c.drawRoundRect(new RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), 15, 15, p);
        p.setColor(Color.argb(70, 255, 255, 255));
        c.drawRoundRect(new RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy - h / 4), 15, 15, p);

        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(h * 0.4f);
        tp.setColor(Color.WHITE);
        tp.setFakeBoldText(true);
        tp.setShadowLayer(3, 2, 2, Color.BLACK);
        c.drawText(label, cx, cy + h * 0.14f, tp);
        tp.clearShadowLayer();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        float x = ev.getX(), y = ev.getY();

        if (scene == SCENE_DUNGEON || scene == SCENE_CITY) {
            if (action == MotionEvent.ACTION_DOWN) {
                if (scene == SCENE_DUNGEON) {
                    float exDx = x - (W - 75), exDy = y - 75;
                    if (exDx * exDx + exDy * exDy < 55 * 55) {
                        returnToCity();
                        return true;
                    }
                    for (int i = 0; i < 3; i++) {
                        float bx = W - 80 - i * 110, by = H - 80;
                        if ((x - bx) * (x - bx) + (y - by) * (y - by) < 60 * 60) {
                            useAbility(i);
                            return true;
                        }
                    }
                } else if (scene == SCENE_CITY) {
                    if (y < 200) {
                        float invDx = x - W * 0.14f, invDy = y - 152;
                        if (invDx * invDx + invDy * invDy < 50 * 50) {
                            scene = SCENE_INV;
                            sound.play("click");
                            return true;
                        }
                        float talDx = x - W * 0.86f, talDy = y - 152;
                        if (talDx * talDx + talDy * talDy < 50 * 50) {
                            scene = SCENE_TALENTS;
                            sound.play("click");
                            return true;
                        }
                        return true;
                    }
                }
                if (x < W * 0.55f && y > H * 0.35f) {
                    joyActive = true;
                    joyCx = x;
                    joyCy = y;
                    joyDx = 0;
                    joyDy = 0;
                }
            } else if (action == MotionEvent.ACTION_MOVE && joyActive) {
                float dx = x - joyCx, dy = y - joyCy;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                if (d > JOY_RADIUS) {
                    dx = dx / d * JOY_RADIUS;
                    dy = dy / d * JOY_RADIUS;
                }
                joyDx = dx / JOY_RADIUS;
                joyDy = dy / JOY_RADIUS;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                joyActive = false;
                joyDx = 0;
                joyDy = 0;
            }
            return true;
        }

        if (action == MotionEvent.ACTION_DOWN) {
            handleTap(x, y);
            return true;
        }
        return super.onTouchEvent(ev);
    }

    void handleTap(float x, float y) {
        switch (scene) {
            case SCENE_MENU:
                if (hero != null && y > H * 0.65f && y < H * 0.80f) {
                    scene = SCENE_CITY;
                    sound.play("click");
                    return;
                }
                if (y > H * 0.80f && y < H * 0.93f) {
                    hero = null;
                    scene = SCENE_CLASS;
                    sound.play("click");
                    return;
                }
                break;
            case SCENE_CLASS:
                for (int i = 0; i < 4; i++) {
                    float cy = H * 0.28f + i * H * 0.145f;
                    if (y > cy - H * 0.06f && y < cy + H * 0.06f) {
                        selectedClass = i;
                        scene = SCENE_SPEC;
                        sound.play("click");
                        return;
                    }
                }
                break;
            case SCENE_SPEC:
                for (int i = 0; i < 3; i++) {
                    float cy = H * 0.28f + i * H * 0.19f;
                    if (y > cy - H * 0.06f && y < cy + H * 0.06f) {
                        selectedSpec = i;
                        createHero();
                        sound.play("levelup");
                        return;
                    }
                }
                break;
            case SCENE_INV:
                handleInvTap(x, y);
                break;
            case SCENE_TALENTS:
                for (int i = 0; i < talents.size(); i++) {
                    float cy = 240 + i * 110;
                    if (y > cy - 48 && y < cy + 48) {
                        buyTalent(i);
                        return;
                    }
                }
                if (y > H - 125 && y < H - 35) scene = SCENE_CITY;
                break;
            case SCENE_SMITH:
                if (y > 295 && y < 425 && gold >= 100) {
                    gold -= 100;
                    hero.dmg += 5;
                    sound.play("levelup");
                } else if (y > 535 && y < 665 && gold >= 200) {
                    gold -= 200;
                    hero.crit += 0.03f;
                    sound.play("levelup");
                } else if (y > H - 125) {
                    scene = SCENE_CITY;
                }
                break;
            case SCENE_JEWELER:
                if (y > 295 && y < 425 && gold >= 120) {
                    gold -= 120;
                    hero.maxHp += 30;
                    hero.hp += 30;
                    sound.play("levelup");
                } else if (y > 535 && y < 665 && gold >= 150) {
                    gold -= 150;
                    hero.regen += 2;
                    sound.play("levelup");
                } else if (y > H - 125) {
                    scene = SCENE_CITY;
                }
                break;
            case SCENE_TAVERN:
                for (int i = 0; i < 3; i++) {
                    float cy = 280 + i * 140;
                    if (y > cy - 55 && y < cy + 55) {
                        hireCompanion(i);
                        return;
                    }
                }
                if (y > H - 125) scene = SCENE_CITY;
                break;
            case SCENE_DEAD:
                if (y > H * 0.72f && y < H * 0.85f) reviveAtCity();
                break;
        }
    }

    void handleInvTap(float x, float y) {
        if (y > H - 125 && y < H - 35) {
            scene = SCENE_CITY;
            return;
        }

        float helmY = H * 0.16f;
        float midY = H * 0.30f;
        float midY2 = H * 0.42f;
        float bootsY = H * 0.52f;
        float[][] slots = {
                {W * 0.50f, helmY},
                {W * 0.13f, midY},
                {W * 0.87f, midY},
                {W * 0.13f, midY2},
                {W * 0.87f, midY2},
                {W * 0.50f, bootsY}
        };
        int[] slotIds = {SLOT_HELM, SLOT_WEAPON, SLOT_RING, SLOT_CHEST, SLOT_AMULET, SLOT_BOOTS};

        for (int i = 0; i < slots.length; i++) {
            float dx = x - slots[i][0], dy = y - slots[i][1];
            if (dx * dx + dy * dy < 65 * 65) {
                unequipItem(slotIds[i]);
                return;
            }
        }

        int cols = 5;
        float bagGap = 10;
        float cellW = (W - 60) / (float) cols;
        float bagStartY = H * 0.58f + 30;
        float availableH = H - 120 - bagStartY;
        float cellH = availableH / 3f - bagGap;
        float cell = Math.min(cellW, cellH);
        if (cell < 40) cell = 40;
        float startX = (W - (cols * cell + (cols - 1) * bagGap)) / 2f;

        for (int i = 0; i < bag.size() && i < 15; i++) {
            int col = i % cols, row = i / cols;
            float sx = startX + col * (cell + bagGap);
            float sy = bagStartY + row * (cell + bagGap);
            if (x > sx && x < sx + cell && y > sy && y < sy + cell) {
                equipItem(bag.get(i));
                return;
            }
        }
    }

    void hireCompanion(int idx) {
        if (companions.size() >= 3) return;
        int[] costs = {150, 200, 180};
        if (gold < costs[idx]) return;
        gold -= costs[idx];
        Companion c = new Companion();
        c.x = hero.x + 60;
        c.y = hero.y;
        switch (idx) {
            case 0:
                c.maxHp = c.hp = 150;
                c.dmg = 12;
                c.speed = 200;
                c.atkSpeed = 0.8f;
                c.color = Color.rgb(200, 80, 80);
                c.name = "Warrior";
                break;
            case 1:
                c.maxHp = c.hp = 80;
                c.dmg = 18;
                c.speed = 180;
                c.atkSpeed = 0.6f;
                c.color = Color.rgb(80, 140, 220);
                c.name = "Mage";
                break;
            case 2:
                c.maxHp = c.hp = 100;
                c.dmg = 8;
                c.speed = 220;
                c.atkSpeed = 0.5f;
                c.color = Color.rgb(80, 200, 120);
                c.name = "Healer";
                c.heal = 8;
                break;
        }
        c.atkCd = 0;
        c.healCd = 0;
        c.temporary = false;
        companions.add(c);
        sound.play("coin");
    }

    void reset() {
        hero = null;
        gold = 0;
        kills = 0;
        enemies.clear();
        projs.clear();
        parts.clear();
        drops.clear();
        companions.clear();
        pools.clear();
        prefs.edit().clear().apply();
    }

    float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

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

            JSONObject hs = new JSONObject();
            hs.put("maxHp", hero.maxHp);
            hs.put("dmg", hero.dmg);
            hs.put("regen", hero.regen);
            hs.put("speed", hero.speed);
            hs.put("crit", hero.crit);
            hs.put("atkSpeed", hero.atkSpeed);
            hs.put("armor", hero.armor);
            hs.put("goldMult", hero.goldMult);
            hs.put("lifesteal", hero.lifesteal);
            hs.put("chainChance", hero.chainChance);
            o.put("hero", hs);

            JSONArray eq = new JSONArray();
            for (Item it : hero.equip) {
                if (it == null) eq.put(JSONObject.NULL);
                else eq.put(itemToJson(it));
            }
            o.put("equip", eq);

            JSONArray ba = new JSONArray();
            for (Item it : bag) ba.put(itemToJson(it));
            o.put("bag", ba);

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
        it.hp = (float) o.getDouble("hp");
        it.dmg = (float) o.getDouble("dmg");
        it.crit = (float) o.getDouble("crit");
        it.speed = (float) o.getDouble("speed");
        it.regen = (float) o.getDouble("regen");
        it.armor = (float) o.getDouble("armor");
        it.lifesteal = (float) o.getDouble("lifesteal");
        it.chain = (float) o.getDouble("chain");
        JSONArray af = o.getJSONArray("affixes");
        for (int i = 0; i < af.length(); i++) it.affixes.add(af.getString(i));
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
            h.maxHp = (float) hs.getDouble("maxHp");
            h.dmg = (float) hs.getDouble("dmg");
            h.regen = (float) hs.getDouble("regen");
            h.speed = (float) hs.getDouble("speed");
            h.crit = (float) hs.getDouble("crit");
            h.atkSpeed = (float) hs.getDouble("atkSpeed");
            h.armor = (float) hs.getDouble("armor");
            h.goldMult = (float) hs.getDouble("goldMult");
            h.lifesteal = (float) hs.optDouble("lifesteal", 0);
            h.chainChance = (float) hs.optDouble("chainChance", 0);
            h.hp = h.maxHp;
            h.x = W / 2f;
            h.y = H * 0.5f;
            h.tx = h.x;
            h.ty = h.y;

            JSONArray eq = o.getJSONArray("equip");
            for (int i = 0; i < eq.length() && i < 6; i++) {
                if (!eq.isNull(i)) {
                    h.equip[i] = itemFromJson(eq.getJSONObject(i));
                    h.applyItem(h.equip[i]);
                }
            }
            JSONArray ba = o.getJSONArray("bag");
            for (int i = 0; i < ba.length(); i++) bag.add(itemFromJson(ba.getJSONObject(i)));
            JSONArray tr = o.getJSONArray("talents");
            for (int i = 0; i < tr.length() && i < talents.size(); i++) talents.get(i).rank = tr.getInt(i);
            gold = o.getInt("gold");
            kills = o.getInt("kills");
            hero = h;
        } catch (Exception e) {}
    }

    static class Interactable {
        float x, y, radius;
        int type, index;
    }

    static class Hero {
        int classId, spec;
        float x, y, tx, ty, facing = (float) Math.PI / 2;
        float hp, maxHp, dmg, crit, atkSpeed, atkCd, speed, regen, armor, goldMult;
        float lifesteal = 0, chainChance = 0;
        float rallyTimer = 0, evadeTimer = 0;
        int color, level = 1, xp = 0, xpNeed = 100, talentPoints = 0;
        Item[] equip = new Item[6];
        Ability[] abilities = new Ability[3];

        Hero(int c, int s) {
            classId = c;
            spec = s;
            regen = 1;
            crit = 0;
            atkCd = 0;
            goldMult = 1;

            switch (c) {
                case C_WARRIOR:
                    maxHp = 250; dmg = 16; atkSpeed = 0.5f; speed = 200;
                    color = Color.rgb(200, 60, 60); armor = 0.15f;
                    break;
                case C_MAGE:
                    maxHp = 150; dmg = 26; atkSpeed = 0.7f; speed = 180;
                    color = Color.rgb(80, 130, 220); armor = 0.05f;
                    break;
                case C_HUNTER:
                    maxHp = 180; dmg = 20; atkSpeed = 0.35f; speed = 240;
                    color = Color.rgb(80, 180, 80); armor = 0.10f;
                    break;
                case C_NECRO:
                    maxHp = 170; dmg = 22; atkSpeed = 0.6f; speed = 190;
                    color = Color.rgb(140, 80, 200); armor = 0.08f;
                    break;
            }

            if (c == C_WARRIOR) {
                if (s == 0) { dmg *= 1.25f; maxHp *= 0.85f; }
                else if (s == 1) { maxHp *= 1.4f; armor += 0.15f; dmg *= 0.85f; }
                else { dmg *= 1.1f; maxHp *= 1.1f; atkSpeed *= 0.9f; }
            } else if (c == C_MAGE) {
                if (s == 0) dmg *= 1.3f;
                else if (s == 1) { armor += 0.1f; dmg *= 1.15f; }
                else { atkSpeed *= 0.85f; dmg *= 1.2f; }
            } else if (c == C_HUNTER) {
                if (s == 0) { crit += 0.15f; dmg *= 1.15f; }
                else if (s == 1) maxHp *= 1.15f;
                else { speed *= 1.2f; crit += 0.1f; }
            } else {
                if (s == 0) dmg *= 1.15f;
                else if (s == 1) regen += 3;
                else { dmg *= 1.2f; armor += 0.05f; }
            }

            hp = maxHp;
            setupAbilities();
        }

        void setupAbilities() {
            switch (classId) {
                case C_WARRIOR:
                    abilities[0] = new Ability("Whirlwind", "WW", "AoE", 3f, Color.rgb(200, 60, 60));
                    abilities[1] = new Ability("Charge", "CH", "Dash", 6f, Color.rgb(200, 120, 60));
                    abilities[2] = new Ability("Rally", "RL", "Heal", 15f, Color.rgb(80, 200, 100));
                    break;
                case C_MAGE:
                    abilities[0] = new Ability("Fireball", "FB", "Burst", 3f, Color.rgb(220, 120, 40));
                    abilities[1] = new Ability("Frost Nova", "FN", "Slow", 8f, Color.rgb(80, 180, 220));
                    abilities[2] = new Ability("Teleport", "TP", "Blink", 10f, Color.rgb(120, 80, 220));
                    break;
                case C_HUNTER:
                    abilities[0] = new Ability("Multi-shot", "MS", "Burst", 4f, Color.rgb(100, 200, 100));
                    abilities[1] = new Ability("Trap", "TR", "Ground", 8f, Color.rgb(180, 140, 60));
                    abilities[2] = new Ability("Evasion", "EV", "Dodge", 15f, Color.rgb(200, 200, 100));
                    break;
                case C_NECRO:
                    abilities[0] = new Ability("Summon", "SM", "Pet", 12f, Color.rgb(180, 180, 180));
                    abilities[1] = new Ability("Bone Spear", "BS", "Pierce", 5f, Color.rgb(220, 220, 220));
                    abilities[2] = new Ability("Life Drain", "LD", "Drain", 10f, Color.rgb(180, 60, 120));
                    break;
            }
        }

        void applyItem(Item it) {
            maxHp += it.hp;
            dmg += it.dmg;
            crit += it.crit;
            speed += it.speed;
            regen += it.regen;
            armor = Math.min(0.75f, armor + it.armor);
            lifesteal += it.lifesteal;
            chainChance += it.chain;
            if (hp > maxHp) hp = maxHp;
        }

        void removeItem(Item it) {
            maxHp -= it.hp;
            dmg -= it.dmg;
            crit -= it.crit;
            speed -= it.speed;
            regen -= it.regen;
            armor = Math.max(0, armor - it.armor);
            lifesteal -= it.lifesteal;
            chainChance -= it.chain;
            if (hp > maxHp) hp = maxHp;
        }
    }

    static class Ability {
        String name, shortName, desc;
        float cooldown, timer;
        int color;

        Ability(String n, String sn, String d, float cd, int col) {
            name = n;
            shortName = sn;
            desc = d;
            cooldown = cd;
            color = col;
            timer = 0;
        }
    }

    static class Enemy {
        float x, y, hp, maxHp, dmg, r, speed, atkCd, flash;
        float spellCd, chargeCd, chargeVx, chargeVy, chargeTime, slowTimer;
        int type, gold, color, bossType;
        boolean isBoss, charging;
    }

    static class Proj {
        float x, y, vx, vy, dmg, life = 3;
        int color;
        boolean hostile, crit, pierce, fromPlayer;

        Proj(float x, float y, float vx, float vy, float dmg, int color, boolean hostile, boolean crit) {
            this.x = x;
            this.y = y;
            this.vx = vx;
            this.vy = vy;
            this.dmg = dmg;
            this.color = color;
            this.hostile = hostile;
            this.crit = crit;
            this.fromPlayer = !hostile;
        }
    }

    static class Part {
        float x, y, vx, vy, life, maxLife;
        int color;
    }

    static class Pool {
        float x, y, r, maxR, dmg, life = 3, hitCd = 0.5f;
        boolean isTrap;
    }

    static class Drop {
        float x, y;
        Item item;
    }

    static class Companion {
        float x, y, hp, maxHp, dmg, speed, atkSpeed, atkCd;
        float heal, healCd = 0, life = 0;
        int color;
        String name;
        boolean temporary;
    }

    static class Portal {
        String name;
        int color, tier;

        Portal(String n, int c, int t) {
            name = n;
            color = c;
            tier = t;
        }
    }

    static class Room {
        float x, y, w, h, cx, cy;
    }

    static class Corridor {
        float x, y, w, h;
    }

    static class Talent {
        String name, stat;
        float value;
        int rank, maxRank, cost;

        Talent(String n, String s, float v, int m, int c) {
            name = n;
            stat = s;
            value = v;
            maxRank = m;
            cost = c;
        }
    }

    static class FNum {
        float x, y, life = 1.2f;
        String text;
        int color;
        boolean big;

        FNum(float x, float y, float val, boolean crit, boolean hostile) {
            this.x = x;
            this.y = y;
            this.text = "-" + (int) val;
            this.color = hostile ? Color.RED : (crit ? Color.YELLOW : Color.WHITE);
            this.big = crit;
        }

        FNum(float x, float y, String txt, boolean crit, boolean hostile, boolean isText) {
            this.x = x;
            this.y = y;
            this.text = txt;
            this.color = Color.GREEN;
            this.big = true;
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
                case R_COMMON: return Color.rgb(200, 200, 200);
                case R_MAGIC: return Color.rgb(100, 150, 255);
                case R_RARE: return Color.rgb(255, 220, 100);
                case R_LEGEND: return Color.rgb(255, 130, 50);
            }
            return Color.WHITE;
        }

        static Item generate(Random rng, int tier, int classId) {
            Item it = new Item();
            it.slot = rng.nextInt(6);
            float rr = rng.nextFloat();
            it.rarity = rr < 0.05f + tier * 0.02f ? R_LEGEND :
                        rr < 0.15f + tier * 0.05f ? R_RARE :
                        rr < 0.4f ? R_MAGIC : R_COMMON;
            float s = 1 + tier * 0.4f;

            String[] wn = {"Rusty Blade", "Iron Sword", "Steel Blade", "Runed Weapon", "Dragonfang", "Soulreaper"};
            String[] hn = {"Cloth Cap", "Leather Helm", "Iron Helm", "Steel Helm", "Crown", "Demon Mask"};
            String[] cn = {"Tunic", "Leather Armor", "Chainmail", "Plate", "Dragonhide", "Runic Armor"};
            String[] bn = {"Sandals", "Leather Boots", "Iron Greaves", "Steel Boots", "Winged Boots", "Hellwalkers"};
            String[] rn = {"Simple Ring", "Silver Ring", "Gold Ring", "Jeweled Ring", "Seal of Power", "Signet of Kings"};
            String[] an = {"Wooden Charm", "Silver Pendant", "Gold Amulet", "Jeweled Amulet", "Heart of Fire", "Soulstone"};

            int ni = Math.min(5, tier + (it.rarity >= R_RARE ? 1 : 0));
            switch (it.slot) {
                case SLOT_WEAPON:
                    it.name = wn[ni];
                    it.dmg = (8 + rng.nextInt(10)) * s;
                    break;
                case SLOT_HELM:
                    it.name = hn[ni];
                    it.hp = (20 + rng.nextInt(20)) * s;
                    it.armor = 0.03f * s;
                    break;
                case SLOT_CHEST:
                    it.name = cn[ni];
                    it.hp = (40 + rng.nextInt(30)) * s;
                    it.armor = 0.05f * s;
                    break;
                case SLOT_BOOTS:
                    it.name = bn[ni];
                    it.speed = 10 + rng.nextInt(20);
                    it.armor = 0.02f * s;
                    break;
                case SLOT_RING:
                    it.name = rn[ni];
                    it.dmg = (3 + rng.nextInt(5)) * s;
                    it.crit = 0.02f * s;
                    break;
                case SLOT_AMULET:
                    it.name = an[ni];
                    it.hp = (15 + rng.nextInt(15)) * s;
                    it.regen = 1 + rng.nextInt(2);
                    break;
            }

            if (it.rarity >= R_MAGIC) { it.dmg *= 1.2f; it.hp *= 1.2f; }
            if (it.rarity >= R_RARE) { it.dmg *= 1.25f; it.hp *= 1.25f; it.crit += 0.02f; }
            if (it.rarity == R_LEGEND) { it.dmg *= 1.3f; it.hp *= 1.3f; it.regen += 2; }

            int numAffixes = it.rarity == R_COMMON ? 0 :
                             it.rarity == R_MAGIC ? 1 :
                             it.rarity == R_RARE ? 2 : 3;
            String[] affixPool = {
                    "of the Bear", "of Fury", "of Speed",
                    "of the Titan", "of Flames", "of Storms", "of the Vampire"
            };
            for (int i = 0; i < numAffixes; i++) {
                String af = affixPool[rng.nextInt(affixPool.length)];
                if (it.affixes.contains(af)) continue;
                it.affixes.add(af);
                switch (af) {
                    case "of the Bear": it.hp += 30 * s; break;
                    case "of Fury": it.dmg += 5 * s; break;
                    case "of Speed": it.speed += 15; break;
                    case "of the Titan": it.armor += 0.03f; break;
                    case "of the Vampire": it.lifesteal += 0.05f; break;
                    case "of Storms": it.chain += 0.15f; break;
                    case "of Flames": it.dmg += 8 * s; break;
                }
            }

            StringBuilder sb = new StringBuilder();
            if (it.dmg > 0) sb.append("+").append((int) it.dmg).append(" dmg ");
            if (it.hp > 0) sb.append("+").append((int) it.hp).append(" hp ");
            if (it.crit > 0) sb.append("+").append((int) (it.crit * 100)).append("% crit ");
            if (it.speed > 0) sb.append("+").append((int) it.speed).append(" spd ");
            if (it.regen > 0) sb.append("+").append((int) it.regen).append(" regen ");
            if (it.armor > 0) sb.append("+").append((int) (it.armor * 100)).append("% arm ");
            it.stats = sb.toString().trim();
            return it;
        }
    }

    static class SoundEngine {
        int sr = 22050;
        Map<String, short[]> sounds = new HashMap<>();
        boolean enabled = true;

        SoundEngine() {
            sounds.put("hit", tone(180, 0.08f, 0.25f));
            sounds.put("crit", tone(420, 0.12f, 0.35f));
            sounds.put("kill", tone(140, 0.15f, 0.3f));
            sounds.put("boss", tone(70, 0.4f, 0.5f));
            sounds.put("dead", arp(new int[]{400, 300, 200, 100}, 0.12f, 0.4f));
            sounds.put("levelup", arp(new int[]{523, 659, 784, 1047}, 0.08f, 0.4f));
            sounds.put("coin", arp(new int[]{880, 1320}, 0.06f, 0.3f));
            sounds.put("portal", arp(new int[]{200, 300, 400, 500}, 0.1f, 0.3f));
            sounds.put("click", tone(600, 0.03f, 0.2f));
            sounds.put("item", arp(new int[]{660, 880, 1320}, 0.05f, 0.35f));
        }

        short[] tone(int freq, float dur, float vol) {
            int n = (int) (dur * sr);
            short[] b = new short[n];
            for (int i = 0; i < n; i++) {
                float t = i / (float) sr;
                float env = (float) Math.exp(-4f * i / n);
                b[i] = (short) (Math.sin(2 * Math.PI * freq * t) * env * vol * Short.MAX_VALUE);
            }
            return b;
        }

        short[] arp(int[] freqs, float durEach, float vol) {
            int n = (int) (durEach * freqs.length * sr);
            short[] b = new short[n];
            int spn = (int) (durEach * sr);
            for (int i = 0; i < n; i++) {
                int ni = Math.min(freqs.length - 1, i / spn);
                float t = (i % spn) / (float) sr;
                float env = (float) Math.exp(-3f * (i % spn) / spn);
                b[i] = (short) (Math.sin(2 * Math.PI * freqs[ni] * t) * env * vol * Short.MAX_VALUE);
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
                        d.length * 2, AudioTrack.MODE_STATIC);
                t.write(d, 0, d.length);
                t.play();
                new Thread(() -> {
                    try { Thread.sleep((long) (d.length * 1000L / sr) + 100); } catch (Exception e) {}
                    try { t.stop(); t.release(); } catch (Exception e) {}
                }).start();
            } catch (Exception e) {}
        }
    }
}
