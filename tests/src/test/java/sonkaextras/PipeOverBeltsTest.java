package sonkaextras;

import arc.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.types.*;
import mindustry.client.utils.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Труба поверх конвейеров на настоящем движке (headless): вместо моста-трубы лента перелетает над трубой мостами предметов.
 * Порядок как в {@code InputHandler.updateLineDefault}: getReplacement на каждый план, потом handlePlacementLine.
 * Труба идёт слева направо по y = 30, ленты вертикальные (поворот 1 = вверх).
 */
public class PipeOverBeltsTest{
    static final int Y = 30, X1 = 24, X2 = 36, BX = 30;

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

    Seq<BuildPlan> dragPipe(int x1, int x2){
        Seq<BuildPlan> plans = new Seq<>();
        for(int x = x1; x <= x2; x++) plans.add(new BuildPlan(x, Y, 0, Blocks.conduit));
        plans.each(plan -> {
            Block replace = plan.block.getReplacement(plan, plans);
            if(replace.unlockedNow()) plan.block = replace;
        });
        Blocks.conduit.handlePlacementLine(plans);
        return plans;
    }

    Seq<BuildPlan> dragPipe(){
        return dragPipe(X1, X2);
    }

    void belt(int x, int y1, int y2, int rotation){
        for(int y = y1; y <= y2; y++) world.tile(x, y).setBlock(Blocks.conveyor, Team.sharded, rotation);
    }

    void queuedBelt(int x, int y1, int y2, int rotation){
        for(int y = y1; y <= y2; y++) player.unit().addBuild(new BuildPlan(x, y, rotation, Blocks.conveyor));
    }

    static BuildPlan at(Seq<BuildPlan> plans, int x, int y){
        return plans.find(p -> p.x == x && p.y == y);
    }

    static boolean hasBridgeConduit(Seq<BuildPlan> plans){
        return plans.contains(p -> p.block == Blocks.bridgeConduit);
    }

    static boolean hasItemBridge(Seq<BuildPlan> plans){
        return plans.contains(p -> p.block == Blocks.itemBridge);
    }

    @Test
    void noBeltsKeepsPlainPipe(){
        Seq<BuildPlan> plans = dragPipe();
        assertEquals(X2 - X1 + 1, plans.size);
        assertTrue(plans.allMatch(p -> p.block == Blocks.conduit));
    }

    @Test
    void builtBeltIsBridgedOverThePipe(){
        belt(BX, 25, 35, 1);
        Seq<BuildPlan> plans = dragPipe();

        BuildPlan in = at(plans, BX, Y - 1), out = at(plans, BX, Y + 1), mid = at(plans, BX, Y);
        assertNotNull(in);
        assertNotNull(out);
        assertEquals(Blocks.itemBridge, in.block);
        assertEquals(Blocks.itemBridge, out.block);
        assertEquals(new Point2(0, 2), in.config, "вход моста связан с выходом");
        assertNull(out.config);

        //клетка ленты: снос, труба придёт отложенным планом
        assertTrue(mid.breaking);
        assertEquals(Blocks.conveyor, mid.block);
        assertTrue(mid.config instanceof BuildPlan b && b.block == Blocks.conduit && b.x == BX && b.y == Y && b.rotation == 0);

        assertFalse(hasBridgeConduit(plans), "мостов-труб больше нет");
        assertEquals(X2 - X1 + 1 + 2, plans.size, "труба + 2 моста (клетка ленты занята сносом)");
        //остальная труба на месте
        for(int x = X1; x <= X2; x++){
            if(x == BX) continue;
            BuildPlan p = at(plans, x, Y);
            assertNotNull(p, "x=" + x);
            assertEquals(Blocks.conduit, p.block, "x=" + x);
        }
    }

    @Test
    void replacementKeepsLineOrder(){
        belt(BX, 25, 35, 1);
        Seq<BuildPlan> plans = dragPipe();
        int a = plans.indexOf(at(plans, BX - 1, Y), true);
        //сразу после трубы слева: вход моста, выход моста, снос; затем труба справа
        assertEquals(Blocks.itemBridge, plans.get(a + 1).block);
        assertEquals(Blocks.itemBridge, plans.get(a + 2).block);
        assertTrue(plans.get(a + 3).breaking);
        assertEquals(BX + 1, plans.get(a + 4).x);
        assertEquals(X1, plans.first().x);
        assertEquals(X2, plans.peek().x);
    }

