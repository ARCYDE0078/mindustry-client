package sonkaextras.fd;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.type.*;
import mindustry.world.blocks.storage.*;

import static mindustry.Vars.*;

/**
 * Радар угроз. Вражеские юниты собираются в группы по сетке; группа за краем экрана - красная стрелка по краю с иконкой
 * самого крупного юнита, числом юнитов и расстоянием до неё. Атакованные постройки своей команды - пульсирующее кольцо,
 * а за краем экрана - оранжевая стрелка. Группа, подошедшая к ядру или к игроку, даёт звук и строку в чате с координатами
 * (клик по ним ведёт камеру туда). Порт {@code ThreatRadar} из клиента fk4b (ветка FD).
 * <p>
 * Отличия от оригинала: ключи {@code sonka-threatradar*}, настройки живут в секции Sonka Extras (без своего диалога),
 * юниты в тумане войны не считаются (иначе в кампании с туманом радар видел бы сквозь него), рисование идёт на
 * {@code drawOver} с возвратом {@code Draw.z}, нет «безопасной копки» (у нас её нет) и связанных с ней настроек.
 */
public final class ThreatRadar{
    public static final String key = "sonka-threatradar";
    public static final String alertKey = "sonka-threatradar-alert", attackChatKey = "sonka-threatradar-attackchat",
        soundKey = "sonka-threatradar-sound", rangeKey = "sonka-threatradar-range", minCountKey = "sonka-threatradar-mincount";
    public static final int DEF_RANGE = 50, DEF_MIN_COUNT = 3;

    /** Размер ячейки группировки юнитов и ячейки «здесь бьют постройки». */
    static final float cell = 20f * tilesize, attackCell = 10f * tilesize;
    static final float refreshTicks = 15f, attackMemory = 4f * 60f, alertCooldown = 20f * 60f, globalCooldown = 4f * 60f;

    static class Group{
        float x, y, sumHp;
        int count;
        UnitType top;
    }

    static class Attack{
        float x, y, time;
    }

    static final Seq<Group> groups = new Seq<>();
    private static final IntMap<Group> buckets = new IntMap<>();
    private static final IntMap<Attack> attacks = new IntMap<>();
    /** Ключ ячейки -> время последнего оповещения о ней. */
    private static final IntFloatMap alerted = new IntFloatMap();
    private static float lastRefresh = -999f, lastAlert = -999f;
    private static final Rect view = new Rect();

