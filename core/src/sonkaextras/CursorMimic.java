package sonkaextras;

import arc.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.EventType.*;
import mindustry.game.*;
import mindustry.gen.*;

import static mindustry.Vars.*;

/**
 * «Курсор-мимик» (идея sonka): иногда ТВОЙ курсор, который видят другие игроки, улетает к вражескому
 * игроку или к вражескому ядру, кружит возле него несколько секунд и возвращается к настоящему.
 * <p>
 * Подмена только в исходящем снапшоте (Main.floatEmbed -> {@link #apply}); локальный прицел,
 * стрельба и управление не затрагиваются. На время реальной стрельбы мимик отпускает курсор
 * (иначе другие видели бы «стрелять по одному, целиться в другое»).
 * <p>
 * Побочный эффект, о котором честно сказано в описании настройки: сервер при {@code unit.aim}
 * разворачивает орудия юнита к точке прицела, так что у других игроков оружие вашего юнита
 * будет «смотреть» на цель. Поэтому функция выключена по умолчанию.
 * <p>
 * Состояние продвигается по кадру (Trigger.update), а не из floatEmbed: тот зовётся из снапшотов
 * с произвольной частотой, и скорость полёта зависела бы от пинга.
 */
public final class CursorMimic{
    public static final String enabledKey = "sonka-cursormimic";
    /** Средняя пауза между полётами, секунды (реальная - случайная 0.5..1.5 от этого). */
    public static final String intervalKey = "sonka-cursormimic-interval";

    /** Сколько секунд курсор «взлетает» к цели и возвращается обратно - плавный перелёт вместо телепорта. */
    private static final float EASE_SEC = 0.9f;

    private enum Phase{ idle, flight }

    private static Phase phase = Phase.idle;
    private static float wait, t, dur, radius, spin, angle0;
    private static float blend;
    /** Цель либо игрок, либо вражеское ядро. */
    private static @Nullable Player targetPlayer;
    private static @Nullable Building targetCore;
    private static final Vec2 orbit = new Vec2(), real = new Vec2();

    private CursorMimic(){}

    public static void init(){
        Events.run(Trigger.update, CursorMimic::update);
        Events.on(WorldLoadEvent.class, e -> reset());
    }

    private static boolean enabled(){
        return Core.settings.getBool(enabledKey, false);
    }

    private static void reset(){
        phase = Phase.idle;
        blend = 0f;
        targetPlayer = null;
        targetCore = null;
        wait = nextWait();
    }

    private static float nextWait(){
        float mean = Core.settings.getInt(intervalKey, 45);
        return mean * 60f * Mathf.random(0.5f, 1.5f);
    }

    private static void update(){
        if(state.isMenu() || state.isPaused()) return;
        if(!enabled() || player == null || player.dead() || player.unit() == null){
            phase = Phase.idle;
            blend = 0f;
            return;
        }

        if(phase == Phase.idle){
            blend = Mathf.approachDelta(blend, 0f, 0.1f);
            if((wait -= Time.delta) > 0f) return;
            if(!pickTarget()){
                wait = 10f * 60f; //цели нет (нет врагов в видимости) - повторить через 10 с
                return;
            }
            phase = Phase.flight;
            t = 0f;
            dur = Mathf.random(4f, 9f) * 60f;
            radius = Mathf.random(2.5f, 6f) * tilesize;
            spin = Mathf.randomSign() * Mathf.random(0.8f, 1.8f); //рад/с
            angle0 = Mathf.random(360f);
            return;
        }

        //цель пропала (убили, ушла в туман): начинаем возвращаться, не прерывая плавность
        if(!targetValid() && t < dur - EASE_SEC * 60f) t = dur - EASE_SEC * 60f;

        t += Time.delta;
        float ease = EASE_SEC * 60f;
        blend = Mathf.clamp(Math.min(t, dur - t) / ease);
        blend = Interp.smooth.apply(blend);

        if(t >= dur){
            phase = Phase.idle;
            blend = 0f;
            targetPlayer = null;
            targetCore = null;
            wait = nextWait();
            return;
        }

        float cx, cy;
        if(targetPlayer != null && targetPlayer.unit() != null){
            cx = targetPlayer.unit().x;
            cy = targetPlayer.unit().y;
        }else if(targetCore != null){
            cx = targetCore.x;
            cy = targetCore.y;
        }else{
            return;
        }
        //лёгкое «дыхание» радиуса, чтобы это не было идеальной окружностью - выглядит как рука, а не как скрипт
        float r = radius * (1f + 0.18f * Mathf.sin(t * 0.07f));
        float a = angle0 * Mathf.degRad + spin * t / 60f;
        orbit.set(cx + Mathf.cos(a) * r, cy + Mathf.sin(a) * r);
    }

    private static boolean targetValid(){
        var team = player.team();
        if(targetPlayer != null){
            var p = targetPlayer;
            return p.isAdded() && !p.dead() && p.unit() != null && !p.unit().inFogTo(team);
        }
        if(targetCore != null) return targetCore.isValid() && !targetCore.inFogTo(team);
        return false;
    }

    /** Ближайшие к нам враги: игроки предпочтительнее ядер (70/30), из трёх ближайших выбираем случайного. */
    private static boolean pickTarget(){
        var team = player.team();
        var unit = player.unit();
        var players = new Seq<Player>();
        Groups.player.each(p -> {
            if(p != player && p.team() != team && p.team() != Team.derelict && !p.dead() && p.unit() != null && !p.unit().inFogTo(team)) players.add(p);
        });
        var cores = new Seq<Building>();
        for(var data : state.teams.present){
            if(data.team == team || data.team == Team.derelict) continue;
            for(var c : data.cores) if(c.isValid() && !c.inFogTo(team)) cores.add(c);
        }

        boolean usePlayers = !players.isEmpty() && (cores.isEmpty() || Mathf.chance(0.7));
        targetPlayer = null;
        targetCore = null;
        if(usePlayers){
            players.sort(p -> p.unit().dst2(unit));
            targetPlayer = players.get(Mathf.random(Math.min(2, players.size - 1)));
            return true;
        }
        if(!cores.isEmpty()){
            cores.sort(c -> c.dst2(unit));
            targetCore = cores.get(Mathf.random(Math.min(2, cores.size - 1)));
            return true;
        }
        return false;
    }

    /**
     * Подмена точки прицела в исходящем снапшоте. @return true, если out перезаписан.
     * Зовётся из Main.floatEmbed (главный поток, может быть чаще кадра) - только читает состояние.
     */
    public static boolean apply(float aimX, float aimY, Vec2 out){
        if(phase != Phase.flight || blend <= 0.001f || player.shooting) return false;
        real.set(aimX, aimY);
        out.set(real).lerp(orbit, blend);
        return true;
    }
}
