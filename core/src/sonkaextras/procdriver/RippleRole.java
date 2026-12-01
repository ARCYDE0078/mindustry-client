package sonkaextras.procdriver;

import arc.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.world.blocks.logic.LogicBlock.*;

import static mindustry.Vars.*;

/**
 * «Рябь стреляет только по заряженным турелям» (идея sonka).
 * <p>
 * Для каждой привязанной Ряби берём ближайшую ЗАРЯЖЕННУЮ вражескую турель в её РЕАЛЬНОМ радиусе
 * ({@link #REACH_TILES} блоков, см. ниже; дальше minRange - иначе снаряд упадёт на месте) и пишем
 * `control shoot`. Если цели нет - `shoot 0`: пока процессор «держит» турель командами, её собственный
 * автоприцел отключён (logicControlCooldown), то есть Рябь молчит, а не лупит по всему подряд.
 * <p>
 * Турели статичны, поэтому упреждения нет; ближайшая цель детерминирована - при том же мире
 * код тот же и в процессор ничего не пишется.
 */
public class RippleRole implements ProcRole{
    /**
     * Фактический радиус Ряби, в блоках (от sonka): сама Рябь дальнобойна на {@code range()} (290 = 36,25 блока),
     * но снаряд с осколками (пластаний) и сплэш разлетаются ещё на ~4 блока от точки падения, так что здание
     * в 40 блоках от Ряби поражается. Меньший range() (патч карты) не уменьшает радиус - берём максимум.
     */
    public static final float REACH_TILES = 40f;

    @Override public String id(){ return "ripple"; }
    @Override public String nameKey(){ return "client.sonka.procdriver.role.ripple"; }

    @Override
    public String generate(LogicBuild proc, Seq<LogicLink> links, ProcDriver.Scan scan){
        var sb = new StringBuilder(ProcDriver.marker).append(id()).append('\n');
        var st = new StringBuilder();
        boolean any = false;
        for(var l : links){
            if(!l.valid) continue;
            var b = world.build(l.x, l.y);
            if(b == null || b.block != Blocks.ripple || !(b instanceof Turret.TurretBuild t)) continue;
            any = true;

            float range = t.range(), min = ((Turret)t.block).minRange;
            float reach = Math.max(range, REACH_TILES * tilesize);
            Building best = null;
            float bestD = Float.MAX_VALUE;
            for(int i = 0; i < scan.chargedTurrets.size; i++){
                var e = scan.chargedTurrets.get(i);
                float d = t.dst(e);
                //цель берётся «по краю»: поражается здание, у которого в радиусе хотя бы край
                if(d - e.block.size * tilesize / 2f > reach || d < min) continue;
                if(d < bestD){
                    bestD = d;
                    best = e;
                }
            }
            if(st.length() > 0) st.append("; ");
            if(best == null){
                sb.append(ProcDriver.shoot(l.name, t.x, t.y, false));
                st.append(Core.bundle.format("client.sonka.procdriver.st.idle", l.name));
            }else{
                //центр здания, но не дальше дальности: иначе снаряд клампится по дальности и недолетает -
                //дальше долетают осколки (радиус выше)
                float tx = best.x, ty = best.y;
                float d = t.dst(tx, ty);
                if(d > range){
                    float k = range / d;
                    tx = t.x + (tx - t.x) * k;
                    ty = t.y + (ty - t.y) * k;
                }
                sb.append(ProcDriver.shoot(l.name, tx, ty, true));
                st.append(Core.bundle.format("client.sonka.procdriver.st.building", l.name, best.block.localizedName, best.tileX(), best.tileY()));
            }
        }
        //нет ни одной привязанной Ряби - писать нечего, оставляем как есть
        if(!any){
            ProcDriver.status(proc, Core.bundle.format("client.sonka.procdriver.st.nolink", Blocks.ripple.localizedName));
            return null;
        }
        ProcDriver.status(proc, st.toString());
        return sb.toString();
    }
}
