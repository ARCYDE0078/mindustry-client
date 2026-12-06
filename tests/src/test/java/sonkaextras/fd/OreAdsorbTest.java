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
 * «Прилипание к руде» на НАСТОЯЩЕМ движке (headless): цель добычи переезжает только на более близкий тайл с ТЕМ ЖЕ предметом,
 * в пределах дальности добычи, и никогда не включает добычу сама. Тумблер и тик здесь не проверяются - шаг {@code step}.
 */
public class OreAdsorbTest{
    Unit unit;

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
        state.rules.unitCapVariable = false;
        state.rules.unitCap = 1000;
        Tiles tiles = world.resize(80, 80);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
        Core.settings.remove(OreAdsorb.key);

        unit = UnitTypes.alpha.create(Team.sharded);
        unit.set(30 * tilesize, 30 * tilesize);
        unit.add();
    }

    @AfterEach
    void cleanup(){
        Core.settings.remove(OreAdsorb.key);
    }

    void ore(int x, int y, mindustry.world.Block ore){
        world.tile(x, y).setOverlay(ore);
    }

    @Test
    void offByDefault(){
        assertFalse(OreAdsorb.enabled());
        Core.settings.put(OreAdsorb.key, true);
        assertTrue(OreAdsorb.enabled());
    }

    @Test
    void movesToTheNearestTileOfTheSameItem(){
        ore(36, 30, Blocks.oreCopper);
        ore(33, 30, Blocks.oreCopper);
        ore(31, 30, Blocks.oreCopper);
        unit.mineTile = world.tile(36, 30);

        assertTrue(OreAdsorb.step(unit));
        assertSame(world.tile(31, 30), unit.mineTile, "цель должна встать на ближайшую руду");

        //уже на ближайшей - больше не двигается
        assertFalse(OreAdsorb.step(unit));
        assertSame(world.tile(31, 30), unit.mineTile);
    }

    @Test
    void neverSwitchesToAnotherItem(){
        ore(36, 30, Blocks.oreCopper);
        ore(31, 30, Blocks.oreLead); //ближе, но свинец
        unit.mineTile = world.tile(36, 30);

        assertFalse(OreAdsorb.step(unit));
        assertSame(world.tile(36, 30), unit.mineTile);
    }

    @Test
    void doesNotStartMiningByItself(){
        ore(31, 30, Blocks.oreCopper);
        unit.mineTile = null;

        assertFalse(OreAdsorb.step(unit));
        assertNull(unit.mineTile);
    }

    @Test
    void ignoresTilesOutsideMiningRange(){
        ore(36, 30, Blocks.oreCopper);
        ore(30, 55, Blocks.oreCopper); //25 тайлов - далеко за дальностью добычи
        unit.mineTile = world.tile(36, 30);

        assertFalse(OreAdsorb.step(unit));
        assertSame(world.tile(36, 30), unit.mineTile);
    }

    @Test
    void ignoresTilesUnderBuildings(){
        ore(36, 30, Blocks.oreCopper);
        ore(31, 30, Blocks.oreCopper);
        world.tile(31, 30).setBlock(Blocks.copperWall, Team.sharded, 0); //под зданием руду не добыть
        unit.mineTile = world.tile(36, 30);

        assertFalse(OreAdsorb.step(unit));
        assertSame(world.tile(36, 30), unit.mineTile);
    }
}
