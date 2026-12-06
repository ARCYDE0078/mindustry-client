package sonkaextras;

import arc.func.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.client.utils.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;

import static mindustry.Vars.*;

/**
 * Труба, протянутая поперёк конвейеров: вместо пары мостов-ТРУБ (графит + металлическое стекло) поверх ленты
 * ставится пара обычных мостов-ПРЕДМЕТОВ на саму ленту, а лента перелетает над трубой. Клетка ленты освобождается
 * (снос), труба занимает её после этого - тем же отложенным планом, что и у пластаниевой линии
 * ({@link PlastaniumCrossings#flushed}).
 * <p>
 * Работает в два шага вокруг ванильного расчёта мостов {@code Conduit.handlePlacementLine}: {@link #find} до него
 * (клетки пересечений считаются свободными, мост-труба над ними не нужен), {@link #apply} после - подмена плана
 * трубы на мосты и снос. Лента может быть и просто планом в очереди: клетка эффективного блока ({@link LineCrossings#blockAt}).
 * <p>
 * Не трогаем (остаётся ванильный мост-труба): лента вдоль трубы, лента без входа/выхода по обе стороны (она тут
 * начинается/кончается - мосту не от чего/некуда), первая и последняя клетки линии, чужие ленты, стройка (ConstructBuild),
 * пересечения, которые ванильный расчёт перелетел мостом-трубой, и всё, если мост предметов не открыт.
 * Фазовые мосты не используются (им нужна энергия): если лента длиннее дальности обычного моста, остаётся ваниль.
 */
public final class PipeOverBelts{
    private static final Seq<Crossing> found = new Seq<>();
    private static final Seq<BuildPlan> all = new Seq<>();
    /** Линия до ванильного расчёта: ванильный расчёт правит планы на месте, а при отказе (см. {@link #apply}) нужен чистый лист. */
    private static final Seq<BuildPlan> snapshot = new Seq<>();

    private PipeOverBelts(){
    }

    /** Одно пересечение: план трубы на ленте и то, чем он заменяется (мост, мост, труба-или-снос). */
    private static class Crossing{
        BuildPlan plan;
        /** Блок плана трубы на момент поиска: если ванильный расчёт сделал из него мост, пересечение отменяется. */
        Block block;
        final Seq<BuildPlan> replacement = new Seq<>(3);
    }

    /**
     * До ванильного расчёта мостов: ищет пересечения. Возвращает «эту клетку считать свободной» для расчёта или null,
     * если пересечений нет (или фича выключена).
     */
    public static @Nullable Boolf<BuildPlan> find(Seq<BuildPlan> plans){
        found.clear();
        snapshot.clear();
        if(!LineCrossings.enabled() || plans.size < 3 || !Blocks.itemBridge.unlockedNow()) return null;

        all.clear();
        for(int i = 1; i < plans.size - 1; i++){ //крайние клетки не трогаем: линия, начатая/законченная на ленте, остаётся ванильной
            BuildPlan plan = plans.get(i);
            if(plan.breaking || plan.block == null) continue;
            Crossing c = crossing(plans, plan);
            if(c == null) continue;
            found.add(c);
            all.addAll(c.replacement);
        }
        if(found.isEmpty()) return null;
        for(BuildPlan plan : plans) snapshot.add(plan.copy());
        return p -> found.contains(c -> c.plan == p);
    }