    @Test
    void queuedBeltOnEmptyTilesGetsPipeDirectly(){
        queuedBelt(BX, 25, 35, 1);
        Seq<BuildPlan> plans = dragPipe();

        assertEquals(Blocks.itemBridge, at(plans, BX, Y - 1).block);
        assertEquals(Blocks.itemBridge, at(plans, BX, Y + 1).block);
        BuildPlan mid = at(plans, BX, Y);
        assertFalse(mid.breaking, "клетка пуста: сноса нет, план трубы заменит план ленты");
        assertEquals(Blocks.conduit, mid.block);
        assertFalse(hasBridgeConduit(plans));
        assertEquals(X2 - X1 + 1 + 2, plans.size);
    }

    @Test
    void queuedReplacementOverBuiltBeltIsBrokenFirst(){
        belt(BX, 25, 35, 1);
        //титановый конвейер в очереди поверх построенного обычного
        player.unit().addBuild(new BuildPlan(BX, Y, 1, Blocks.titaniumConveyor));
        Seq<BuildPlan> plans = dragPipe();
        BuildPlan mid = at(plans, BX, Y);
        assertTrue(mid.breaking, "на клетке стоит здание: сначала снос");
        assertFalse(hasBridgeConduit(plans));
    }

    @Test
    void beltAlongThePipeIsLeftToVanilla(){
        belt(BX - 2, Y, Y, 0);
        belt(BX - 1, Y, Y, 0);
        belt(BX, Y, Y, 0);
        Seq<BuildPlan> plans = dragPipe();
        assertFalse(hasItemBridge(plans));
        assertTrue(hasBridgeConduit(plans), "вдоль трубы - ванильный мост-труба");
    }

    @Test
    void beltStartingAtThePipeIsLeftToVanilla(){
        belt(BX, Y, 35, 1); //лента начинается на клетке трубы: входа нет
        Seq<BuildPlan> plans = dragPipe();
        assertFalse(hasItemBridge(plans));
        assertTrue(hasBridgeConduit(plans));
    }

    @Test
    void beltEndingAtThePipeIsLeftToVanilla(){
        belt(BX, 25, Y, 1); //лента кончается на клетке трубы: выхода нет
        Seq<BuildPlan> plans = dragPipe();
        assertFalse(hasItemBridge(plans));
        assertTrue(hasBridgeConduit(plans));
    }

    @Test
    void enemyBeltIsLeftToVanilla(){
        for(int y = 25; y <= 35; y++) world.tile(BX, y).setBlock(Blocks.conveyor, Team.crux, 1);
        Seq<BuildPlan> plans = dragPipe();
        assertFalse(hasItemBridge(plans));
    }

    @Test
    void settingOffIsVanilla(){
        Core.settings.put(LineCrossings.key, false);
        belt(BX, 25, 35, 1);
        Seq<BuildPlan> plans = dragPipe();
        assertFalse(hasItemBridge(plans));
        assertTrue(hasBridgeConduit(plans));
    }

    @Test
    void pipeStartingNextToTheBeltStillBridgesIt(){
        belt(BX, 25, 35, 1);
        Seq<BuildPlan> plans = dragPipe(BX - 1, X2); //труба начинается вплотную к ленте
        assertEquals(Blocks.itemBridge, at(plans, BX, Y - 1).block);
        assertTrue(at(plans, BX, Y).breaking);
        assertEquals(BX - 1, plans.first().x);
        assertEquals(Blocks.conduit, plans.first().block);
    }

    @Test
    void beltOnTheFirstOrLastPipeTileIsLeftToVanilla(){
        belt(X1, 25, 35, 1);
        assertFalse(hasItemBridge(dragPipe()));
        setup();
        belt(X2, 25, 35, 1);
        assertFalse(hasItemBridge(dragPipe()));
    }

    @Test
    void severalBeltsEachGetTheirOwnPair(){
        belt(BX - 3, 25, 35, 1);
        belt(BX, 25, 35, 3);
        belt(BX + 3, 25, 35, 1);
        Seq<BuildPlan> plans = dragPipe();
        assertEquals(6, plans.count(p -> p.block == Blocks.itemBridge));
        assertEquals(3, plans.count(p -> p.breaking));
        assertFalse(hasBridgeConduit(plans));
        //лента вниз: вход сверху, выход снизу
        BuildPlan in = at(plans, BX, Y + 1);
        assertEquals(new Point2(0, -2), in.config);
    }

    @Test
    void beltTurningRightAfterThePipeIsStillBridged(){
        belt(BX, 25, Y + 1, 1);
        world.tile(BX, Y + 1).setBlock(Blocks.conveyor, Team.sharded, 0); //поворот сразу за трубой
        world.tile(BX + 1, Y + 1).setBlock(Blocks.conveyor, Team.sharded, 0);
        Seq<BuildPlan> plans = dragPipe();
        assertEquals(Blocks.itemBridge, at(plans, BX, Y + 1).block, "выход моста может стоять на повороте ленты");
        assertFalse(hasBridgeConduit(plans));
    }

