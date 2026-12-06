package sonkaextras;

import arc.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.distribution.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Протяжка конвейера через чужие линии на настоящем движке (headless): тот же порядок, что в
 * {@code InputHandler.updateLineDefault} - getReplacement на каждый план, потом handlePlacementLine.
 * Буквы: C - конвейер, J - перекрёсток, I - инверт. сортировщик, S - сортировщик, B - мост, '.' - клетки без плана (линия через них не кладёт блок).
 */
public class LineCrossingsTest{
    static final int Y = 30, X1 = 20, X2 = 30, MID = 25;

    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
    }

    @BeforeEach
    void setup(){
        Time.setDeltaProvider(() -> 1f);
        logic.reset();
        state.set(State.playing);
        state.rules.limitMapArea = false;
        Tiles tiles = world.resize(60, 60);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
        Player p = Player.create();
        p.team(Team.sharded);
        Unit u = UnitTypes.alpha.create(Team.sharded);
        p.unit(u);
        u.controller(new GroundAI()); //не «локальный» игрок: addBuild не лезет в control.input
        player = p;
        Core.settings.put(LineCrossings.key, true);
    }

    /** Горизонтальная линия конвейера слева направо, как её собирает updateLineDefault. */
    Seq<BuildPlan> dragConveyor(Block block, int x1, int x2){
        Seq<BuildPlan> plans = new Seq<>();
        for(int x = x1; x <= x2; x++) plans.add(new BuildPlan(x, Y, 0, block));
        plans.each(plan -> {
            Block replace = plan.block.getReplacement(plan, plans);
            if(replace.unlockedNow()) plan.block = replace;
        });
        block.handlePlacementLine(plans);
        return plans;
    }

    /** Строка по клеткам x1..x2: блок плана или '.'. */
    static String row(Seq<BuildPlan> plans, int x1, int x2){
        StringBuilder sb = new StringBuilder();
        for(int x = x1; x <= x2; x++){
            char c = '.';
            for(BuildPlan p : plans){
                if(p.x != x || p.y != Y) continue;
                Block b = p.block;
                c = b instanceof Sorter s ? (s.invert ? 'I' : 'S') : b instanceof Junction ? 'J' : b instanceof ItemBridge ? 'B' : b instanceof Conveyor ? 'C' : '?';
            }
            sb.append(c);
        }
        return sb.toString();
    }

    void build(Block block, int rotation){
        world.tile(MID, Y).setBlock(block, Team.sharded, rotation);
    }

    @Test
    void conveyorCrossingBuiltJunctionKeepsIt(){
        build(Blocks.junction, 0);
        assertEquals("CCCCC.CCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2));
    }

    @Test
    void conveyorCrossingBuiltInvertedSorterKeepsIt(){
        build(Blocks.invertedSorter, 0);
        assertEquals("CCCCC.CCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2));
    }

    @Test
    void titaniumLineKeepsJunctionToo(){
        build(Blocks.junction, 0);
        assertEquals("CCCCC.CCCCC", row(dragConveyor(Blocks.titaniumConveyor, X1, X2), X1, X2));
    }

    @Test
    void plainSorterIsStillReplaced(){
        build(Blocks.sorter, 0);
        assertEquals("CCCCCCCCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2));
    }

    @Test
    void lineEndingOnJunctionReplacesIt(){
        build(Blocks.junction, 0);
        assertEquals("CCCCCC", row(dragConveyor(Blocks.conveyor, X1, MID), X1, MID));
        assertEquals("CCCCCC", row(dragConveyor(Blocks.conveyor, MID, MID + 5), MID, MID + 5));
    }

    @Test
    void builtCrossingConveyorBecomesJunctionAsBefore(){
        build(Blocks.conveyor, 1);
        assertEquals("CCCCCJCCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2));
    }

    @Test
    void queuedCrossingConveyorBecomesJunction(){
        player.unit().addBuild(new BuildPlan(MID, Y, 1, Blocks.conveyor));
        assertEquals("CCCCCJCCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2));
        player.unit().addBuild(new BuildPlan(MID, Y, 3, Blocks.conveyor)); //вниз - тоже поперёк
        assertEquals("CCCCCJCCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2));
    }

    @Test
    void queuedParallelConveyorIsJustReplaced(){
        player.unit().addBuild(new BuildPlan(MID, Y, 0, Blocks.conveyor));
        assertEquals("CCCCCCCCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2));
        setup();
        player.unit().addBuild(new BuildPlan(MID, Y, 2, Blocks.conveyor));
        assertEquals("CCCCCCCCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2));
    }

    @Test
    void queuedJunctionAndInvertedSorterStay(){
        player.unit().addBuild(new BuildPlan(MID, Y, 0, Blocks.junction));
        assertEquals("CCCCC.CCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2));
        setup();
        player.unit().addBuild(new BuildPlan(MID, Y, 0, Blocks.invertedSorter));
        assertEquals("CCCCC.CCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2));
        setup();
        player.unit().addBuild(new BuildPlan(MID, Y, 0, Blocks.sorter));
        assertEquals("CCCCCCCCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2), "обычный сортировщик в плане заменяется");
    }

    @Test
    void blockUnderConstructionIsLeftToVanilla(){
        //поверх стройки другой блок поставить нельзя (validPlace/BuilderComp такой план отклоняют), так что подставлять перекрёсток нельзя -
        //линия ведёт себя как в ванили (тот же тип доделывается, остальное обходится), но перекрёстка на стройке нет
        Tile tile = world.tile(MID, Y);
        tile.setBlock(ConstructBlock.get(1), Team.sharded, 1);
        ((ConstructBuild)tile.build).setConstruct(Blocks.air, Blocks.conveyor);
        String s = row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2);
        assertFalse(s.contains("J"), s);
        //то же, если план этой постройки ещё лежит в очереди (его строят прямо сейчас)
        player.unit().addBuild(new BuildPlan(MID, Y, 1, Blocks.conveyor));
        s = row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2);
        assertFalse(s.contains("J"), s);
    }

    @Test
    void breakingPlanMeansEmptyTile(){
        build(Blocks.conveyor, 1);
        BuildPlan breaking = new BuildPlan(MID, Y);
        player.unit().addBuild(breaking);
        assertTrue(breaking.breaking);
        //конвейер на сносе: уже не поперечный конвейер, а пустая клетка - обычный конвейер
        assertEquals("CCCCCCCCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2));
    }

    @Test
    void enemyConveyorIsNotJunctioned(){
        world.tile(MID, Y).setBlock(Blocks.conveyor, Team.crux, 1);
        //ваниль: чужой конвейер перекрёстком не заменяется (его нельзя строить поверх)
        assertEquals("CCCCCCCCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2));
    }

    @Test
    void settingOffGivesVanilla(){
        Core.settings.put(LineCrossings.key, false);
        build(Blocks.junction, 0);
        assertEquals("CCCCCCCCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2), "ваниль: перекрёсток заменяется конвейером");
        setup();
        Core.settings.put(LineCrossings.key, false);
        player.unit().addBuild(new BuildPlan(MID, Y, 1, Blocks.conveyor));
        assertEquals("CCCCCCCCCCC", row(dragConveyor(Blocks.conveyor, X1, X2), X1, X2), "ваниль: конвейер из плана не считается");
        Core.settings.put(LineCrossings.key, true);
    }

    @Test
    void turnOnAJunctionIsNotSkipped(){
        build(Blocks.junction, 0);
        //линия поворачивает на перекрёстке: он повернуть не может, значит клетка остаётся планом
        Seq<BuildPlan> plans = new Seq<>();
        plans.add(new BuildPlan(MID - 1, Y, 0, Blocks.conveyor));
        plans.add(new BuildPlan(MID, Y, 1, Blocks.conveyor));
        plans.add(new BuildPlan(MID, Y + 1, 1, Blocks.conveyor));
        LineCrossings.keepCrossings(plans);
        assertEquals(3, plans.size);
    }

    @Test
    void severalCrossingsInOneLine(){
        world.tile(MID - 2, Y).setBlock(Blocks.junction, Team.sharded, 0);
        world.tile(MID + 2, Y).setBlock(Blocks.invertedSorter, Team.sharded, 0);
        world.tile(MID, Y).setBlock(Blocks.conveyor, Team.sharded, 1);
        assertEquals("C.CJC.C", row(dragConveyor(Blocks.conveyor, X1 + 2, X2 - 2), X1 + 2, X2 - 2));
    }

    // ---------------------------------------------------------------- линия мостов поперёк лент

    /** Узлы линии моста из (x1, Y) в (x2, Y) после changePlacementPath (без Shift). Возвращает их X. */
    int[] bridgeNodesX(Block bridge, int x1, int x2){
        Seq<Point2> points = new Seq<>();
        for(int x = x1; x <= x2; x++) points.add(new Point2(x, Y));
        bridge.changePlacementPath(points, 0);
        int[] xs = new int[points.size];
        for(int i = 0; i < xs.length; i++) xs[i] = points.get(i).x;
        return xs;
    }

    /** Все соседние узлы в пределах дальности моста. */
    static void assertChained(int[] xs, int range){
        for(int i = 1; i < xs.length; i++) assertTrue(xs[i] - xs[i - 1] <= range, "разрыв цепочки: " + java.util.Arrays.toString(xs));
    }

    static boolean contains(int[] xs, int x){
        for(int v : xs) if(v == x) return true;
        return false;
    }

    @Test
    void bridgeLineWithoutBeltsIsVanilla(){
        int[] xs = bridgeNodesX(Blocks.itemBridge, 10, 30);
        assertArrayEquals(new int[]{10, 14, 18, 22, 26, 30}, xs);
    }

    @Test
    void bridgeNodesSkipPerpendicularBuiltBelts(){
        //вертикальная лента (поворот вверх) на x=14 - ровно там, где ванильный узел сел бы на неё
        world.tile(14, Y).setBlock(Blocks.conveyor, Team.sharded, 1);
        int[] xs = bridgeNodesX(Blocks.itemBridge, 10, 30);
        assertFalse(contains(xs, 14), java.util.Arrays.toString(xs));
        assertEquals(10, xs[0]);
        assertEquals(30, xs[xs.length - 1]);
        assertChained(xs, 4);
    }

    @Test
    void bridgeNodesSkipQueuedBelts(){
        player.unit().addBuild(new BuildPlan(14, Y, 3, Blocks.conveyor)); //вниз: тоже поперёк
        player.unit().addBuild(new BuildPlan(18, Y, 1, Blocks.titaniumConveyor));
        int[] xs = bridgeNodesX(Blocks.itemBridge, 10, 30);
        assertFalse(contains(xs, 14), java.util.Arrays.toString(xs));
        assertFalse(contains(xs, 18), java.util.Arrays.toString(xs));
        assertChained(xs, 4);
    }

    @Test
    void bridgeNodesAvoidJunctionsAndSorters(){
        world.tile(14, Y).setBlock(Blocks.junction, Team.sharded, 0);
        world.tile(18, Y).setBlock(Blocks.invertedSorter, Team.sharded, 0);
        player.unit().addBuild(new BuildPlan(22, Y, 0, Blocks.overflowGate));
        int[] xs = bridgeNodesX(Blocks.itemBridge, 10, 30);
        for(int x : new int[]{14, 18, 22}) assertFalse(contains(xs, x), x + " " + java.util.Arrays.toString(xs));
        assertChained(xs, 4);
    }

    @Test
    void bridgeNodesMayLandOnParallelBelts(){
        //ленты вдоль линии моста (поворот 0/2): мост заменяет их, как раньше
        world.tile(14, Y).setBlock(Blocks.conveyor, Team.sharded, 0);
        world.tile(18, Y).setBlock(Blocks.conveyor, Team.sharded, 2);
        assertArrayEquals(new int[]{10, 14, 18, 22, 26, 30}, bridgeNodesX(Blocks.itemBridge, 10, 30));
    }

    @Test
    void bridgeEndsStayWhereThePlayerPutThem(){
        world.tile(10, Y).setBlock(Blocks.conveyor, Team.sharded, 1);
        world.tile(30, Y).setBlock(Blocks.conveyor, Team.sharded, 1);
        int[] xs = bridgeNodesX(Blocks.itemBridge, 10, 30);
        assertEquals(10, xs[0]);
        assertEquals(30, xs[xs.length - 1]);
    }

    @Test
    void wideBeltBandFallsBackToVanilla(){
        //4 ленты подряд поперёк: перелететь нечем (дальность 4), цепочка не должна порваться - как в ванили
        for(int x = 13; x <= 16; x++) world.tile(x, Y).setBlock(Blocks.conveyor, Team.sharded, 1);
        int[] xs = bridgeNodesX(Blocks.itemBridge, 10, 22);
        assertChained(xs, 4);
        //а полоса из 3 лент перелетается без посадки на них
        setup();
        for(int x = 13; x <= 15; x++) world.tile(x, Y).setBlock(Blocks.conveyor, Team.sharded, 1);
        xs = bridgeNodesX(Blocks.itemBridge, 10, 22);
        for(int x = 13; x <= 15; x++) assertFalse(contains(xs, x), x + " " + java.util.Arrays.toString(xs));
        assertChained(xs, 4);
    }

    @Test
    void bridgeSettingOffIsVanilla(){
        Core.settings.put(LineCrossings.key, false);
        world.tile(14, Y).setBlock(Blocks.conveyor, Team.sharded, 1);
        assertArrayEquals(new int[]{10, 14, 18, 22, 26, 30}, bridgeNodesX(Blocks.itemBridge, 10, 30));
        Core.settings.put(LineCrossings.key, true);
    }

    @Test
    void verticalBridgeLineUsesTheSameRule(){
        //линия вверх по x=30, ленты поперёк - горизонтальные (поворот 0/2)
        world.tile(30, 14).setBlock(Blocks.conveyor, Team.sharded, 0);
        world.tile(30, 18).setBlock(Blocks.conveyor, Team.sharded, 1); //вдоль линии: можно садиться
        Seq<Point2> points = new Seq<>();
        for(int y = 10; y <= 30; y++) points.add(new Point2(30, y));
        Blocks.itemBridge.changePlacementPath(points, 1);
        int[] ys = new int[points.size];
        for(int i = 0; i < ys.length; i++) ys[i] = points.get(i).y;
        assertFalse(contains(ys, 14), java.util.Arrays.toString(ys));
        assertChained(ys, 4);
    }

    @Test
    void phaseConveyorRangeIsRespected(){
        world.tile(17, Y).setBlock(Blocks.conveyor, Team.sharded, 1);
        int[] xs = bridgeNodesX(Blocks.phaseConveyor, 10, 40);
        assertFalse(contains(xs, 17), java.util.Arrays.toString(xs));
        assertChained(xs, 12);
    }
}
