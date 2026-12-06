package sonkaextras;

import arc.*;
import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.distribution.*;

import static mindustry.Vars.*;
import static mindustry.client.ClientVars.*;

/**
 * Умные пересечения при протяжке линии (конвейер / мост / труба) с чужими линиями.
 * <p>
 * Общая идея: «что стоит на клетке» - это не только построенное здание. Для планировщика линии клетка занята
 * <b>эффективным блоком</b>: планом в очереди игрока (или замороженным планом) либо построенным зданием, в таком приоритете. Тогда новая линия, пересекающая ПЛАНЫ, ведёт себя ровно так же,
 * как пересекающая готовые блоки: конвейер x конвейер = перекрёсток, конвейер x перекрёсток/инвертированный
 * сортировщик = они остаются на месте, мосты не садятся на ленты и т.д.
 * <p>
 * Настройка {@link #key} (секция «Строительство и схемы», по умолчанию ВКЛ) отключает все правки целиком - остаётся ваниль.
 */
public final class LineCrossings{
    public static final String key = "sonka-linecrossings";

    //результат последнего lookup(): работаем только в главном потоке, поэтому общие поля безопасны
    private static Block lkBlock = Blocks.air;
    private static int lkRotation;
    /** true: блок из плана игрока или здание нашей команды (его команда нам "своя"); false: чужое здание. */
    private static boolean lkOwn;

