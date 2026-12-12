package qol.controlhelper.core;

import arc.Events;
import arc.math.geom.Geometry;
import arc.math.geom.Vec2;
import arc.struct.ObjectSet;
import arc.struct.Queue;
import arc.struct.Seq;
import mindustry.client.utils.PlastaniumCrossings;
import mindustry.content.Blocks;
import mindustry.entities.Fires;
import mindustry.entities.Units;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType;
import mindustry.gen.Building;
import mindustry.gen.Unit;
import mindustry.world.Block;
import mindustry.world.Build;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;
import mindustry.world.blocks.defense.turrets.LiquidTurret;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.world.blocks.power.PowerNode;
import qol.core.QueueCoordination;
import qol.core.SafeSettings;

import java.util.function.BooleanSupplier;

import static mindustry.Vars.indexer;
import static mindustry.Vars.player;
import static mindustry.Vars.state;
import static mindustry.Vars.world;

/** Reorders the build queue so turrets near enemies and liquid chains feeding a fire-fighting turret jump to the front. */
public class PlansPrioritizer{
    /** Настройка «снос вперёд стройки» ({@link #moveBreaksFirst}). */
    public static final String BREAK_FIRST_KEY = "planBreakFirst";

    public Seq<PriorityFilter> filters = new Seq<>();
    public Seq<BuildPlan> prioritizedPlans = new Seq<>();
    /* перф: set-зеркало prioritizedPlans (Seq.contains в цикле по очереди давал O(n²) на кадр);
     * перестраивается после removeAll, так что всегда консистентен. prioritize - буфер вместо
     * new Seq каждый кадр */
    private final ObjectSet<BuildPlan> prioritizedSet = new ObjectSet<>();
    /** Текущая очередь игрока множеством - чтобы забывать ушедшие из неё планы за O(n), а не O(n²). */
    private final ObjectSet<BuildPlan> queueSet = new ObjectSet<>();
    private final Seq<BuildPlan> prioritizeTmp = new Seq<>();
    private final Seq<BuildPlan> restTmp = new Seq<>();

    final BooleanSupplier masterEnabled;

    public PlansPrioritizer(BooleanSupplier masterEnabled){
        this.masterEnabled = masterEnabled;
    }

    public void Init(){
        filters.add(new LiquidsFilter(), new TurretsFilter());
        Events.run(EventType.Trigger.update, () -> {
            if(!masterEnabled.getAsBoolean() || !state.isGame() || player == null || player.unit() == null) return;
            boolean prioritizeOn = IsEnabled();
            boolean blockPriorities = BlockPriorities.active();
            boolean breakFirst = SafeSettings.getBool(BREAK_FIRST_KEY, true);
            if(!prioritizeOn && !blockPriorities && !breakFirst) return;
            //Force Build Schematic queues a run of demolish plans, then waits for those exact tiles to
            //clear before queuing the schematic itself - reordering the queue out from under it here
            //could push something else ahead of the still-pending demolish plans and delay that wait
            //indefinitely. See QueueCoordination.
            if(QueueCoordination.forceBuildPending) return;

            Queue<BuildPlan> plans = player.unit().plans;
            if(prioritizeOn) prioritizeByFilters(plans, breakFirst);
            //приоритеты блоков - после узлов: узлы (если включены «первыми») для него важнее любого блока, так что
            //шаг узлов выше и этот друг друга не перебивают
            if(blockPriorities) promoteByBlockPriority(plans, prioritizeOn && SafeSettings.getBool("prioritizePowerNodes", true), breakFirst);
            //снос - последним: он впереди всего, что переставили шаги выше
            if(breakFirst) moveBreaksFirst(plans);
        });
    }

