package sonkaextras.fd;

import arc.*;

/**
 * «Лесенка конвейера»: при протяжке ленты с умным построением ({@code conveyorpathfinding}) A* считает путь без штрафа
 * за поворот. Все монотонные пути одной длины тогда равны, а среди равных первыми раскрываются тайлы ближе к прямой
 * старт-финиш - лента идёт «лесенкой» по диагонали вместо ванильного «угла» (штраф за поворот 8). Из клиента fk4b
 * ({@code Placement.searchDiagonal}, там включено через настройку {@code vanillaplacementpath}).
 * <p>
 * Отличия {@code sonka:} ключ {@code sonka-conveyorstairs}, по умолчанию ВЫКЛЮЧЕНО (ванильный угол); сам поиск остался в
 * {@code Placement} рядом с ванильным, здесь только тумблер. Обход препятствий у обоих режимов одинаков: штраф 20 за
 * невалидную клетку остаётся, меняется только цена поворота.
 */
public final class ConveyorStairs{
    public static final String key = "sonka-conveyorstairs";

    private ConveyorStairs(){
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, false);
    }
}
