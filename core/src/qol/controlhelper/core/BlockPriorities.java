package qol.controlhelper.core;

import arc.Core;
import arc.Events;
import arc.math.Mathf;
import arc.struct.Seq;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.world.Block;
import qol.core.SafeSettings;

import static mindustry.Vars.content;

/**
 * Приоритет стройки по ТИПУ блока (просьба sonka 2026-12-11: «чтобы блокам ставить приоритет от 1 до 5»):
 * 1 - строить первым, 5 - последним, 3 - как обычно (по умолчанию). Порядок применяет {@link PlansPrioritizer}.
 * <p>
 * Хранение - ключ на блок ({@code qol-planprio-<имя>}), только у изменённых: «как обычно» ключ удаляет. Читается в
 * кадре для каждого плана очереди, поэтому из Core.settings берём не каждый раз, а из массива по id блока; массив
 * пересобирается после правки и на загрузке мира (на случай импорта настроек, который пишет ключи мимо нас).
 */
public final class BlockPriorities{
    public static final int HIGHEST = 1, NORMAL = 3, LOWEST = 5;
    /** Тумблер фичи в настройках Control Helper: выключил - очередь не трогаем, заданные приоритеты сохраняются. */
    public static final String ENABLED_KEY = "planBlockPriorities";
    static final String PREFIX = "qol-planprio-";

    private static byte[] cache = {};
    /** Сколько блоков с приоритетом не «как обычно»; -1 - кэш не собран. Ноль = шаг в кадре не делает ничего. */
    private static int custom = -1;
    private static boolean listening;

    private BlockPriorities(){
    }

    public static String key(Block block){
        return PREFIX + block.name;
    }

    public static int get(Block block){
        if(block == null) return NORMAL;
        ensure();
        return block.id < cache.length ? cache[block.id] : NORMAL;
    }

    public static void set(Block block, int priority){
        priority = Mathf.clamp(priority, HIGHEST, LOWEST);
        if(priority == NORMAL) Core.settings.remove(key(block));
        else Core.settings.put(key(block), priority);
        invalidate();
    }

    /** Есть ли что применять: фича включена и хоть одному блоку задан приоритет. */
    public static boolean active(){
        if(!SafeSettings.getBool(ENABLED_KEY, true)) return false;
        ensure();
        return custom > 0;
    }

    public static int customCount(){
        ensure();
        return custom;
    }

    public static void resetAll(){
        for(Block block : content.blocks()) Core.settings.remove(key(block));
        invalidate();
    }

    public static void invalidate(){
        custom = -1;
    }

    static void ensure(){
        if(!listening){
            listening = true;
            Events.on(WorldLoadEvent.class, e -> invalidate());
        }
        if(custom >= 0) return;
        Seq<Block> blocks = content.blocks();
        int maxId = 0;
        for(int i = 0; i < blocks.size; i++) maxId = Math.max(maxId, blocks.get(i).id);
        byte[] next = new byte[maxId + 1];
        java.util.Arrays.fill(next, (byte)NORMAL);
        int n = 0;
        for(int i = 0; i < blocks.size; i++){
            Block block = blocks.get(i);
            int p = Mathf.clamp(SafeSettings.getInt(key(block), NORMAL), HIGHEST, LOWEST);
            next[block.id] = (byte)p;
            if(p != NORMAL) n++;
        }
        cache = next;
        custom = n;
    }
}
