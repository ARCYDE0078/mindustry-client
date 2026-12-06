package sonkaextras.fd;

import arc.*;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;

import static mindustry.Vars.*;

/**
 * Оставшееся здоровье и щит юнитов команды волны, которые уже на поле: строка «ХП 1,2k/3,4k +щит» в блоке волны слева
 * сверху. Это живая сумма, а не прогноз следующей волны. Порт {@code WaveHealth} из клиента fk4b (ветка FD); читает только
 * локальное состояние мира, ничего не отправляет.
 * <p>
 * Отличия от оригинала: ключ {@code sonka-wavehp}, строки бандла {@code client.sonka.wavehp.*}, а пересчёт раз в 12
 * кадров идёт по {@code Time.delta}-независимому счётчику, как и там.
 */
public final class WaveHealth{
    public static final String key = "sonka-wavehp";
    static final int refreshFrames = 12;

    private static final StringBuilder build = new StringBuilder();
    private static String cached = "";
    private static int count, acc = 999;

    private WaveHealth(){}

    public static void init(){
        Events.run(Trigger.update, () -> {
            if(!state.isMenu()) update();
        });
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, true);
    }

    static void reset(){
        count = 0;
        cached = "";
        acc = 999;
    }

    public static void update(){
        if(!enabled() || state.isMenu() || !state.rules.waves || state.rules.waveTeam == null){
            count = 0;
            cached = "";
            return;
        }
        if((acc += 1) < refreshFrames) return;
        acc = 0;

        Teams.TeamData data = state.rules.waveTeam.data();
        if(data == null || data.units == null){
            count = 0;
            cached = "";
            return;
        }

        float hp = 0f, max = 0f, shield = 0f;
        int n = 0;
        for(Unit unit : data.units){
            if(unit == null || unit.dead || !unit.isValid() || unit.isPlayer() || unit instanceof BlockUnitc) continue;
            float sh = Math.max(unit.shield(), 0f);
            if(unit.health <= 0f && sh <= 0f) continue;
            hp += Math.max(unit.health, 0f);
            max += Math.max(unit.maxHealth, 0f);
            shield += sh;
            n++;
        }
        count = n;
        if(n == 0){
            cached = "";
            return;
        }
        build.setLength(0);
        build.append(Core.bundle.format("client.sonka.wavehp.line", UI.formatAmount(Math.round(hp)), UI.formatAmount(Math.round(max))));
        if(shield >= 1f){
            build.append(Core.bundle.format("client.sonka.wavehp.shield", UI.formatAmount(Math.round(shield))));
        }
        cached = build.toString();
    }

    public static boolean active(){
        return enabled() && count > 0 && cached.length() > 0;
    }

    public static String line(){
        return cached;
    }

    /** Сколько юнитов вошло в сумму при последнем пересчёте (для проверки в тестах). */
    static int units(){
        return count;
    }
}