    void prioritizeByFilters(Queue<BuildPlan> plans, boolean breakFirst){
        //забываем планы, которых больше нет в очереди (построены, отменены, сняты). Раньше забывали по «на клетке
        //стоит готовое здание», но у плана ЗАМЕНЫ (апгрейд конвейера в титановый, схема поверх построек) оно там с
        //самого начала: такой план забывался каждый кадр и каждый кадр заново прыгал вперёд, а BuilderComp, если
        //его не построить (далеко / нет ресурса), уводил его назад - первый план скакал каждый кадр (баг 2026-12-11)
        queueSet.clear();
        for(BuildPlan plan : plans) queueSet.add(plan);
        prioritizedPlans.removeAll(plan -> !queueSet.contains(plan));

        prioritizedSet.clear();
        for(int i = 0; i < prioritizedPlans.size; i++) prioritizedSet.add(prioritizedPlans.get(i));

        Seq<BuildPlan> prioritize = prioritizeTmp;
        prioritize.clear();
        outer:
        for(BuildPlan plan : plans){
            if(prioritizedSet.contains(plan)) continue;
            for(PriorityFilter filter : filters){
                if(!filter.ShouldPreoritize(plan)) continue;
                prioritize.add(plan);
                prioritizedPlans.add(plan);
                prioritizedSet.add(plan); //зеркалим и внутри кадра - как старый contains по живому Seq
                continue outer;
            }
        }
        for(BuildPlan plan : prioritize){
            plans.remove(plan);
            plans.addFirst(plan);
        }

        //силовые узлы всегда первыми, даже если их поставили в очередь позже другой схемы: без узлов схема
        //строится обесточенной, а ждать её до конца ради пары узлов незачем. Двигаем только узлы, стоящие
        //ПОСЛЕ первого не-узла, и только те, что движок построит ПРЯМО СЕЙЧАС (см. buildableNow): узел, который
        //не построить (далеко / не хватает ресурса / место занято), BuilderComp каждый кадр уводит в конец очереди,
        //а мы раньше каждый кадр возвращали его вперёд (ещё и задом наперёд) - первый план скакал каждый кадр:
        //юнит дёргался, а помощники с командой «помогать» копировали неисполнимый план и стояли (баг 2026-12-11)
        if(SafeSettings.getBool("prioritizePowerNodes", true)){
            prioritize.clear();
            Unit unit = player.unit();
            Building core = unit.core();
            boolean seenOther = false;
            for(BuildPlan plan : plans){
                if(isPowerNodePlan(plan)){
                    if(seenOther && buildableNow(unit, plan, core)) prioritize.add(plan);
                }else if(!(breakFirst && goesFirst(plan))){
                    //снос, который всё равно уйдёт вперёд, не в счёт: иначе узлы и снос каждый кадр менялись бы местами
                    seenOther = true;
                }
            }
            //с конца, чтобы узлы встали вперёд в том же порядке, в каком стояли
            for(int i = prioritize.size - 1; i >= 0; i--){
                BuildPlan plan = prioritize.get(i);
                plans.remove(plan);
                plans.addFirst(plan);
            }
        }
    }

    /**
     * Приоритеты блоков 1..5 ({@link BlockPriorities}). За кадр вперёд встаёт ОДИН план - самый важный из тех, что
     * движок построит прямо сейчас ({@link #buildableNow}), и только если он строго важнее нынешнего первого; среди
     * равных - кто раньше в очереди. Неисполнимые (далеко / нет ресурса / место занято) не трогаем совсем: их BuilderComp
     * уводит назад, и вернуть их вперёд значило бы снова дёргать первый план каждый кадр (баг 2026-12-11). Когда первый
     * построен или стал неисполнимым, следующим кадром встаёт следующий по важности.
     */
    static void promoteByBlockPriority(Queue<BuildPlan> plans, boolean nodesFirst, boolean breakFirst){
        if(plans.size < 2) return;
        Unit unit = player.unit();
        Building core = unit.core();
        int bestRank = rank(plans.first(), nodesFirst, breakFirst), bestIndex = -1;
        int floor = nodesFirst ? 0 : BlockPriorities.HIGHEST;
        for(int i = 1; i < plans.size && bestRank > floor; i++){
            BuildPlan plan = plans.get(i);
            int r = rank(plan, nodesFirst, breakFirst);
            if(r >= bestRank || !buildableNow(unit, plan, core)) continue;
            bestRank = r;
            bestIndex = i;
        }
        if(bestIndex > 0) plans.addFirst(plans.removeIndex(bestIndex));
    }

    /** Меньше - важнее. Снос при «снос вперёд» - важнее всего; узлы при «силовые узлы первыми» - важнее любого блока. */
    static int rank(BuildPlan plan, boolean nodesFirst, boolean breakFirst){
        if(breakFirst && plan != null && goesFirst(plan)) return -1;
        if(plan == null || plan.breaking || plan.block == null) return BlockPriorities.NORMAL;
        if(nodesFirst && isPowerNodePlan(plan)) return 0;
        return BlockPriorities.get(plan.block);
    }

