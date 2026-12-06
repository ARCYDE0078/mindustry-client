package sonkaextras.fd;

import arc.*;

/**
 * «Умная прозрачность»: свой юнит рисуется полупрозрачным (как «помощник» в AssistPath, непрозрачность - настройка
 * {@code formationopacity}), а другим клиентам Foo уходит тот же флаг ASSISTING, чтобы и они видели вас полупрозрачным.
 * Идея из клиента fk4b ({@code CursorHide.smartTransparency}).
 * <p>
 * Отличия {@code sonka:} ключ {@code sonka-smarttransparency}, по умолчанию ВЫКЛЮЧЕНО; решения вынесены сюда, чтобы их
 * проверял тест (у fk4b они вписаны прямо в {@code UnitComp.draw} и {@code Main.floatEmbed}). Заметьте: флаг ASSISTING у
 * других клиентов Foo также прячет ваши планы стройки на их экране ({@code BlockRenderer}), как и у настоящего помощника.
 */
public final class SmartTransparency{
    public static final String key = "sonka-smarttransparency";

    private SmartTransparency(){
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, false);
    }

    /**
     * Слать ли другим клиентам флаг ASSISTING: мы следуем за игроком (AssistPath) либо включена прозрачность.
     * @param followingAssist идёт ли сейчас навигация AssistPath
     */
    public static boolean sendAssistFlag(boolean followingAssist){
        return followingAssist || enabled();
    }

    /**
     * Рисовать ли юнита с {@code formationAlpha} из-за прозрачности: только свой юнит и не модовый (у модовых
     * {@code UnitType.draw()} частичную прозрачность не применяет - как и в оригинале для чужих помощников).
     */
    public static boolean fadeLocalUnit(boolean controllerIsLocalPlayer, boolean modded){
        return controllerIsLocalPlayer && !modded && enabled();
    }
}
