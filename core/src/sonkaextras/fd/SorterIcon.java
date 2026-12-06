package sonkaextras.fd;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.distribution.*;

import static mindustry.Vars.*;

/**
 * Значок предмета-фильтра поверх сортировщика: вместо сплошной цветной клетки видно, КАКОЙ предмет выбран (у близких по
 * цвету - титан/свинец, медь/уголь - клетки различить трудно). Из клиента fk4b ({@code Sorter.SorterBuild.draw}).
 * <p>
 * Отличия {@code sonka:} ключ {@code sonka-sorticon}, по умолчанию ВЫКЛЮЧЕНО. Рисование сортировщика кэшируется
 * ({@code drawCached}), поэтому при переключении тумблера кэш всех сортировщиков пересобирается ({@link #recacheAll}) -
 * у fk4b такого нет, там значок виден всегда. Выбор предмета и так перерисовывает кэш (SorterBuild.configured).
 */
public final class SorterIcon{
    public static final String key = "sonka-sorticon";
    /** Сторона значка в мировых единицах: 60% клетки (из fk4b). */
    public static final float size = tilesize * 0.6f;

    private SorterIcon(){
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, false);
    }

    /** Рисовать ли значок: тумблер включён и фильтр задан (пустой сортировщик остаётся с крестом, как в ваниле). */
    public static boolean shouldDraw(Item sortItem){
        return sortItem != null && enabled();
    }

    /** Масштаб иконки в атласе до стороны {@link #size} (по большей стороне); у пустого региона - 1. */
    public static float scale(int width, int height){
        int max = Math.max(width, height);
        return max <= 0 ? 1f : size / max;
    }

    /** Тёмная подложка и иконка предмета по центру клетки сортировщика. */
    public static void draw(Item sortItem, float x, float y){
        TextureRegion icon = sortItem.fullIcon;
        float scale = scale(icon.width, icon.height);
        Draw.color(Color.darkGray);
        Fill.square(x, y, size / 2f + 0.25f);
        Draw.color();
        Draw.rect(icon, x, y, icon.width * scale, icon.height * scale);
    }

    /** Перерисовать кэш всех сортировщиков карты - вызывать при смене тумблера. В headless ничего не делает. */
    public static void recacheAll(){
        if(headless || !state.isGame()) return;
        Groups.build.each(b -> b.block instanceof Sorter, Building::recache);
    }
}