    /**
     * Все планы сноса, которые движок может выполнить прямо сейчас, - в начало очереди, в прежнем порядке. Разом, а не по
     * одному: BuilderComp ходит раньше нас, и после каждого снесённого блока успевал бы начать стройку, пока следующий
     * снос не подняли. Далёкий снос ждёт на месте (иначе первый план снова скакал бы каждый кадр, баг 2026-12-11).
     */
    void moveBreaksFirst(Queue<BuildPlan> plans){
        if(plans.size < 2) return;
        Unit unit = player.unit();
        Building core = unit.core();
        boolean seenOther = false, move = false;
        for(BuildPlan plan : plans){
            if(!goesFirst(plan)){
                seenOther = true;
            }else if(seenOther && buildableNow(unit, plan, core)){
                move = true;
                break;
            }
        }
        if(!move) return;

        Seq<BuildPlan> front = prioritizeTmp, rest = restTmp;
        front.clear();
        rest.clear();
        for(int i = plans.size; i > 0; i--){
            BuildPlan plan = plans.removeFirst();
            (goesFirst(plan) && buildableNow(unit, plan, core) ? front : rest).add(plan);
        }
        for(BuildPlan plan : front) plans.addLast(plan);
        for(BuildPlan plan : rest) plans.addLast(plan);
    }

    /**
     * Снос, который надо пустить вперёд. Снос старого блока при перестройке линии (узел из-под конвейера, замена трубы) -
     * часть самой стройки и порядка не меняет: сначала должен встать новый узел, иначе сеть порвётся.
     */
    static boolean goesFirst(BuildPlan plan){
        return plan.breaking && !PlastaniumCrossings.waitsFor(plan.x, plan.y);
    }

    /**
     * Построит ли BuilderComp этот план, окажись он первым: те же проверки, по которым движок уводит план в конец
     * очереди (updateBuildLogic) - в радиусе стройки, ресурсов хватает (shouldSkip, он же учитывает stuck от нехватки),
     * место не занято (stuck от validPlaceCoreRange/validPlaceUnit - перепроверяем только у застрявших, там запрос юнитов).
     */
    static boolean buildableNow(Unit unit, BuildPlan plan, Building core){
        float range = state.rules.infiniteResources ? Float.MAX_VALUE : unit.type.buildRange;
        if(plan.dst2(unit) > range * range) return false;
        if(unit.shouldSkip(plan, core)) return false;
        if(plan.stuck){
            Tile tile = plan.tile();
            if(tile == null) return false;
            if(!(tile.build instanceof ConstructBuild) && (!Build.validPlaceCoreRange(plan.block, unit.team, plan.x, plan.y) || !Build.validPlaceUnit(plan.block, plan.x, plan.y))) return false;
        }
        return true;
    }

    /** Достраиваемый узел питания (обычный, мощный, лазерный Эрекира); план сноса и уже построенные - нет. */
    static boolean isPowerNodePlan(BuildPlan plan){
        return plan != null && !plan.breaking && (plan.block instanceof PowerNode || plan.block instanceof mindustry.world.blocks.power.BeamNode);
    }

    public boolean IsEnabled(){
        return SafeSettings.getBool("prioritizePlans", true);
    }

    public interface PriorityFilter{
        boolean ShouldPreoritize(BuildPlan plan);
    }

    public static class LiquidsFilter implements PriorityFilter{
        public Seq<Block> pumps = new Seq<>(new Block[]{Blocks.mechanicalPump, Blocks.rotaryPump, Blocks.impulsePump, Blocks.waterExtractor});
        public Seq<Block> distributionBlocks = new Seq<>(new Block[]{Blocks.conduit, Blocks.pulseConduit, Blocks.platedConduit, Blocks.bridgeConduit});
        public Seq<Block> stewerBlocks = new Seq<>(new Block[]{Blocks.wave, Blocks.tsunami});
        protected boolean foundFire = false;

        @Override
        public boolean ShouldPreoritize(BuildPlan plan){
            if(plan.breaking) return false;
            if(!stewerBlocks.contains(plan.block)) return true;
            if(!IsFireInRange(new Vec2(plan.getX(), plan.getY()), GetMaxRange())) return false;

            PosBuildPlan posBuildPlan = new PosBuildPlan();
            posBuildPlan.plan = plan;
            return LeadsToStewer(posBuildPlan);
        }

        public boolean IsFireInRange(Vec2 pos, float range){
            foundFire = false;
            indexer.eachBlock(player.team(), pos.x, pos.y, range, ez -> true, b -> {
                if(Fires.has(b.tileX(), b.tileY())) foundFire = true;
            });
            return foundFire;
        }

        public float GetMaxRange(){
            float maxRange = 0f;
            for(Block block : stewerBlocks){
                if(!(block instanceof LiquidTurret turret)) continue;
                if(turret.range > maxRange) maxRange = turret.range;
            }
            return maxRange * 1.5f;
        }