    @Test
    void beltFlowingTowardsItselfAfterThePipeIsLeftToVanilla(){
        belt(BX, 25, Y, 1);
        world.tile(BX, Y + 1).setBlock(Blocks.conveyor, Team.sharded, 3); //встречная лента: выход моста некуда
        Seq<BuildPlan> plans = dragPipe();
        assertFalse(hasItemBridge(plans));
    }

    @Test
    void notAConveyorAroundIsLeftToVanilla(){
        belt(BX, 25, 35, 1);
        world.tile(BX, Y + 1).setBlock(Blocks.sorter, Team.sharded, 0);
        Seq<BuildPlan> plans = dragPipe();
        assertFalse(hasItemBridge(plans));
    }

    @Test
    void crossingNextToAnObstacleFallsBackToVanillaAsAWhole(){
        belt(BX, 25, 35, 1);
        world.tile(BX + 1, Y).setBlock(Blocks.copperWall, Team.sharded, 0); //рядом стена: ваниль перелетает обе клетки одним мостом
        Seq<BuildPlan> plans = dragPipe();
        //ваниль перелетает ленту и стену одним мостом-трубой 29 -> 32: ленты не касаемся, мостов предметов нет
        assertFalse(hasItemBridge(plans));
        assertEquals(Blocks.bridgeConduit, at(plans, BX - 1, Y).block);
        assertEquals(new Point2(3, 0), at(plans, BX - 1, Y).config);
        assertEquals(Blocks.bridgeConduit, at(plans, BX + 2, Y).block);
        assertNull(at(plans, BX, Y), "под мостом клеток нет");
        assertNull(at(plans, BX + 1, Y));
    }

    @Test
    void crossingThatWouldBecomeABridgeEndFallsBackToVanillaRecount(){
        belt(BX, 25, 35, 1);
        //две стены сразу за лентой: с «свободной» клеткой ленты ванильный расчёт начал бы мост-трубу ПРЯМО на ленте (дешевле на 2) -
        //такой конец на ленте не построить, поэтому всё считается заново без подмены: мост начинается перед лентой
        world.tile(BX + 1, Y).setBlock(Blocks.copperWall, Team.sharded, 0);
        world.tile(BX + 2, Y).setBlock(Blocks.copperWall, Team.sharded, 0);
        Seq<BuildPlan> plans = dragPipe();
        assertFalse(hasItemBridge(plans));
        assertFalse(plans.contains(p -> p.breaking), "ничего не сносим");
        assertEquals(Blocks.bridgeConduit, at(plans, BX - 1, Y).block);
        assertEquals(new Point2(4, 0), at(plans, BX - 1, Y).config);
        assertEquals(Blocks.bridgeConduit, at(plans, BX + 3, Y).block);
        for(int x = BX; x <= BX + 2; x++) assertNull(at(plans, x, Y), "под мостом клеток нет: x=" + x);
        assertEquals(X1, plans.first().x);
        assertEquals(X2, plans.peek().x);
    }

    @Test
    void generatedBridgesAreMarkedAndBrokenBeltCarriesThePipe(){
        belt(BX, 25, 35, 1);
        Seq<BuildPlan> plans = dragPipe();
        BuildPlan in = at(plans, BX, Y - 1), out = at(plans, BX, Y + 1), mid = at(plans, BX, Y);

        assertFalse(PlastaniumCrossings.flushed(in), "новый мост ставится как обычный план");
        assertFalse(PlastaniumCrossings.flushed(out));
        assertFalse(PlastaniumCrossings.flushed(mid), "снос тоже идёт в очередь, труба отложена в config");
        assertTrue(PlastaniumCrossings.skipAutoLink(world.tile(BX, Y - 1)), "мост не линкуется к последнему мосту");
        assertTrue(PlastaniumCrossings.skipAutoLink(world.tile(BX, Y + 1)));
        assertFalse(PlastaniumCrossings.skipAutoLink(world.tile(BX, Y - 1)), "признак одноразовый");
    }

    @Test
    void junctionOverExistingPipeStaysVanilla(){
        //труба поверх трубы: жидкостный перекрёсток, как в ванили, ленты тут нет
        for(int y = 25; y <= 35; y++) world.tile(BX, y).setBlock(Blocks.conduit, Team.sharded, 1);
        Seq<BuildPlan> plans = dragPipe();
        assertFalse(hasItemBridge(plans));
        assertEquals(Blocks.liquidJunction, at(plans, BX, Y).block);
    }
}
