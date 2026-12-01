package sonkaextras.procdriver;

import arc.*;
import arc.math.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.*;
import mindustry.gen.*;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.world.blocks.logic.LogicBlock.*;
import mindustry.world.blocks.units.RepairTurret;

import static mindustry.Vars.*;

/**
 * «Умные знамения»: не стреляют по юнитам, которых лечит вражеская ремонтная турель (идея sonka).
 * <p>
 * Знамение стоит на дорогих патронах (кванты/сплав) и бьёт раз в ~3 с - выстрел по юниту, который
 * тут же отремонтируют, выброшен впустую. Поэтому цель выбирает клиент: самый «жирный» (как у
 * UnitSorts.strongest) вражеский юнит в дальности, который НЕ в зоне ремонта.
 * <p>
 * Нет подходящего юнита - бьём ВРАЖЕСКОЕ ЗДАНИЕ так же, как это делает сама турель (Units.findEnemyTile:
 * приоритет блока, затем близость). Это важно: пока процессор «держит» турель командами, её автоприцел
 * отключён, и версия «нет юнита = молчим» оставляла Знамение немым при любой атаке на базу (юнитов нет -
 * стрелять нечем). Молчим только если в радиусе нет вообще ничего, или турель не готова.
 * <p>
 * Выстрел рельсовый, мгновенный: упреждение небольшое - на время разворота, берётся из скорости юнита.
 * <p>
 * Ремонтные турели и пункты в цели не берутся никогда (ни как здание-запасной вариант, ни насквозь: если на линии рельса
 * стоит ремонтная постройка, по зданию за ней тоже не стреляем).
 * <p>
 * «Защита ремонтом» (см. {@link ProcDriver.Scan#healed}): считаются только РАБОТАЮЩИЕ ремонтные турели и пункты
 * (есть питание, не отключены), к радиусу лечения добавлен запас и упреждение по скорости юнита. Рельс
 * пробивает ВСЁ на линии длиной в дальность турели, поэтому по зданию тоже не стреляем, если на линии огня стоит
 * вылеченный юнит: иначе «выстрел по зданию» превращался в выстрел по юниту у ремонтной турели.
 * <p>
 * Прицел с гистерезисом: пока цель та же и сместилась меньше чем на {@link #AIM_TOLERANCE_TILES}/треть хитбокса,
 * в код пишется прежняя точка - иначе движущийся юнит заставлял бы переписывать процессор каждый скан и съедал
 * серверный лимит конфигов (а срочная запись «замолчать» стояла бы в очереди).
 */
public class ForeshadowRole implements ProcRole, ProcDriver.Resettable{
    /** Тиков упреждения: разворот знамения (rotateSpeed 1.5) + задержка между сканами. Больше - промахи на виражах. */
    private static final float LEAD_TICKS = 10f;
    /** Цель держим, пока она годится: иначе при двух близких по «жирности» юнитах цель дёргалась бы между ними каждый скан. */
    private final IntIntMap held = new IntIntMap();
    /** Последний записанный прицел по турели (ключ = позиция): [id юнита, x, y]. */
    private final IntMap<float[]> aims = new IntMap<>();
    /** Допуск гистерезиса прицела, в блоках: меньше этого смещение цели не повод переписывать код. */
    private static final float AIM_TOLERANCE_TILES = 1f;
    /** Лечимые юниты в дальности текущей турели - преграда на линии выстрела по зданию. */
    private final Seq<Unit> covered = new Seq<>();

    @Override public String id(){ return "foreshadow"; }
    @Override public String nameKey(){ return "client.sonka.procdriver.role.foreshadow"; }
    @Override public void reset(){ held.clear(); aims.clear(); }