        public boolean LeadsToStewer(PosBuildPlan buildPlan){
            if(buildPlan.IsNull()) return false;
            if(IsPump(buildPlan)){
                for(PosBuildPlan output : GetPumpOutputs(buildPlan)){
                    if(LeadsToStewer(output)) return true;
                }
                return false;
            }
            PosBuildPlan cur = buildPlan;
            while(IsDistribution(cur)){
                cur = GetNext(cur);
                if(cur == null || cur.IsNull()) return false;
            }
            return IsStewer(cur);
        }

        public boolean IsPump(PosBuildPlan buildPlan){
            if(buildPlan.plan != null && pumps.contains(buildPlan.plan.block)) return true;
            return buildPlan.build != null && pumps.contains(buildPlan.build.block);
        }

        public boolean IsDistribution(PosBuildPlan buildPlan){
            if(buildPlan.plan != null && distributionBlocks.contains(buildPlan.plan.block)) return true;
            return buildPlan.build != null && distributionBlocks.contains(buildPlan.build.block);
        }

        public boolean IsStewer(PosBuildPlan buildPlan){
            if(buildPlan.plan != null && stewerBlocks.contains(buildPlan.plan.block)) return true;
            return buildPlan.build != null && stewerBlocks.contains(buildPlan.build.block);
        }

        public PosBuildPlan GetNext(PosBuildPlan buildPlan){
            int x, y, trns, rot;
            if(buildPlan.plan != null){
                trns = buildPlan.plan.block.size / 2;
                rot = buildPlan.plan.rotation;
                x = buildPlan.plan.x;
                y = buildPlan.plan.y;
            }else if(buildPlan.build != null){
                trns = buildPlan.build.block.size / 2;
                rot = buildPlan.build.rotation;
                x = buildPlan.build.tileX();
                y = buildPlan.build.tileY();
            }else{
                return null;
            }
            int nextX = x + Geometry.d4(rot).x * trns;
            int nextY = y + Geometry.d4(rot).y * trns;
            return GetAt(nextX, nextY);
        }

        public Seq<PosBuildPlan> GetPumpOutputs(PosBuildPlan buildPlan){
            if(buildPlan.IsNull()) return new Seq<>();
            int trns = 0, _x = 0, _y = 0;
            if(buildPlan.plan != null){
                trns = buildPlan.plan.block.size / 2;
                _x = buildPlan.plan.x;
                _y = buildPlan.plan.y;
            }else if(buildPlan.build != null){
                trns = buildPlan.build.block.size / 2;
                _x = buildPlan.build.tileX();
                _y = buildPlan.build.tileY();
            }
            Seq<PosBuildPlan> out = new Seq<>();
            for(int x = _x - trns - 1; x <= _x + trns + 1; x++){
                for(int y = _y - trns - 1; y <= _y + trns + 1; y++){
                    if(x <= _x + trns && x >= _x - trns && y <= _y + trns && y >= _y - trns) continue;
                    PosBuildPlan cur = GetAt(x, y);
                    if(cur.IsNull() || !(IsDistribution(cur) || IsStewer(cur))) continue;
                    out.add(cur);
                }
            }
            return out;
        }

        public PosBuildPlan GetAt(int x, int y){
            PosBuildPlan out = new PosBuildPlan();
            out.build = world.build(x, y);
            for(BuildPlan plan : player.unit().plans){
                if(!plan.within(x, y, 0.1f)) continue;
                out.plan = plan;
                break;
            }
            return out;
        }

        public static class PosBuildPlan{
            public BuildPlan plan;
            public Building build;

            public boolean IsNull(){
                return plan == null && build == null;
            }
        }
    }

    public static class TurretsFilter implements PriorityFilter{
        public Seq<Block> priorityBlocks = new Seq<>(new Block[]{Blocks.scatter, Blocks.lancer, Blocks.arc, Blocks.swarmer, Blocks.salvo, Blocks.fuse, Blocks.cyclone});

        @Override
        public boolean ShouldPreoritize(BuildPlan plan){
            if(plan.breaking) return false;
            if(!priorityBlocks.contains(plan.block)) return false;

            boolean[] foundEnemy = {false};
            Units.nearbyEnemies(player.team(), plan.getX(), plan.getY(), GetMaxRange(), u -> foundEnemy[0] = true);
            return foundEnemy[0];
        }

        public float GetMaxRange(){
            float maxRange = 0f;
            for(Block block : priorityBlocks){
                if(!(block instanceof Turret turret)) continue;
                if(turret.range > maxRange) maxRange = turret.range;
            }
            return maxRange * 1.5f;
        }
    }
}
