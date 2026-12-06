package sonkaextras.fd;

import arc.*;

/**
 * «Скрыть эффекты выстрелов»: вспышки, взрывы, следы и свечение снарядов закрывают юнитов, которые в них стоят, - тумблер
 * в ряду режимов HUD гасит их разом. Идея из GL-Client (ключ {@code gl-hideeffects}); у нас ключ {@code sonka-hideeffects}.
 * <p>
 * Что именно отключается: все эффекты ({@code Renderer.enableEffects}, через него идёт {@code Effect.shouldCreate}), блум,
 * след пули ({@code BulletType.drawTrail}) и её свет ({@code BulletType.drawLight}). Флаг лежит в этом классе, а не в
 * {@code Renderer}, потому что в тестах движка рендерера нет, а читать настройку на каждую пулю каждый кадр дорого -
 * {@link #refresh()} зовётся раз за кадр из {@code Renderer.update}.
 */
public final class HideEffects{
    public static final String key = "sonka-hideeffects";

    /** Кэш настройки: читается на каждую пулю в кадре, поэтому не через {@code Core.settings}. */
    public static volatile boolean active;

    private HideEffects(){
    }

    /** Раз за кадр: подтянуть настройку (её могли сменить окно настроек, кнопка HUD или импорт данных). */
    public static void refresh(){
        active = Core.settings.getBool(key, false);
    }

    /** Итоговое значение ванильной настройки «эффекты» с учётом тумблера. */
    public static boolean effectsEnabled(boolean vanilla){
        return vanilla && !active;
    }

    public static boolean get(){
        return Core.settings.getBool(key, false);
    }

    public static void toggle(){
        Core.settings.put(key, !get());
        refresh();
    }
}
