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
 * Трассировка лент под курсором ({@link TransportScan}) на НАСТОЯЩИХ блоках движка (headless): обход графа в обе
 * стороны, виды стрелок (предмет/жидкость, вход/выход), границы. Рисование и наведение мышью не проверяются - только
 * то, из чего они собраны.
 */
public class TransportScanTest{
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
        Core.settings.remove(TransportScan.key);
    }

    @AfterEach
    void cleanup(){
        Core.settings.remove(TransportScan.key);
    }

    Building put(Block block, int x, int y, int rotation){
        world.tile(x, y).setBlock(block, Team.sharded, rotation);
        return world.tile(x, y).build;
    }

    /** Сколько стрелок данного вида собрал последний обход. */
    int count(int kind){
        int n = 0;
        for(int i = 0; i < TransportScan.kinds.size; i++){
            if(TransportScan.kinds.items[i] == kind) n++;
        }
        return n;
    }

    @Test
    void offByDefault(){
        assertFalse(TransportScan.enabled(), "по умолчанию выключено, как у fk4b");
        assertDoesNotThrow(TransportScan::draw, "без интерфейса и при выключенном тумблере рисование - пустой вызов");
    }

    @Test
    void beltShowsOneArrowForwardAndOneBack(){
        put(Blocks.conveyor, 10, 10, 0);
        Building mid = put(Blocks.conveyor, 11, 10, 0);
        put(Blocks.conveyor, 12, 10, 0);

        TransportScan.trace(mid);

        assertEquals(1, count(TransportScan.itemOut), "вперёд: на соседнюю ленту, дальше пусто");
        assertEquals(1, count(TransportScan.itemIn), "назад: питает сосед сзади");
        assertEquals(2, TransportScan.kinds.size);
        // стрелка «вперёд» идёт из центра средней ленты в центр следующей
        int out = TransportScan.kinds.indexOf(TransportScan.itemOut) * 4;
        assertEquals(mid.x, TransportScan.arrows.items[out], 0.01f);
        assertEquals(mid.x + tilesize, TransportScan.arrows.items[out + 2], 0.01f);
    }

    @Test
    void beltFacingAwayIsNotAnInput(){
        // лента слева смотрит ВНИЗ - в среднюю не подаёт, значит и стрелки «в» нет
        put(Blocks.conveyor, 10, 10, 3);
        Building mid = put(Blocks.conveyor, 11, 10, 0);

        TransportScan.trace(mid);

        assertEquals(0, count(TransportScan.itemIn));
    }

    @Test
    void conduitArrowsAreLiquid(){
        put(Blocks.conduit, 10, 10, 0);
        Building mid = put(Blocks.conduit, 11, 10, 0);
        put(Blocks.conduit, 12, 10, 0);

        TransportScan.trace(mid);

        assertEquals(1, count(TransportScan.liquidOut));
        assertEquals(1, count(TransportScan.liquidIn));
        assertEquals(0, count(TransportScan.itemOut) + count(TransportScan.itemIn), "жидкость не рисуется как предметы");
    }

    @Test
    void routerSpreadsToEveryNeighbourButTheOneItCameFrom(){
        Building router = put(Blocks.router, 20, 20, 0);
        put(Blocks.conveyor, 21, 20, 0);
        put(Blocks.conveyor, 20, 21, 1);
        put(Blocks.conveyor, 19, 20, 2);

        TransportScan.trace(router);

        assertEquals(3, count(TransportScan.itemOut), "роутер отдаёт на все три соседние ленты");
    }

    @Test
    void loopOfBeltsTerminates(){
        // кольцо 2x2 лент по кругу: обход не должен зациклиться
        put(Blocks.conveyor, 30, 30, 0);
        put(Blocks.conveyor, 31, 30, 1);
        put(Blocks.conveyor, 31, 31, 2);
        Building last = put(Blocks.conveyor, 30, 31, 3);

        assertDoesNotThrow(() -> TransportScan.trace(last));
        assertTrue(TransportScan.kinds.size <= 16, "стрелок конечное число: " + TransportScan.kinds.size);
    }

    @Test
    void onlyTransportBlocksAreTraced(){
        assertTrue(TransportScan.isTransport(Blocks.conveyor));
        assertTrue(TransportScan.isTransport(Blocks.router));
        assertTrue(TransportScan.isTransport(Blocks.conduit));
        assertTrue(TransportScan.isTransport(Blocks.mechanicalDrill));
        assertFalse(TransportScan.isTransport(Blocks.duo));
        assertFalse(TransportScan.isTransport(Blocks.battery));
    }
}
