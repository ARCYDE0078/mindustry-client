package sonkaextras.fd;

import arc.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Раскраска энергосетей ({@link PowerGrids}) на НАСТОЯЩЕМ движке (headless): какие сети отбираются, сортировка по
 * размеру, чужие сети, подпись. Заливка на миникарте и подписи рисуются только в игре.
 */
public class PowerGridsTest{
    Player oldPlayer;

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
        Tiles tiles = world.resize(60, 60);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
        Core.settings.remove(PowerGrids.key);
        PowerGrids.grids.clear();

        oldPlayer = player;
        Player p = Player.create();
        p.team(Team.sharded);
        p.unit(UnitTypes.alpha.create(Team.sharded));
        player = p;
    }

    @AfterEach
    void cleanup(){
        player = oldPlayer;
        Core.settings.remove(PowerGrids.key);
        PowerGrids.grids.clear();
    }

    void put(Block block, Team team, int x, int y){
        world.tile(x, y).setBlock(block, team, 0);
    }

    @Test
    void offByDefault(){
        assertFalse(PowerGrids.enabled(), "по умолчанию выключено: заливка меняет вид миникарты");
    }

    @Test
    void ownGridsAreSplitAndSortedBySize(){
        // сеть из трёх соседних батарей и отдельная пара батарей далеко (одинокий блок без соседей своей сети не заводит:
        // у движка граф одиночки не попадает в Groups.powerGraph, пока к нему что-то не подключили)
        put(Blocks.battery, Team.sharded, 10, 10);
        put(Blocks.battery, Team.sharded, 11, 10);
        put(Blocks.battery, Team.sharded, 12, 10);
        put(Blocks.battery, Team.sharded, 40, 40);
        put(Blocks.battery, Team.sharded, 41, 40);

        PowerGrids.rebuild();

        assertEquals(2, PowerGrids.grids.size, "две раздельные сети");
        assertEquals(3, PowerGrids.grids.get(0).buildings, "крупная сеть первой: её подпись важнее");
        assertEquals(2, PowerGrids.grids.get(1).buildings);
        assertEquals(3, PowerGrids.grids.get(0).rects.size / 3, "по одному квадрату на здание сети");
        assertEquals("?", PowerGrids.grids.get(0).text, "замеров баланса ещё нет");
    }

    @Test
    void foreignGridsAreIgnored(){
        put(Blocks.battery, Team.crux, 10, 10);
        put(Blocks.battery, Team.crux, 11, 10);

        PowerGrids.rebuild();

        assertEquals(0, PowerGrids.grids.size, "чужая команда не раскрашивается");
    }

    @Test
    void rebuildWithoutPlayerClearsEverything(){
        put(Blocks.battery, Team.sharded, 10, 10);
        put(Blocks.battery, Team.sharded, 11, 10);
        PowerGrids.rebuild();
        assertEquals(1, PowerGrids.grids.size);

        player = null;
        PowerGrids.rebuild();

        assertEquals(0, PowerGrids.grids.size);
    }

    @Test
    void sameGridKeepsItsColour(){
        put(Blocks.battery, Team.sharded, 10, 10);
        put(Blocks.battery, Team.sharded, 11, 10);
        PowerGrids.rebuild();
        arc.graphics.Color first = PowerGrids.grids.get(0).color.cpy();

        PowerGrids.rebuild();

        assertEquals(first, PowerGrids.grids.get(0).color, "цвет берётся по номеру сети - не мигает при пересборке");
    }
}
