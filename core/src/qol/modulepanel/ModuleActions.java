package qol.modulepanel;

import arc.func.Boolp;
import arc.scene.style.Drawable;
import arc.struct.OrderedMap;
import arc.struct.Seq;
import arc.util.Nullable;

/**
 * Реестр всех кнопок, которые можно вынести на {@link ModulePanelWindow}. Окна модулей (Control Helper,
 * быстрые переключатели, тулбар Bridge To Core, Hub) регистрируют свои кнопки там же, где строят их у себя, -
 * одно описание на кнопку, без дублирования иконок и обработчиков.
 * <p>
 * Регистрация идемпотентна: повтор с тем же {@code id} подменяет описание (окно перестроилось - пусть панель
 * ходит в свежие лямбды), а {@link #version} растёт только при появлении НОВОГО id - по нему панель понимает,
 * что стоит пересобрать кнопки, ссылавшиеся на ещё не зарегистрированное действие (Hub строится позже панели).
 */
public final class ModuleActions{
    private static final OrderedMap<String, ModuleAction> all = new OrderedMap<>();
    /** Счётчик появившихся id: панель сравнивает с тем, с каким строилась. */
    public static int version;

    private ModuleActions(){
    }

    public static void register(ModuleAction a){
        boolean fresh = !all.containsKey(a.id);
        all.put(a.id, a);
        if(fresh) version++;
    }

    /** Переключатель: {@code click} должен сам переключить состояние, {@code checked} его читает. */
    public static void toggle(String group, String id, String titleKey, Drawable icon, Boolp checked, @Nullable Boolp available, Runnable click){
        register(new ModuleAction(id, group, titleKey, icon, checked, available, click));
    }

    /** Разовое действие без состояния. */
    public static void action(String group, String id, String titleKey, Drawable icon, @Nullable Boolp available, Runnable click){
        register(new ModuleAction(id, group, titleKey, icon, null, available, click));
    }

    /**
     * Убирает действие (своя команда удалена). {@link #version} растёт, чтобы панель пересобралась: кнопка на ней
     * остаётся серой «недоступной», а не исчезает - запись в настройках панели не трогаем.
     */
    public static void remove(String id){
        if(all.remove(id) != null) version++;
    }

    public static @Nullable ModuleAction find(String id){
        return all.get(id);
    }

    /** В порядке первой регистрации. */
    public static Seq<ModuleAction> list(){
        return all.values().toSeq();
    }

    /** Ключ бандла без ведущего «@» (окна задают подсказки как «@ключ»). */
    public static String key(String tooltip){
        return tooltip.startsWith("@") ? tooltip.substring(1) : tooltip;
    }
}
