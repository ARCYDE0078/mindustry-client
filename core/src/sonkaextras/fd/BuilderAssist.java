package sonkaextras.fd;

import arc.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.ui.dialogs.*;
import qol.assistshare.*;
import qol.core.*;

import static mindustry.Vars.*;

/**
 * Один тумблер «помогать строителям» для выбранных типов юнитов команды: пока включён, их юниты переводятся на ванильную
 * команду «помогать» (assist). Порт {@code BuilderAssist} из клиента GL; логика дословная: новые юниты получают команду
 * тоже, юнит, которому команду сменили вручную, больше не трогается, при выключении юниты получают прежнюю команду назад.
 * <p>
 * Отличия {@code sonka:} ключ {@code sonka-builderassist}, по умолчанию ВЫКЛЮЧЕНО (у GL тумблер в боковой панели);
 * типов не два (нова/вела), а любые строители с командой «помогать», выбор в окне (по умолчанию нова и вела, как у GL).
 * Чужих юнитов не отбираем: тех, кого ведут Assist Split ({@link AssistShareFeature}) или другая фича через
 * {@link UnitClaims}, пропускаем, свежий ручной приказ ({@link ManualControl}) уважаем. После отправки даём серверу
 * несколько секунд применить команду, прежде чем счесть расхождение «ручным приказом»; свои приказы НЕ помечаем как ручные.
 */
public final class BuilderAssist{
    public static final String key = "sonka-builderassist";
    private static final String typeKey = "sonka-builderassist-";
    private static final float intervalTicks = 120f;

    /** Сколько ждать, пока приказ дойдёт и применится, прежде чем считать смену команды ручной (по сети - круг туда-обратно). */
    static long graceMs = 3000L;

    /** Юниты, которых мы перевели на assist, с командой, что была до этого. */
    private static final IntMap<Taken> taken = new IntMap<>();
    /** Юниты, которых кто-то сам увёл с assist: больше не трогаем, пока тумблер не выключат. */
    private static final IntSet manual = new IntSet();
    private static final Interval timer = new Interval();

    private BuilderAssist(){}

