package sonkaextras.procdriver;

import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.world.blocks.logic.LogicBlock.*;

import static mindustry.Vars.*;

/**
 * «Рябь стреляет только по заряженным турелям» (идея sonka).
 * <p>
 * Для каждой привязанной Ряби берём ближайшую ЗАРЯЖЕННУЮ вражескую турель в её дальности
 * (дальше minRange - иначе снаряд упадёт на месте) и пишем `control shoot`. Если цели нет -
 * `shoot 0`: пока процессор «держит» турель командами, её собственный автоприцел отключён
 * (logicControlCooldown), то есть Рябь молчит, а не лупит по всему подряд.
 * <p>
 * Турели статичны, поэтому упреждения нет; ближайшая цель детерминирована - при том же мире
 * код тот же и в процессор ничего не пишется.
 */
public class RippleRole implements ProcRole{
    @Override public String id(){ return "ripple"; }
    @Override public String nameKey(){ return "client.sonka.procdriver.role.ripple"; }

    @Override
    public String generate(LogicBuild proc, Seq<LogicLink> links, ProcDriver.Scan scan){
        var sb = new StringBuilder(ProcDriver.marker).append(id()).append('\n');
        boolean any = false;
        for(var l : links){
            if(!l.valid) continue;
            var b = world.build(l.x, l.y);
            if(b == null || b.block != Blocks.ripple || !(b instanceof Turret.TurretBuild t)) continue;
            any = true;

            float range = t.range(), min = ((Turret)t.block).minRange;
            Building best = null;
            float bestD = Float.MAX_VALUE;
            for(int i = 0; i < scan.chargedTurrets.size; i++){
                var e = scan.chargedTurrets.get(i);
                float d = t.dst(e);
                //цель берётся «по краю»: снаряд с разлётом достаёт здание, у которого в зоне хотя бы край
                if(d > range + e.block.size * tilesize / 2f - tilesize || d < min) continue;
                if(d < bestD){
                    bestD = d;
                    best = e;
                }
            }
            if(best == null){
                sb.append(ProcDriver.shoot(l.name, t.x, t.y, false));
            }else{
                //центр здания, но не дальше дальности: иначе снаряд клампится по дальности и недолетает
                float tx = best.x, ty = best.y;
                float d = t.dst(tx, ty);
                if(d > range){
                    float k = range / d;
                    tx = t.x + (tx - t.x) * k;
                    ty = t.y + (ty - t.y) * k;
                }
                sb.append(ProcDriver.shoot(l.name, tx, ty, true));
            }
        }
        //нет ни одной привязанной Ряби - писать нечего, оставляем как есть
        return any ? sb.toString() : null;
    }
}