    @Override
    public String generate(LogicBuild proc, Seq<LogicLink> links, ProcDriver.Scan scan){
        var sb = new StringBuilder(ProcDriver.marker).append(id()).append('\n');
        var st = new StringBuilder();
        boolean any = false;
        for(var l : links){
            if(!l.valid) continue;
            var b = world.build(l.x, l.y);
            if(b == null || b.block != Blocks.foreshadow || !(b instanceof Turret.TurretBuild t)) continue;
            any = true;
            if(st.length() > 0) st.append("; ");

            //не готова (нет патронов или энергии) - стрелять нечем, держать цель незачем
            if(!ProcDriver.ready(t)){
                held.remove(b.pos(), -1);
                aims.remove(b.pos());
                sb.append(ProcDriver.shoot(l.name, t.x, t.y, false));
                st.append(Core.bundle.format("client.sonka.procdriver.st.notready", l.name));
                continue;
            }

            Unit target = null;
            int prev = held.get(b.pos(), -1);
            var old = prev < 0 ? null : Groups.unit.getByID(prev);
            if(old != null && valid(old, t, scan)){
                target = old;
            }else{
                target = Units.bestEnemy(scan.team, t.x, t.y, t.range(), u -> valid(u, t, scan), UnitSorts.strongest);
            }

            if(target != null){
                held.put(b.pos(), target.id);
                float ax = target.x + target.vel.x * LEAD_TICKS, ay = target.y + target.vel.y * LEAD_TICKS;
                //гистерезис: та же цель и почти там же - оставляем прежнюю точку, код не меняется
                float tol = Math.max(AIM_TOLERANCE_TILES * tilesize, target.hitSize * 0.3f);
                var old2 = aims.get(b.pos());
                if(old2 != null && (int)old2[0] == target.id && Mathf.within(old2[1], old2[2], ax, ay, tol)){
                    ax = old2[1];
                    ay = old2[2];
                }else{
                    aims.put(b.pos(), new float[]{target.id, ax, ay});
                }
                sb.append(ProcDriver.shoot(l.name, ax, ay, true));
                st.append(Core.bundle.format("client.sonka.procdriver.st.unit", l.name, target.type.localizedName, target.tileX(), target.tileY()));
                continue;
            }
            held.remove(b.pos(), -1);
            aims.remove(b.pos());

            //юнитов нет (или все под ремонтом): здания - как у самой турели, но не через вылеченных юнитов (рельс их заденет)
            float range = t.range();
            covered.clear();
            Units.nearbyEnemies(scan.team, t.x - range, t.y - range, range * 2f, range * 2f, u -> {
                if(!u.dead() && u.isAdded() && u.targetable(scan.team) && !u.inFogTo(scan.team) && scan.healed(u)) covered.add(u);
            });
            Building bt = Units.findEnemyTile(scan.team, t.x, t.y, range,
                e -> buildingTarget(e, scan) && !crossesCovered(t, e, range) && !crossesRepair(t, e, range, scan));
            if(bt == null){
                sb.append(ProcDriver.shoot(l.name, t.x, t.y, false));
                //молчим из-за вылеченных юнитов/ремонтных турелей на линии, а не потому что бить нечего - в статусе это видно
                boolean blocked = Units.findEnemyTile(scan.team, t.x, t.y, range, e -> buildingTarget(e, scan)) != null;
                st.append(Core.bundle.format(blocked ? "client.sonka.procdriver.st.covered" : "client.sonka.procdriver.st.idle", l.name));
            }else{
                sb.append(ProcDriver.shoot(l.name, bt.x, bt.y, true));
                st.append(Core.bundle.format("client.sonka.procdriver.st.building", l.name, bt.block.localizedName, bt.tileX(), bt.tileY()));
            }
        }
        if(!any){
            ProcDriver.status(proc, Core.bundle.format("client.sonka.procdriver.st.nolink", Blocks.foreshadow.localizedName));
            return null;
        }
        //сколько ремонтных построек учитывается и сколько отброшено как неработающие - чтобы было видно, почему юнит «не под защитой»
        st.append("\n").append(Core.bundle.format("client.sonka.procdriver.st.repairs", scan.repairs.size, scan.repairsOff));
        ProcDriver.status(proc, st.toString());
        return sb.toString();
    }

    /**
     * Рельс летит от турели через точку прицела и дальше - на всю дальность и пробивает всё на пути. Здание «закрыто»,
     * если на этой линии (с поправкой на хитбокс) стоит хоть один вылеченный юнит из {@link #covered}.
     */
    private boolean crossesCovered(Turret.TurretBuild t, Building e, float range){
        if(covered.isEmpty()) return false;
        float dx = e.x - t.x, dy = e.y - t.y;
        float len = Mathf.len(dx, dy);
        if(len < 1f) return false;
        dx /= len;
        dy /= len;
        for(int i = 0; i < covered.size; i++){
            var u = covered.get(i);
            float ux = u.x - t.x, uy = u.y - t.y;
            float along = ux * dx + uy * dy;
            if(along < 0f || along > range + u.hitSize / 2f) continue;
            //расстояние от юнита до линии; полполя блока запаса - рельс бьёт по хитбоксу
            float off = Math.abs(ux * dy - uy * dx);
            if(off < u.hitSize / 2f + tilesize / 2f) return true;
        }
        return false;
    }

    /**
     * Годится ли здание в цель. Ремонтные турели и ремонтные пункты (оба - {@link RepairTurret}) не бьём никогда, даже
     * когда больше нечего: их защита нужна нам же как признак «юнит под ремонтом», а выстрел по ним - трата дорогого патрона.
     */
    private static boolean buildingTarget(Building e, ProcDriver.Scan scan){
        return !(e.block instanceof RepairTurret) && !e.block.underBullets && !e.inFogTo(scan.team);
    }

    /**
     * Рельс пробивает всё на линии: здание «за» ремонтной турелью/пунктом нельзя бить, иначе выстрел «не по ней» всё равно
     * её сожжёт. Считаются ВСЕ вражеские ремонтные постройки (и неработающие: они чинятся и включаются обратно).
     */
    private static boolean crossesRepair(Turret.TurretBuild t, Building e, float range, ProcDriver.Scan scan){
        if(scan.repairsAll.isEmpty()) return false;
        float dx = e.x - t.x, dy = e.y - t.y;
        float len = Mathf.len(dx, dy);
        if(len < 1f) return false;
        dx /= len;
        dy /= len;
        for(int i = 0; i < scan.repairsAll.size; i++){
            var r = scan.repairsAll.get(i);
            float rx = r.x - t.x, ry = r.y - t.y;
            float along = rx * dx + ry * dy;
            float half = r.block.size * tilesize / 2f;
            if(along < -half || along > range + half) continue;
            //расстояние от центра ремонтной постройки до линии; полблока запаса - рельс бьёт по хитбоксу здания
            if(Math.abs(rx * dy - ry * dx) < half + tilesize / 2f) return true;
        }
        return false;
    }

    private static boolean valid(Unit u, Turret.TurretBuild t, ProcDriver.Scan scan){
        return u != null && u.isAdded() && !u.dead() && u.team != scan.team && u.targetable(scan.team) && !u.inFogTo(scan.team)
            && u.within(t, t.range() + u.hitSize / 2f) && !scan.healed(u);
    }
}
