package qol.modulepanel;

import arc.Core;
import arc.func.Boolp;
import arc.scene.style.Drawable;
import arc.util.Nullable;

/**
 * Одна кнопка, которую можно положить на {@link ModulePanelWindow}: тумблер ({@link #checked} != null,
 * кнопка светится, пока он включён) или разовое действие. Описание живёт в реестре {@link ModuleActions};
 * панель ни на что не держит ссылок и каждый кадр/клик ищет действие по {@link #id}, поэтому окно, которое
 * пересоздало свои кнопки (и зарегистрировало их заново), панель не ломает.
 */
public final class ModuleAction{
    /** Стабильный ключ: именно он хранится в настройках панели. Для кнопок существующих окон - их ключ подсказки. */
    public final String id;
    /** Ключ бандла (или готовый текст) раздела каталога: откуда кнопка родом. */
    public final String group;
    /** Ключ бандла (или готовый текст) подписи: всплывающая подсказка и строка каталога. */
    public final String titleKey;
    /** Иконка по умолчанию, пока игрок не выбрал свою. */
    public final Drawable icon;
    /** Состояние тумблера; null - разовое действие без состояния. */
    public final @Nullable Boolp checked;
    /** Можно ли сейчас нажимать (мод ещё не поднялся / фича выключена); null - всегда. */
    public final @Nullable Boolp available;
    /** Полный обработчик клика (тумблер сам переключает своё состояние). */
    public final Runnable run;

    public ModuleAction(String id, String group, String titleKey, Drawable icon, @Nullable Boolp checked, @Nullable Boolp available, Runnable run){
        this.id = id;
        this.group = group;
        this.titleKey = titleKey;
        this.icon = icon;
        this.checked = checked;
        this.available = available;
        this.run = run;
    }

    public boolean isToggle(){
        return checked != null;
    }

    public boolean isAvailable(){
        return available == null || available.get();
    }

    public String title(){
        return text(titleKey);
    }

    public String groupTitle(){
        return text(group);
    }

    static String text(String key){
        if(key.startsWith("@")) key = key.substring(1);
        return Core.bundle.get(key, key);
    }
}
