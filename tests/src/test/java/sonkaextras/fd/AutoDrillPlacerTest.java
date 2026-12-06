package sonkaextras.fd;

import arc.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Раскладка автобуров на НАСТОЯЩЕМ движке (headless): жила под курсором, ряды конвейеров и буры по обе стороны, шахматка на
 * мостах и маршрут до точки вывода. Панель, оверлей и клики здесь не проверяются - только расчёт, из которого собран режим.
 */
public class AutoDrillPlacerTest{
    static final int ox = 20, oy = 20, size = 12; //жила меди: клетки 20..31 x 20..31
    static final String[] keys = {"pattern", "bridge", "cap", "cappct", "route", "minore", "compact", "transport-bridge"};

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
        state.rules.fog = false;
        Tiles tiles = world.resize(80, 80);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
        //в headless игрока нет; режиму нужны его команда и юнит (planов в очереди у пустого юнита нет)
        Player p = Player.create();
        p.team(Team.sharded);
        player = p;
        for(int x = ox; x < ox + size; x++){
            for(int y = oy; y < oy + size; y++) world.tile(x, y).setOverlay(Blocks.oreCopper);
        }
        for(String k : keys) Core.settings.remove("sonka-autodrill-" + k);
    }

    @AfterEach
    void cleanup(){
        player = null;
        for(String k : keys) Core.settings.remove("sonka-autodrill-" + k);
    }

    Tile click(){
        return world.tile(ox + size / 2, oy + size / 2);
    }

    static int oreUnder(BuildPlan plan){
        int n = 0;
        for(Tile t : plan.tile().getLinkedTilesAs(plan.block, new Seq<>())){
            if(t.drop() == Items.copper) n++;
        }
        return n;
    }

    /** Ни одна клетка не занята двумя планами сразу. */
    static void assertNoOverlap(Seq<BuildPlan> plans){
        IntSet seen = new IntSet();
        for(BuildPlan plan : plans){
            for(Tile t : plan.tile().getLinkedTilesAs(plan.block, new Seq<>())){
                assertTrue(seen.add(t.pos()), "клетка " + t.x + "," + t.y + " занята дважды");
            }
        }
    }

    @Test
    void veinIsFilledFromTheClickedTile(){
        AutoDrillPlacer.layoutFor(click(), (Drill)Blocks.mechanicalDrill, (Conveyor)Blocks.conveyor, null, null);
        assertEquals(size * size, AutoDrillPlacer.veinSize());

        //под курсором нет руды - жилы нет
        assertNull(AutoDrillPlacer.layoutFor(world.tile(5, 5), (Drill)Blocks.mechanicalDrill, (Conveyor)Blocks.conveyor, null, null));
        assertEquals(0, AutoDrillPlacer.veinSize());
    }

    @Test
    void rowsLayoutPutsDrillsOnOreAndNeverOverlaps(){
        var l = AutoDrillPlacer.layoutFor(click(), (Drill)Blocks.mechanicalDrill, (Conveyor)Blocks.conveyor, null, null);

        assertNotNull(l);
        assertTrue(l.drills >= 8, "на жиле 12x12 должно встать много буров, а встало " + l.drills);
        assertTrue(l.conveyors > 0);
        assertTrue(l.rate > 0f);
        assertNoOverlap(l.plans);
        assertFalse(l.chess);

        int drills = 0;
        for(BuildPlan plan : l.plans){
            if(plan.block instanceof Drill){
                drills++;
                //минимум руды по умолчанию 50% площади бура 2x2 -> хотя бы 2 клетки
                assertTrue(oreUnder(plan) >= 2, "бур на " + plan.x + "," + plan.y + " почти без руды");
            }
        }
        assertEquals(l.drills, drills);
    }

    @Test
    void capKeepsOutputWithinOneConveyor(){
        var conveyor = (Conveyor)Blocks.conveyor;
        var l = AutoDrillPlacer.layoutFor(click(), (Drill)Blocks.mechanicalDrill, conveyor, null, null);

        assertNotNull(l);
        assertTrue(l.rate <= conveyor.displayedSpeed + 0.001f, "выход " + l.rate + " больше конвейера " + conveyor.displayedSpeed);
        assertTrue(l.rawRate >= l.rate - 0.001f);

        //без ограничения буров столько, сколько влезает по руде
        Core.settings.put("sonka-autodrill-cap", false);
        var free = AutoDrillPlacer.layoutFor(click(), (Drill)Blocks.mechanicalDrill, conveyor, null, null);
        assertNotNull(free);
        assertTrue(free.drills >= l.drills);
    }

    @Test
    void chessLayoutUsesBridges(){
        Core.settings.put("sonka-autodrill-pattern", 1);
        var l = AutoDrillPlacer.layoutFor(click(), (Drill)Blocks.mechanicalDrill, (Conveyor)Blocks.conveyor, (BufferedItemBridge)Blocks.itemBridge, null);

        assertNotNull(l);
        assertTrue(l.chess);
        assertTrue(l.plans.contains(p -> p.block == Blocks.itemBridge), "в шахматке коллектор - мосты");
        assertNoOverlap(l.plans);
    }

    @Test
    void routeReachesTheTarget(){
        Tile target = world.tile(26, 45); //пустая клетка севернее жилы
        var l = AutoDrillPlacer.layoutFor(click(), (Drill)Blocks.mechanicalDrill, (Conveyor)Blocks.conveyor, null, target);

        assertNotNull(l);
        assertTrue(l.route > 0, "маршрут до точки вывода не построен (route=" + l.route + ")");
        assertNoOverlap(l.plans);
        //маршрут заканчивается рядом с целью
        boolean near = l.plans.contains(p -> Math.abs(p.x - target.x) + Math.abs(p.y - target.y) <= 1);
        assertTrue(near, "ни один план не подходит к цели вплотную");
    }

    @Test
    void routeIsOptionalAndSkippedWhenDisabled(){
        Core.settings.put("sonka-autodrill-route", false);
        Tile target = world.tile(26, 45);
        var l = AutoDrillPlacer.layoutFor(click(), (Drill)Blocks.mechanicalDrill, (Conveyor)Blocks.conveyor, null, target);

        assertNotNull(l);
        assertEquals(-1, l.route);
    }
}
