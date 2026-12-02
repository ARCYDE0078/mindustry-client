package sonkaextras.procdriver;

import arc.*;
import arc.scene.style.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.ui.*;
import mindustry.ui.dialogs.*;
import mindustry.world.blocks.logic.LogicBlock.*;

import static mindustry.Vars.*;

/**
 * «Автопостройка схемы через процессор» (идея sonka): процессор раздаёт `ucontrol build` юнитам-строителям, клиент
 * переписывает его код по мере готовности. Подробности и зачем так - {@link AutoBuildJob}.
 * <p>
 * Задание живёт в памяти клиента (ключ = позиция процессора) и пропадает при смене мира; код в процессоре при этом
 * остаётся и доделывает свою текущую пачку без клиента.
 */
public class AutoBuildRole implements ProcRole, ProcDriver.Resettable{
    public static final String ID = "autobuild";
    /** Если один круг по юнитам дольше этого (тиков), юниты начнут выпадать из-под контроля (таймаут 600 тиков). */
    private static final float SLOW_PASS_TICKS = 300f;

    private static final IntMap<AutoBuildJob> jobs = new IntMap<>();

    @Override public String id(){ return ID; }
    @Override public String nameKey(){ return "client.sonka.procdriver.role.autobuild"; }
    @Override public void reset(){ jobs.clear(); }
    @Override public boolean hasSettings(){ return true; }
    @Override public void showSettings(LogicBuild proc){ showDialog(proc); }

    public static AutoBuildJob job(LogicBuild proc){
        return jobs.get(proc.pos());
    }

    /** Задание процессора; создаётся с самым частым типом строителей (поли по умолчанию). */
    public static AutoBuildJob jobOrCreate(LogicBuild proc){
        var job = jobs.get(proc.pos());
        if(job == null){
            job = new AutoBuildJob(proc.pos(), defaultType(proc));
            jobs.put(proc.pos(), job);
        }
        return job;
    }

    /** Строитель, которого в команде больше всего: именно им игрок, скорее всего, и хочет строить. */
    static UnitType defaultType(LogicBuild proc){
        UnitType best = UnitTypes.poly;
        int bestN = -1;
        for(var t : candidates()){
            int n = proc.team.data().countType(t);
            if(n > bestN){
                bestN = n;
                best = t;
            }
        }
        return best;
    }

    /** Типы юнитов, которыми процессор может строить. */
    public static Seq<UnitType> candidates(){
        return content.units().select(u -> u.buildSpeed > 0f && u.logicControllable && !u.isHidden());
    }

    @Override
    public String generate(LogicBuild proc, Seq<LogicLink> links, ProcDriver.Scan scan){
        var job = jobs.get(proc.pos());
        if(job == null){
            ProcDriver.status(proc, Core.bundle.get("client.sonka.autobuild.st.nojob"));
            return null; //код процессора (например, после перезахода) не трогаем: он доделает свою пачку
        }

        //на сервере/карте правила могут запрещать логике управлять юнитами и строить ими: код тогда бесполезен
        if(!state.rules.logicUnitControl || !state.rules.logicUnitBuild){
            ProcDriver.status(proc, Core.bundle.get("client.sonka.autobuild.st.rules"));
            return null;
        }

        //два задания на одном типе юнитов стали бы перехватывать друг у друга юнитов
        var other = conflict(proc, job);
        if(other != null){
            ProcDriver.status(proc, Core.bundle.format("client.sonka.autobuild.st.conflict", other.procPos >> 16, other.procPos & 0xFFFF, job.unitType.localizedName));
            return AutoBuildJob.idle();
        }

        String code = job.update(proc.team);
        job.tooSlow = job.passTicks(proc.ipt) > SLOW_PASS_TICKS;
        ProcDriver.status(proc, job.statusText());
        return code;
    }

    /** Другое активное задание того же типа юнитов с меньшей позицией (оно побеждает). */
    static AutoBuildJob conflict(LogicBuild proc, AutoBuildJob job){
        for(var e : jobs.values()){
            if(e == job || e.unitType != job.unitType || e.paused || e.finished || e.plans.isEmpty()) continue;
            if(e.procPos < job.procPos && world.build(e.procPos) instanceof LogicBuild b && b.team == proc.team) return e;
        }
        return null;
    }

    //region окно

    public static void showDialog(LogicBuild proc){
        var job = jobOrCreate(proc);
        var dialog = new BaseDialog("@client.sonka.autobuild.title");
        float w = 460f;
        //всё содержимое в прокручиваемой панели: на низком окне / телефоне подсказка с кнопками иначе не помещается
        dialog.cont.pane(Styles.noBarPane, c -> {
            c.top().left();
            c.add("@client.sonka.autobuild.hint").width(w).wrap().left().row();
            c.label(() -> Core.bundle.format("client.sonka.procdriver.status", ProcDriver.statusText(proc)))
                .width(w).wrap().left().padTop(6f).padBottom(6f).row();

            c.check("@client.sonka.autobuild.shiftcheck", AutoBuildShift.enabled(), v -> Core.settings.put(AutoBuildShift.enabledKey, v))
                .left().width(w).padBottom(6f).row();

            c.add("@client.sonka.autobuild.unittype").left().row();
            c.pane(Styles.noBarPane, t -> {
                int col = 0;
                for(var type : candidates()){
                    t.button(new TextureRegionDrawable(type.uiIcon), Styles.clearTogglei, 36f, () -> job.setType(type))
                        .update(b -> b.setChecked(job.unitType == type))
                        .size(48f).tooltip(type.localizedName + " (" + proc.team.data().countType(type) + ")");
                    if(++col % 8 == 0) t.row();
                }
            }).width(w).maxHeight(110f).left().row();

            c.table(t -> {
                t.defaults().size(w, 54f).pad(3f);
                t.button("@client.sonka.autobuild.take", Icon.download, Styles.flatt, () -> {
                    var unit = player.unit();
                    int n = unit == null ? 0 : job.take(unit.plans);
                    if(n > 0 && unit != null) unit.clearBuilding();
                    ui.showInfoToast(Core.bundle.format(n > 0 ? "client.sonka.autobuild.taken" : "client.sonka.autobuild.taken.none", n), 3f);
                }).marginLeft(12f).row();
                t.button("@client.sonka.autobuild.pause", Icon.pause, Styles.flatt, () -> {
                    job.paused = !job.paused;
                    job.finished = false;
                }).update(b -> b.setText(Core.bundle.get(job.paused ? "client.sonka.autobuild.resume" : "client.sonka.autobuild.pause")))
                    .marginLeft(12f).row();
                t.button("@client.sonka.autobuild.clear", Icon.trash, Styles.flatt, () -> {
                    job.clear();
                    ProcDriver.release(proc);
                }).marginLeft(12f).row();
            }).row();
        }).grow();

        dialog.addCloseButton();
        dialog.show();
    }

    //endregion
}