    /**
     * После ванильного расчёта: подменяет план трубы на пересечении мостами предметов (и сносом ленты). Пересечение,
     * которое ванильный расчёт перелетел одним мостом-трубой, остаётся таким: лента уже под мостом.
     * @return false: ванильный расчёт сделал из клетки на ленте КОНЕЦ моста-трубы (на ленте его не построить) - линия
     * возвращена в состояние до расчёта, вызывающему нужно посчитать ваниль заново, без этой фичи
     */
    public static boolean apply(Seq<BuildPlan> plans){
        if(found.isEmpty()) return true;
        for(Crossing c : found){
            int index = plans.indexOf(c.plan, true);
            if(index >= 0 && c.plan.block != c.block){
                plans.clear();
                plans.addAll(snapshot);
                found.clear();
                snapshot.clear();
                all.clear();
                return false;
            }
        }

        PlastaniumCrossings.beginGenerated();
        for(Crossing c : found){
            int index = plans.indexOf(c.plan, true);
            if(index < 0) continue; //перелетели мостом-трубой
            plans.remove(index);
            for(int i = 0; i < c.replacement.size; i++){
                BuildPlan plan = c.replacement.get(i);
                plans.insert(index + i, plan);
                if(plan.block instanceof ItemBridge) PlastaniumCrossings.markGenerated(plan); //мост без авто-связи с последним мостом
            }
        }
        found.clear();
        snapshot.clear();
        all.clear();
        return true;
    }

    /** Пересечение на этой клетке или null, если трубу тут надо вести по-старому. */
    private static @Nullable Crossing crossing(Seq<BuildPlan> plans, BuildPlan plan){
        Tile tile = plan.tile();
        if(tile == null || !LineCrossings.crossesConveyor(plan)) return null; //своя лента ПОПЕРЁК трубы
        int dir = LineCrossings.rotationAt(tile);
        ItemBridge bridge = (ItemBridge)Blocks.itemBridge;

        Tile src = skip(plans, tile, (dir + 2) % 4, bridge.range);
        Tile dst = skip(plans, tile, dir, bridge.range);
        if(src == null || dst == null) return null;
        //вход: лента, текущая в нашу сторону; выход: любая лента, кроме идущей навстречу (после моста лента может повернуть)
        if(!LineCrossings.ownBeltAt(src, dir) || !LineCrossings.ownBeltAt(dst, -1) || LineCrossings.rotationAt(dst) == (dir + 2) % 4) return null;
        if(Math.abs(src.x - dst.x) + Math.abs(src.y - dst.y) > bridge.range) return null;
        if(!Build.validPlace(bridge, player.team(), src.x, src.y, dir) || !Build.validPlace(bridge, player.team(), dst.x, dst.y, dir)) return null;
        //один и тот же конец не берём дважды (две ленты рядом с одним концом)
        if(all.contains(p -> (p.x == src.x && p.y == src.y) || (p.x == dst.x && p.y == dst.y))) return null;

        Crossing c = new Crossing();
        c.plan = plan;
        c.block = plan.block;
        //мосты первыми: пока клетка ленты освобождается, ресурс уже идёт по мосту
        c.replacement.add(new BuildPlan(src.x, src.y, dir, bridge, new Point2(dst.x - src.x, dst.y - src.y)));
        c.replacement.add(new BuildPlan(dst.x, dst.y, dir, bridge));
        if(Build.validPlace(plan.block, player.team(), plan.x, plan.y, plan.rotation)){
            c.replacement.add(plan); //клетка пуста (лента пока только в плане): трубу можно ставить сразу, план ленты она заменит
        }else if(tile.build != null){
            //трубу поверх построенного конвейера не поставить: снос, труба встанет, когда клетка освободится
            BuildPlan breaking = new BuildPlan(plan.x, plan.y);
            breaking.block = tile.block();
            breaking.config = plan.copy();
            c.replacement.add(breaking);
        }else{
            return null;
        }
        return c;
    }

    /** От пересечения вдоль ленты мимо клеток самой трубы (поворот линии) до первой клетки вне неё; null - далеко. */
    private static @Nullable Tile skip(Seq<BuildPlan> plans, Tile from, int dir, int range){
        Tile tile = from;
        for(int i = 0; i < range; i++){
            tile = tile.nearby(dir);
            if(tile == null) return null;
            Tile t = tile;
            if(!plans.contains(p -> p.x == t.x && p.y == t.y)) return tile;
        }
        return null;
    }
}