    private LineCrossings(){
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, true);
    }

    /** План в очереди игрока или замороженный план ровно на этой клетке (в т.ч. на снос), иначе null. Планы очереди главнее замороженных. */
    public static @Nullable BuildPlan planAt(int x, int y){
        Queue<BuildPlan> queue = player == null || player.unit() == null ? null : player.unit().plans;
        if(queue != null){
            for(int i = 0; i < queue.size; i++){ //без итератора: он мусорит и «залипает» при выходе из цикла
                BuildPlan plan = queue.get(i);
                if(plan.x == x && plan.y == y) return plan;
            }
        }
        for(int i = 0; i < frozenPlans.size; i++){
            BuildPlan plan = frozenPlans.get(i);
            if(plan.x == x && plan.y == y) return plan;
        }
        return null;
    }

    private static void lookup(Tile tile){
        lkBlock = Blocks.air;
        lkRotation = 0;
        lkOwn = true;
        if(tile == null) return;

        //стройка (ConstructBuild) остаётся «стройкой», даже если её план ещё в очереди: поверх неё другой блок ванильно ставить
        //нельзя (Build.validPlace пускает только тот же тип, а BuilderComp выкидывает такой план), поэтому линия обходит её
        //как раньше, а не подставляет план, который будет отклонён
        Building build = tile.build;
        if(build instanceof ConstructBuild){
            lkBlock = tile.block();
            lkRotation = build.rotation;
            lkOwn = player == null || build.team == player.team();
            return;
        }

        BuildPlan plan = planAt(tile.x, tile.y);
        if(plan != null){
            if(plan.breaking) return; //снос в очереди: клетка скоро опустеет
            lkBlock = plan.block == null ? Blocks.air : plan.block;
            lkRotation = plan.rotation;
            return;
        }

        lkBlock = tile.block();
        lkRotation = build == null ? 0 : build.rotation;
        lkOwn = build == null || player == null || build.team == player.team();
    }

    /** Блок, который будет на клетке: план (кроме сноса) > построенное здание. Снос в очереди = воздух. */
    public static Block blockAt(Tile tile){
        lookup(tile);
        return lkBlock;
    }

    /** Поворот блока из {@link #blockAt}. */
    public static int rotationAt(Tile tile){
        lookup(tile);
        return lkRotation;
    }

    /** Перекрёсток или инвертированный сортировщик без конфига: вещество идёт насквозь, поэтому поверх них конвейер не кладём. */
    public static boolean isPassThrough(Block block){
        return block instanceof Junction || (block instanceof Sorter s && s.invert);
    }

    /**
     * Клетка линии-конвейера лежит поперёк чужого КОНВЕЙЕРА (построенного, в стройке или в плане): ставится перекрёсток.
     * Параллельный конвейер (вдоль/против линии) не считается - он просто заменяется, как в ванили.
     */
    public static boolean crossesConveyor(BuildPlan req){
        Tile tile = req.tile();
        if(tile == null) return false;
        lookup(tile);
        return lkOwn && lkBlock instanceof Conveyor && Mathf.mod(lkRotation - req.rotation, 2) == 1;
    }

    /**
     * Наш конвейер (построенный, в стройке-плане или только в очереди) на клетке; rotation &lt; 0 - любой поворот.
     * Нужен трубе поверх конвейеров ({@link PipeOverBelts}): мост ставится на такой конвейер вместо него.
     */
    public static boolean ownBeltAt(Tile tile, int rotation){
        if(tile == null) return false;
        lookup(tile);
        return lkOwn && lkBlock instanceof Conveyor && (rotation < 0 || lkRotation == rotation);
    }

    private static boolean adjacent(BuildPlan a, BuildPlan b){
        return Math.abs(a.x - b.x) + Math.abs(a.y - b.y) == 1;
    }

    /**
     * Из готовой линии конвейеров убирает внутренние клетки, где уже стоит (или запланирован) перекрёсток либо
     * инвертированный сортировщик: они остаются как есть, линия просто течёт сквозь них. Работает только на прямом
     * участке (до и после клетки соседние плани линии на одной прямой): перекрёсток не умеет поворачивать.
     * Первая и последняя клетки не трогаются - линия, начатая/законченная на перекрёстке, заменяет его, как в ванили.
     */
    public static void keepCrossings(Seq<BuildPlan> plans){
        if(!enabled() || plans.size < 3) return;
        for(int i = plans.size - 2; i >= 1; i--){
            BuildPlan p = plans.get(i);
            if(p.breaking || !(p.block instanceof Conveyor || p.block instanceof Junction)) continue; //мосты и пр. не трогаем
            Tile tile = p.tile();
            if(tile == null) continue;
            lookup(tile);
            if(!lkOwn || !isPassThrough(lkBlock)) continue;
            BuildPlan a = plans.get(i - 1), b = plans.get(i + 1);
            if(!adjacent(a, p) || !adjacent(p, b)) continue;
            if(p.x - a.x != b.x - p.x || p.y - a.y != b.y - p.y) continue;
            plans.remove(i);
        }
    }

    /**
     * Ограничение для цепочки мостов: промежуточные узлы не садятся на ленты, лежащие ПОПЕРЁК линии (построенные или в плане) -
     * мост перелетает над ними, а не режет их и не берёт их груз. Ленты вдоль линии не считаются (мост заменяет их, как раньше),
     * а у перекрёстков/сортировщиков/затворов направления нет - их обходим всегда. Первый и последний узел линии остаются
     * там, где их поставил игрок. null - ограничения нет (линия не прямая, узлов мало или фича выключена).
     */
    public static @Nullable Boolf<Point2> beltAvoidance(Seq<Point2> points){
        if(!enabled() || points.size < 3) return null;
        Point2 a = points.first(), b = points.peek();
        boolean horizontal = a.y == b.y;
        if(!horizontal && a.x != b.x) return null; //ломаная/диагональ: оси нет
        int perpendicular = horizontal ? 1 : 0; //чётный поворот = движение по X
        return p -> {
            Tile tile = world.tile(p.x, p.y);
            if(tile == null) return false;
            lookup(tile);
            Block block = lkBlock;
            if(block instanceof Conveyor || block instanceof StackConveyor || block instanceof Duct){
                return Mathf.mod(lkRotation, 2) == perpendicular;
            }
            return block instanceof Junction || block instanceof Sorter || block instanceof OverflowGate;
        };
    }
}
