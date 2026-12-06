package sonkaextras.fd;

import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;

import static mindustry.Vars.*;

/**
 * Что можно принять от других игроков по сети, не доверяя им вслепую. Заплатки из клиента GL к двум дырам, унаследованным
 * от Foo's Client: передача очереди строек ({@code BuildQueueTransmission}) и кликабельные кнопки чата сервера
 * ({@code NetworkChatButtons}). Здесь только решения «да/нет» - чтобы их можно было проверить на движке; применяют их
 * {@code Main.kt} и {@code NetworkChatButtons.kt}.
 * <p>
 * Отличия {@code sonka:} (1) решения вынесены в проверяемый класс (у GL они вписаны прямо в Kotlin-обработчики);
 * (2) планы дополнительно отсеиваются, если блок пустой/воздух или клетки нет на карте: без этого такой план из
 * чужой передачи ронял {@code BuildPath} (там {@code world.tile(x, y)} без проверки на null).
 */
public final class NetworkTrust{
    /** Самый длинный текст, который кнопка чата сервера может положить в буфер обмена. */
    public static final int maxClipboard = 2000;

    private NetworkTrust(){}

    /**
     * Принимать ли очередь строек от этого игрока: только живой игрок своей команды и не мы сами. Раньше принимали от
     * кого угодно на сервере - любой с клиентом мог подсунуть чужую постройку в «network assist» того, кто его включил.
     */
    public static boolean trustedSender(Player sender, Player me){
        return sender != null && me != null && sender != me && sender.team() == me.team();
    }

    /**
     * Годится ли чужой план в очередь «network assist»: никакой разборки (иначе кто угодно мог заставить игрока
     * сносить собственную базу), блок настоящий, клетка есть на карте.
     */
    public static boolean acceptablePlan(BuildPlan plan){
        if(plan == null || plan.breaking || plan.block == null || plan.block == Blocks.air) return false;
        return world.tile(plan.x, plan.y) != null;
    }

    /** Текст для буфера обмена по кнопке сервера: не длиннее {@link #maxClipboard}; пусто - значит копировать нечего. */
    public static String clipboardText(String text){
        if(text == null) return "";
        return text.length() > maxClipboard ? text.substring(0, maxClipboard) : text;
    }

    /**
     * Серверная ли это команда («/...» при префиксе сервера «/»): только такие кнопка чата вправе отправить. Строки с
     * переводом строки не пускаем: одна кнопка не должна отправить сразу несколько сообщений. Клиентские команды (префикс
     * {@code !} или любой, что выбрал игрок) кнопкой сервера запускаться не должны - иначе сервер мог бы выполнить
     * {@code !js} на этом компьютере, как только игрок сменит префикс клиентских команд на «/».
     */
    public static boolean isServerCommand(String action, String serverPrefix){
        if(action == null || serverPrefix == null || serverPrefix.isEmpty()) return false;
        return action.startsWith(serverPrefix) && action.indexOf('\n') < 0 && action.indexOf('\r') < 0;
    }
}