    private ThreatRadar(){
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, true);
    }

    public static void init(){
        Events.run(Trigger.update, () -> {
            if(!enabled() || !state.isGame() || player == null) return;
            if(Time.time - lastRefresh >= refreshTicks){
                lastRefresh = Time.time;
                refresh(player.team());
                checkApproach();
            }
        });

        Events.run(Trigger.drawOver, () -> {
            if(enabled() && state.isGame() && player != null) draw();
        });

        Events.on(BuildDamageEvent.class, e -> {
            if(!enabled() || e.build == null || player == null || e.build.team != player.team()) return;
            int k = Point2.pack((int)(e.build.x / attackCell), (int)(e.build.y / attackCell));
            Attack a = attacks.get(k);
            boolean fresh = a == null || Time.time - a.time > attackMemory;
            if(a == null) attacks.put(k, a = new Attack());
            a.x = e.build.x;
            a.y = e.build.y;
            a.time = Time.time;
            //о ядре клиент и так пишет сам (coredeathalarm) - здесь только остальные постройки
            if(fresh && !(e.build.block instanceof CoreBlock)) alertAttack(k, a);
        });

        Events.on(WorldLoadEvent.class, e -> reset());
    }

    static void reset(){
        groups.clear();
        buckets.clear();
        attacks.clear();
        alerted.clear();
        lastRefresh = lastAlert = -999f;
    }

    static boolean isEnemy(Team mine, Team t){
        return t != mine && t != Team.derelict;
    }

    /** Пересобрать группы врагов относительно команды {@code mine}. */
    static void refresh(Team mine){
        buckets.clear();
        groups.clear();
        for(Unit u : Groups.unit){
            if(!u.isValid() || u.dead || !isEnemy(mine, u.team) || u.inFogTo(mine)) continue;
            int k = Point2.pack((int)(u.x / cell), (int)(u.y / cell));
            Group g = buckets.get(k);
            if(g == null){
                buckets.put(k, g = new Group());
                groups.add(g);
            }
            float hp = Math.max(u.health, 1f);
            //центр группы - взвешенный по здоровью: слабая мелочь не оттягивает метку от танка
            g.x += u.x * hp;
            g.y += u.y * hp;
            g.sumHp += hp;
            g.count++;
            if(g.top == null || u.type.health > g.top.health) g.top = u.type;
        }
        for(Group g : groups){
            g.x /= g.sumHp;
            g.y /= g.sumHp;
        }

        for(var it = attacks.values().iterator(); it.hasNext();){
            if(Time.time - it.next().time > attackMemory * 3f) it.remove();
        }
    }

    // ---------- оповещения ----------

    private static void checkApproach(){
        if(!Core.settings.getBool(alertKey, true)) return;
        float range = Core.settings.getInt(rangeKey, DEF_RANGE) * tilesize;
        int minCount = Core.settings.getInt(minCountKey, DEF_MIN_COUNT);
        Unit me = player.unit();

        for(Group g : groups){
            if(g.count < minCount) continue;
            var core = player.team().cores().min(c -> c.dst2(g.x, g.y));
            boolean nearCore = core != null && core.within(g.x, g.y, range);
            boolean nearMe = me != null && !me.dead && me.within(g.x, g.y, range * 0.6f);
            if(!nearCore && !nearMe) continue;

            //ключ крупнее ячейки группы, чтобы одна и та же волна не писала на каждом шаге
            int k = Point2.pack((int)(g.x / (cell * 3f)), (int)(g.y / (cell * 3f)));
            if(Time.time - alerted.get(k, -alertCooldown) < alertCooldown || Time.time - lastAlert < globalCooldown) continue;
            alerted.put(k, Time.time);
            lastAlert = Time.time;

            String what = Core.bundle.get(nearCore ? "client.sonka.radar.tocore" : "client.sonka.radar.tome");
            chat(Core.bundle.format("client.sonka.radar.approach", g.count, g.top.emoji(), what, (int)(g.x / tilesize), (int)(g.y / tilesize)));
        }
    }

    private static void alertAttack(int k, Attack a){
        if(!Core.settings.getBool(attackChatKey, true)) return;
        if(Time.time - alerted.get(-1 - k, -alertCooldown) < alertCooldown || Time.time - lastAlert < globalCooldown) return;
        alerted.put(-1 - k, Time.time);
        lastAlert = Time.time;
        chat(Core.bundle.format("client.sonka.radar.attacked", (int)(a.x / tilesize), (int)(a.y / tilesize)));
    }

    private static void chat(String text){
        NetClient.findCoords(ui.chatfrag.addMsg(text));
        if(Core.settings.getBool(soundKey, true)) Sounds.uiNotify.play();
    }

    // ---------- отрисовка ----------

    private static void draw(){
        //размеры стрелок и текста держим постоянными на экране при любом зуме
        float px = Core.camera.width / Math.max(Core.graphics.getWidth(), 1);
        Core.camera.bounds(view);
        float inset = 34f * px;
        Rect edge = Tmp.r2.set(view.x + inset, view.y + inset, view.width - inset * 2f, view.height - inset * 2f);

        float z = Draw.z();
        Draw.z(Layer.overlayUI + 0.5f);

        for(Group g : groups){
            if(view.contains(g.x, g.y)) continue;
            float size = (10f + Mathf.clamp(Mathf.log(10f, g.sumHp) * 3f, 0f, 14f)) * px;
            arrow(edge, g.x, g.y, size, Pal.remove, g.top, g.count + "  " + (int)(Core.camera.position.dst(g.x, g.y) / tilesize), px);
        }

        float pulse = Mathf.absin(Time.time, 6f, 1f);
        for(Attack a : attacks.values()){
            float age = Time.time - a.time;
            if(age > attackMemory) continue;
            float alpha = 1f - age / attackMemory;
            if(view.contains(a.x, a.y)){
                Lines.stroke(3f * px, Tmp.c1.set(Pal.remove).a(alpha));
                Lines.circle(a.x, a.y, (6f + pulse * 4f) * tilesize / 2f);
            }else{
                arrow(edge, a.x, a.y, 14f * px, Tmp.c3.set(Pal.accent).a(alpha), null, "!", px);
            }
        }
        Draw.reset();
        Draw.z(z);
    }

    /**
     * Точка на краю прямоугольника {@code edge} по лучу от центра камеры (cx, cy) к цели (x, y); результат в
     * {@code out}. {@code false}, если цель в самом центре камеры (направления нет).
     */
    static boolean edgePoint(Rect edge, float cx, float cy, float x, float y, Vec2 out){
        float dx = x - cx, dy = y - cy;
        if(Math.abs(dx) < 0.01f && Math.abs(dy) < 0.01f) return false;
        float tx = dx == 0 ? Float.MAX_VALUE : (dx > 0 ? edge.x + edge.width - cx : edge.x - cx) / dx;
        float ty = dy == 0 ? Float.MAX_VALUE : (dy > 0 ? edge.y + edge.height - cy : edge.y - cy) / dy;
        float t = Math.min(tx, ty);
        out.set(cx + dx * t, cy + dy * t);
        return true;
    }

    private static void arrow(Rect edge, float x, float y, float size, Color color, UnitType icon, String text, float px){
        float cx = Core.camera.position.x, cy = Core.camera.position.y;
        if(!edgePoint(edge, cx, cy, x, y, Tmp.v1)) return;
        float ex = Tmp.v1.x, ey = Tmp.v1.y;
        float angle = Mathf.angle(x - cx, y - cy);

        Draw.color(Color.black, color.a * 0.6f);
        Drawf.tri(ex, ey, size + 3f * px, size * 1.6f + 3f * px, angle);
        Draw.color(color);
        Drawf.tri(ex, ey, size, size * 1.6f, angle);

        //подпись внутрь экрана от стрелки
        float lx = ex - Angles.trnsx(angle, size * 1.4f), ly = ey - Angles.trnsy(angle, size * 1.4f);
        if(icon != null){
            Draw.color(Color.white, color.a);
            Draw.rect(icon.uiIcon, lx, ly, 18f * px, 18f * px);
            ly -= 14f * px;
        }
        Drawf.text(text, lx, ly, Tmp.c2.set(Color.white).a(color.a), px * 3f);
        Draw.reset();
    }
}
