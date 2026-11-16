package sonkaextras.procdriver;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.*;
import mindustry.gen.*;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.world.blocks.logic.LogicBlock.*;

import static mindustry.Vars.*;

/**
 * «Умные знамения»: не стреляют по юнитам, которых лечит вражеская ремонтная турель (идея sonka).
 * <p>
 * Знамение стоит на дорогих патронах (кванты/сплав) и бьёт раз в ~3 с - выстрел по юниту, который
 * тут же отремонтируют, выброшен впустую. Поэтому цель выбирает клиент: самый «жирный» (как у
 * UnitSorts.strongest) вражеский юнит в дальности, который НЕ в зоне ремонта. Нет такого - молчим
 * (`shoot 0`), на здания не переключаемся: просили именно про юнитов, а здания знамение берёт само,
 * если отдать его автоприцелу (снять роль).
 * <p>
 * Выстрел рельсовый, мгновенный: упреждение небольшое - на время разворота, берётся из скорости юнита.
 */
public class ForeshadowRole implements ProcRole, ProcDriver.Resettable{
    /** Тиков упреждения: разворот знамения (rotateSpeed 1.5) + задержка между сканами. Больше - промахи на виражах. */
    private static final float LEAD_TICKS = 10f;
    /** Цель держим, пока она годится: иначе при двух близких по «жирности» юнитах цель дёргалась бы между ними каждый скан. */
    private final IntIntMap held = new IntIntMap();

    @Override public String id(){ return "foreshadow"; }
    @Override public String nameKey(){ return "client.sonka.procdriver.role.foreshadow"; }
    @Override public void reset(){ held.clear(); }

    @Override
    public String generate(LogicBuild proc, Seq<LogicLink> links, ProcDriver.Scan scan){
        var sb = new StringBuilder(ProcDriver.marker).append(id()).append('\n');
        boolean any = false;
        for(var l : links){
            if(!l.valid) continue;
            var b = world.build(l.x, l.y);
            if(b == null || b.block != Blocks.foreshadow || !(b instanceof Turret.TurretBuild t)) continue;
            any = true;

            //заряженность тоже учитываем: без патронов/энергии «стрелять» = зря держать цель
            Unit target = null;
            if(ProcDriver.charged(t)){
                int prev = held.get(b.pos(), -1);
                var old = prev < 0 ? null : Groups.unit.getByID(prev);
                if(old != null && valid(old, t, scan)){
                    target = old;
                }else{
                    target = Units.bestEnemy(scan.team, t.x, t.y, t.range(), u -> valid(u, t, scan), UnitSorts.strongest);
                }
            }
            if(target == null){
                held.remove(b.pos(), -1);
                sb.append(ProcDriver.shoot(l.name, t.x, t.y, false));
            }else{
                held.put(b.pos(), target.id);
                sb.append(ProcDriver.shoot(l.name, target.x + target.vel.x * LEAD_TICKS, target.y + target.vel.y * LEAD_TICKS, true));
            }
        }
        return any ? sb.toString() : null;
    }

    private static boolean valid(Unit u, Turret.TurretBuild t, ProcDriver.Scan scan){
        return u != null && u.isAdded() && !u.dead() && u.team != scan.team && u.targetable(scan.team) && !u.inFogTo(scan.team)
            && u.within(t, t.range() + u.hitSize / 2f) && !scan.healed(u);
    }
}