    public static void init(){
        Events.on(WorldLoadEvent.class, e -> {
            taken.clear();
            manual.clear();
        });
        Events.run(Trigger.update, () -> {
            if(timer.get(intervalTicks)) tick();
        });
        UnitAutomation.onPauseLast(BuilderAssist::standDown); // у нас самая ранняя команда юнита: возвращаем последними
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, false);
    }

    public static void toggle(){
        Core.settings.put(key, !enabled());
        timer.reset(0, intervalTicks); // применить сразу, а не через две секунды
    }

    /** Помогает ли этот тип: по умолчанию нова и вела, остальные включает sonka в окне. */
    public static boolean allowed(UnitType type){
        return Core.settings.getBool(typeKey + type.name, type == UnitTypes.nova || type == UnitTypes.vela);
    }

    public static void setType(UnitType type, boolean value){
        Core.settings.put(typeKey + type.name, value);
        timer.reset(0, intervalTicks);
    }

    /** Типы, которым вообще можно дать «помогать»: умеют строить и имеют эту команду. */
    static Seq<UnitType> types(){
        Seq<UnitType> out = new Seq<>();
        for(UnitType type : content.units()){
            if(type.buildSpeed > 0f && type.commands.contains(UnitCommand.assistCommand)) out.add(type);
        }
        return out;
    }

    private static boolean managed(Unit u){
        return u.isValid() && u.team == player.team() && u.isCommandable() && allowed(u.type)
            && !UnitClaims.isClaimed(u.id) && AssistShareFeature.managedExpected(u.id) == null;
    }

    /** Один проход: подчистить умерших, отдать назад лишнее или взять новых. Вызывается раз в {@link #intervalTicks}. */
    static void tick(){
        if(!state.isGame() || player == null || UnitAutomation.paused()) return;
        prune();
        if(enabled()){
            release(false); // типы, выключенные в окне
            assign();
        }else if(taken.size > 0){
            release(true);
        }else if(manual.size > 0){
            manual.clear();
        }
    }

    private static void prune(){
        IntSeq gone = new IntSeq();
        for(IntMap.Entry<Taken> e : taken){
            Unit u = Groups.unit.getByID(e.key);
            if(u == null || !u.isValid()) gone.add(e.key);
        }
        IntSet.IntSetIterator it = manual.iterator();
        while(it.hasNext){
            int id = it.next();
            Unit u = Groups.unit.getByID(id);
            if(u == null || !u.isValid()) gone.add(id);
        }
        for(int i = 0; i < gone.size; i++){
            taken.remove(gone.get(i));
            manual.remove(gone.get(i));
        }
    }

    private static void assign(){
        long hold = SafeSettings.getInt("assistshare-manual-hold", 20) * 1000L;
        IntSeq send = new IntSeq();
        for(Unit u : Groups.unit){
            if(!managed(u) || manual.contains(u.id) || !(u.controller() instanceof CommandAI ai)) continue;
            if(UnitAutomation.teammates(u.id)){
                taken.remove(u.id); // юнит тиммейта: забываем без приказов
                continue;
            }

            Taken was = taken.get(u.id);
            if(was != null){
                if(ai.currentCommand() != UnitCommand.assistCommand && Time.timeSinceMillis(was.sentMs) > graceMs){
                    // сменили вручную: больше не ведём
                    taken.remove(u.id);
                    manual.add(u.id);
                }
                continue;
            }

            if(ai.currentCommand() == UnitCommand.assistCommand || !u.type.allowCommand(u, UnitCommand.assistCommand)) continue;
            // игрок только что сам дал юниту приказ (окно «ручной приказ» из настроек Assist Split, 20 с) - не перебиваем
            if(hold > 0 && ManualControl.isRecent(u.id, hold)) continue;
            taken.put(u.id, new Taken(ai.currentCommand(), Time.millis()));
            send.add(u.id);
        }
        // напрямую через Call, не через setUnitCommandChunked: тот помечает приказ ручным, а это наш
        send.chunked(1000, ids -> Call.setUnitCommand(player, ids, UnitCommand.assistCommand));
    }

    /** Вернуть юнитам прежнюю команду: всем или только тем, чей тип выключили. */
    private static void release(boolean all){
        ObjectMap<UnitCommand, IntSeq> back = new ObjectMap<>();
        IntSeq done = new IntSeq();
        for(IntMap.Entry<Taken> e : taken){
            Unit u = Groups.unit.getByID(e.key);
            if(u != null && !all && allowed(u.type)) continue;
            done.add(e.key);
            if(u == null || !(u.controller() instanceof CommandAI ai) || ai.currentCommand() != UnitCommand.assistCommand) continue;
            if(UnitAutomation.teammates(e.key)) continue;
            // юнита уже забрал Assist Split или другая фича - assist у него теперь её, не наш
            if(UnitClaims.isClaimed(u.id) || AssistShareFeature.managedExpected(u.id) != null) continue;
            back.get(e.value.before, IntSeq::new).add(e.key);
        }
        for(ObjectMap.Entry<UnitCommand, IntSeq> e : back){
            UnitCommand command = e.key;
            e.value.chunked(1000, ids -> Call.setUnitCommand(player, ids, command));
        }
        for(int i = 0; i < done.size; i++) taken.remove(done.get(i));
        if(all) manual.clear();
    }

    /**
     * Общий выключатель юнит-автоматики: вернуть всем прежнюю команду. Зовётся после остальных фич, поэтому юнит,
     * которого успел одолжить и тут же вернуть на «помогать» Assist Split или отзыв, тоже получает исходную команду.
     */
    static void standDown(){
        ObjectMap<UnitCommand, IntSeq> back = new ObjectMap<>();
        for(IntMap.Entry<Taken> e : taken){
            Unit u = Groups.unit.getByID(e.key);
            if(!UnitAutomation.stillOurs(u, UnitCommand.assistCommand, e.value.sentMs, graceMs)) continue;
            back.get(e.value.before, IntSeq::new).add(e.key);
        }
        for(ObjectMap.Entry<UnitCommand, IntSeq> e : back){
            UnitCommand command = e.key;
            e.value.chunked(1000, ids -> Call.setUnitCommand(player, ids, command));
        }
        taken.clear();
    }

    /** Окно «какие типы помогают»: открывается кнопкой в окне функций клиента. */
    public static void showSettings(){
        if(ui == null) return;
        BaseDialog dialog = new BaseDialog("@client.sonka.builderassist.open");
        dialog.addCloseButton();
        dialog.cont.defaults().left().pad(6f);
        dialog.cont.add("@client.sonka.builderassist.hint").wrap().width(420f).row();
        dialog.cont.check("@client.sonka.builderassist.enable", enabled(), b -> {
            if(b != enabled()) toggle();
        }).row();
        for(UnitType type : types()){
            dialog.cont.table(row -> {
                row.defaults().left();
                row.check("", allowed(type), b -> setType(type, b));
                row.image(type.uiIcon).size(40f).padLeft(8f);
                row.add(type.localizedName).padLeft(8f);
            }).row();
        }
        dialog.show();
    }

    private static final class Taken{
        final UnitCommand before;
        final long sentMs;

        Taken(UnitCommand before, long sentMs){
            this.before = before;
            this.sentMs = sentMs;
        }
    }
}
