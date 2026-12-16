package sonkaextras.procdriver;

import qol.core.UnitAutomation;
import arc.*;
import arc.input.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.input.*;
import mindustry.world.blocks.logic.LogicBlock.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Shift-постановка (схема или линия блоков с зажатым Shift) уходит в автопостройку через процессор - так же, как её
 * подхватывает обычная автопостройка ({@code qol.autobuildschematic.AutoBuildSchematicFeature}), только строить будет
 * процессор с юнитами, поэтому работает и на сервере (у обычной там нет RPC и она отказывается).
 * <p>
 * Условие: у игрока есть процессор с ролью «автопостройка» (не на паузе). Тогда:
 * <ul>
 *   <li>Shift + клик со схемой в руке: планы схемы забираются в задание, в руках схема исчезает;</li>
 *   <li>Shift при постановке линии/блока ({@link LineConfirmEvent}): свежие планы вынимаются из очереди игрока
 *   и забираются в задание.</li>
 * </ul>
 * Нет такого процессора - ничего не происходит, и тот же Shift остаётся за обычной автопостройкой (она на время
 * Shift-постановки уступает этому хуку через {@link #engaged}, чтобы не получить те же планы вторым).
 * <p>
 * Какому процессору отдать, если их несколько: те, что сейчас что-то строят, главнее простаивающих (одна схема не
 * разваливается на два задания одного типа юнитов), среди них - ближайший к планам. Выключается галочкой в окне роли.
 */
public final class AutoBuildShift{
    public static final String enabledKey = "sonka-autobuild-shift";

    /** Планы очереди игрока, которые мы уже видели: всё, чего здесь нет на момент LineConfirmEvent, добавлено этой постановкой. */
    private static final Set<BuildPlan> known = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Seq<BuildPlan> fresh = new Seq<>();
    private static boolean mouseWasDown;

    private AutoBuildShift(){}

    public static void init(){
        Events.run(Trigger.update, AutoBuildShift::update);
        Events.on(LineConfirmEvent.class, e -> onLineConfirm());
        Events.on(WorldLoadEvent.class, e -> {
            known.clear();
            mouseWasDown = false;
        });
    }

    public static boolean enabled(){
        return ProcDriver.enabled() && Core.settings.getBool(enabledKey, true);
    }

    /** Бинд автопостройки (по умолчанию Shift): тот же, что у обычной автопостройки, правый Shift тоже считается, пока бинд на левом. */
    static boolean shiftDown(){
        return Core.input.keyDown(Binding.autoBuildModifier)
            || (Binding.autoBuildModifier.value.key == KeyCode.shiftLeft && Core.input.keyDown(KeyCode.shiftRight));
    }

    static boolean sharesShift(){
        KeyCode key = Binding.autoBuildModifier.value.key;
        return key == KeyCode.shiftLeft || key == KeyCode.shiftRight;
    }

    /**
     * Возьмёт ли хук эти планы: есть ли процессор, которому их можно отдать. Обычная автопостройка спрашивает об этом
     * и уступает.
     */
    public static boolean engaged(Seq<BuildPlan> plans){
        return target(plans) != null;
    }

    /** Процессор, которому отдать планы; null - некому (нет роли / на паузе / проиграл конфликт / выключено). */
    static LogicBuild target(Seq<BuildPlan> plans){
        if(!enabled() || UnitAutomation.paused() || player == null || player.team() == null) return null;

        //центр планов (в тайлах); без планов - позиция игрока
        float cx = 0f, cy = 0f;
        int n = 0;
        for(var p : plans){
            if(!AutoBuildJob.takes(p)) continue;
            cx += p.x;
            cy += p.y;
            n++;
        }
        if(n == 0) return null;
        cx /= n;
        cy /= n;

        LogicBuild best = null;
        boolean bestActive = false;
        float bestDst = 0f;
        for(var proc : ProcDriver.withRole(player.team(), AutoBuildRole.ID)){
            var job = AutoBuildRole.job(proc);
            if(job != null && (job.paused || AutoBuildRole.conflict(proc, job) != null)) continue;
            boolean active = job != null && !job.finished && job.total() > 0;
            float dst = Mathf.dst2(proc.tileX(), proc.tileY(), cx, cy);
            if(best == null || (active && !bestActive) || (active == bestActive && dst < bestDst)){
                best = proc;
                bestActive = active;
                bestDst = dst;
            }
        }
        return best;
    }

    /**
     * Забирает планы в задание подходящего процессора.
     * @return сколько взято; взятые планы из {@code plans} убраны (остальные - стройки на удаление - остаются игроку)
     */
    public static int claim(Seq<BuildPlan> plans){
        var proc = target(plans);
        if(proc == null) return 0;
        int n = AutoBuildRole.jobOrCreate(proc).take(plans);
        if(n > 0){
            plans.removeAll(AutoBuildJob::takes);
            //код с новыми планами уходит в процессор сразу, а не со следующим сканом (юниты берутся за дело без паузы)
            ProcDriver.writeNow(proc);
            if(ui != null) ui.showInfoToast(Core.bundle.format("client.sonka.autobuild.shift", n, proc.tileX(), proc.tileY()), 3f);
        }
        return n;
    }

    public static void syncKnown(){
        known.clear();
        if(player.unit() != null) for(BuildPlan p : player.unit().plans()) known.add(p);
    }

    private static void update(){
        if(state.isMenu() || player == null || player.team() == null){
            mouseWasDown = false;
            return;
        }

        syncKnown();

        boolean mouseDown = Core.input.keyDown(KeyCode.mouseLeft);
        boolean pressed = mouseDown && !mouseWasDown;
        mouseWasDown = mouseDown;

        if(!pressed || !enabled() || !shiftDown() || Core.scene.hasMouse()) return;

        //схема в руках: клик со Shift кладёт её не в очередь игрока, а в задание процессора
        var selected = control.input.selectPlans;
        if(selected.isEmpty()) return;
        claim(selected);
    }

    private static void onLineConfirm(){
        if(!enabled() || state.isMenu()) return;
        //Shift-цепочка мостов (обход препятствий) строится самим игроком, пока бинд сидит на том же Shift
        lineConfirmed(shiftDown() && !(control.input.bridgePathLine && sharesShift()));
    }

    /**
     * Игрок только что подтвердил линию/блок: всё, чего не было в очереди раньше, добавлено этой постановкой.
     * @param take держал ли он Shift (иначе только запоминаем очередь)
     */
    public static int lineConfirmed(boolean take){
        if(player == null || player.team() == null || player.dead() || player.unit() == null) return 0;

        fresh.clear();
        for(BuildPlan p : player.unit().plans()){
            if(!known.contains(p)) fresh.add(p);
        }
        syncKnown();

        if(fresh.isEmpty() || !take) return 0;

        //claim вынимает взятые планы из fresh, поэтому из очереди игрока убираем те, что остались там, а не в fresh
        var all = new Seq<BuildPlan>(fresh);
        int n = claim(fresh);
        if(n > 0){
            for(BuildPlan p : all){
                if(!fresh.contains(p, true)) player.unit().plans.remove(p);
            }
            syncKnown();
        }
        return n;
    }
}
