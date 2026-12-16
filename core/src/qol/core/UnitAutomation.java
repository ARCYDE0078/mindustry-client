package qol.core;

import arc.Core;
import arc.Events;
import arc.input.KeyBind;
import arc.input.KeyCode;
import arc.struct.IntSet;
import arc.struct.Seq;
import arc.util.Nullable;
import arc.util.Time;
import mindustry.Vars;
import mindustry.ai.UnitCommand;
import mindustry.ai.types.CommandAI;
import mindustry.game.EventType.Trigger;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.gen.Player;
import mindustry.gen.Unit;

/**
 * Общие запреты для ВСЕГО, что в клиенте само командует юнитами (хил ядра, помощники, дефолты добычи, отзыв поли,
 * буст в пути, сброс груза, краулеры, «помогать строителям», разрядка турелей, автопостройка):
 * <ul>
 * <li><b>Общий выключатель</b> ({@link #paused}): каждая автоматика один раз возвращает юнитам то, что сама меняла, и
 * молчит, пока выключатель не снимут. Свои тумблеры фич при этом не трогаются.</li>
 * <li><b>Приоритет тиммейтов</b> ({@link #teammates}): юнит, которым командовал другой игрок команды, дальше наш клиент
 * не трогает - пока юнит жив или пока мы сами вручную им не скомандуем.</li>
 * </ul>
 * Одноразовые действия по кнопке самого игрока (клик-приказ, анти-сплэш, выбор юнита) выключатель не запрещает.
 */
public final class UnitAutomation{
    public static final String pausedKey = "sonka-unitauto-paused";
    public static final String priorityKey = "sonka-unit-teammate-priority";

    /**
     * Юниты, которыми последним командовал тиммейт. Копится всегда, а действует только при включённой настройке: иначе
     * включение приоритета посреди боя не знало бы о приказах, отданных минуту назад.
     */
    /** Хоткей выключателя: по умолчанию не назначен (управление, категория «sonka»). */
    public static final KeyBind toggleKey = KeyBind.add("sonka_unitauto_toggle", KeyCode.unknown, "sonka");

    private static final IntSet teammates = new IntSet();
    /** Кто как возвращает юнитов при выключении: сперва взявшие на время, потом помнящие исходную команду. */
    private static final Seq<Runnable> borrowers = new Seq<>(), owners = new Seq<>();
    /**
     * Юниты, которым в этом проходе выключения команду уже вернул кто-то из «взявших на время»: их текущая команда
     * (на чужом сервере ещё старая) - наша, а не игрока, и владелец исходной команды вправе послать свою следом.
     */
    private static final IntSet handed = new IntSet();

    private UnitAutomation(){
    }

    public static void init(){
        Events.on(WorldLoadEvent.class, e -> clear());
        //вселился сам - юнит снова наш (на чужом сервере свой unitControl локально не выполняется, поэтому так)
        Events.run(Trigger.update, () -> {
            if(!Vars.headless && Vars.state.isGame() && !Core.scene.hasKeyboard() && Core.input.keyTap(toggleKey)) toggle();
            if(Vars.player != null && !Vars.player.dead()) teammates.remove(Vars.player.unit().id);
        });
    }

    public static boolean paused(){
        return Core.settings.getBool(pausedKey, false);
    }

    public static void toggle(){
        setPaused(!paused());
    }

    public static void setPaused(boolean value){
        Core.settings.put(pausedKey, value);
        if(value) standDown();
        if(Vars.ui != null) Vars.ui.showInfoFade(Core.bundle.get(value ? "client.sonka.unitauto.off" : "client.sonka.unitauto.on"));
    }

    /** Фича берёт юнитов «на время» (хил, помощники, отзыв, сброс груза...): как вернуть всё своё. */
    public static void onPause(Runnable standDown){
        borrowers.add(standDown);
    }

    /**
     * Фича помнит самую раннюю команду юнита (дефолты добычи, «помогать строителям»): возвращает последней, и на
     * сервере побеждает именно её приказ.
     */
    public static void onPauseLast(Runnable standDown){
        owners.add(standDown);
    }

    /** Один раз вернуть юнитам всё, что меняла автоматика. */
    public static void standDown(){
        if(Vars.player == null || !Vars.state.isGame()) return;
        handed.clear();
        for(Runnable r : borrowers) r.run();
        for(Runnable r : owners) r.run();
        handed.clear();
    }

    public static void handedBack(int unitId){
        handed.add(unitId);
    }

    public static boolean priority(){
        return Core.settings.getBool(priorityKey, false);
    }

    /** Приказ юниту прошёл через сервер. Свои приказы и чужие команды не в счёт. Зовётся из обработчиков InputHandler. */
    public static void commanded(@Nullable Player by, @Nullable Unit unit){
        Player me = Vars.player;
        if(by == null || unit == null || me == null || by == me || by.team() != me.team() || unit.team != me.team()) return;
        teammates.add(unit.id);
    }

    /** Игрок сам вручную скомандовал юнитами: они снова наши. */
    public static void reclaim(int[] unitIds){
        for(int id : unitIds) teammates.remove(id);
    }

    public static void reclaim(int unitId){
        teammates.remove(unitId);
    }

    /** true - юнит сейчас принадлежит тиммейту: не командовать и не менять ему стойки. */
    public static boolean teammates(int unitId){
        return priority() && teammates.contains(unitId);
    }

    /**
     * Можно ли вернуть юниту команду, что была до вмешательства фичи: он жив, наш, не отдан тиммейту и его с тех пор не
     * командовали руками.
     */
    public static boolean canRestore(@Nullable Unit u, long sinceMs){
        return u != null && u.isValid() && Vars.player != null && u.team == Vars.player.team()
            && u.controller() instanceof CommandAI && !teammates(u.id) && !ManualControl.markedSince(u.id, sinceMs);
    }

    /**
     * Юнит всё ещё выполняет то, что дала фича (или приказ ещё в пути, или его только что «вернул» другой участник
     * выключения), - значит его можно вернуть к прежней команде.
     */
    public static boolean stillOurs(@Nullable Unit u, UnitCommand given, long sentMs, long graceMs){
        return canRestore(u, sentMs) && (((CommandAI)u.controller()).currentCommand() == given
            || handed.contains(u.id) || Time.timeSinceMillis(sentMs) <= graceMs);
    }

    public static void clear(){
        teammates.clear();
    }
}
