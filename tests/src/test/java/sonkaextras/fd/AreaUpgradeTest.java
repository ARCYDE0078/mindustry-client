package sonkaextras.fd;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Улучшение блоков в области на НАСТОЯЩЕМ движке (headless): что попадает в рамку, чем игра разрешает заменить блок,
 * какой уровень берётся по умолчанию, и что в очередь юнита встают именно планы замены. Диалог и ввод здесь не
 * проверяются - только логика, из которой они собраны.
 */
public class AreaUpgradeTest{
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
        Tiles tiles = world.resize(60, 60);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
    }

    void place(Block block, int x, int y, Team team){
        world.tile(x, y).setBlock(block, team, 0);
    }

    /** Рамка в мировых координатах, покрывающая клетки x0..x1, y0..y1 включительно. */
    Rect frame(int x0, int y0, int x1, int y1){
        return new Rect().set(x0 * tilesize, y0 * tilesize, (x1 - x0) * tilesize, (y1 - y0) * tilesize);
    }

    @Test
    void frameTakesOnlyOwnBuildingsInside(){
        place(Blocks.conveyor, 10, 10, Team.sharded);
        place(Blocks.conveyor, 11, 10, Team.sharded);
        place(Blocks.copperWall, 12, 10, Team.sharded);
        place(Blocks.conveyor, 13, 10, Team.crux);   //чужой - не берём
        place(Blocks.conveyor, 30, 30, Team.sharded); //вне рамки

        Seq<Building> found = AreaUpgrade.buildingsIn(frame(9, 9, 14, 11), Team.sharded, new Seq<>());

        assertEquals(3, found.size);
        assertTrue(found.allMatch(b -> b.team == Team.sharded));
    }

    @Test
    void bigBlockIsCountedOnce(){
        place(Blocks.copperWallLarge, 20, 20, Team.sharded); //2x2: четыре клетки, одно здание

        Seq<Building> found = AreaUpgrade.buildingsIn(frame(18, 18, 23, 23), Team.sharded, new Seq<>());

        assertEquals(1, found.size);
    }

    @Test
    void candidatesAreSameSizeReplacements(){
        Seq<Block> forConveyor = AreaUpgrade.candidates(Blocks.conveyor);
        assertTrue(forConveyor.contains(Blocks.titaniumConveyor));
        assertFalse(forConveyor.contains(Blocks.conveyor), "сам блок не кандидат");
        assertFalse(forConveyor.contains(Blocks.copperWall), "чужая группа замены");

        Seq<Block> forLargeWall = AreaUpgrade.candidates(Blocks.copperWallLarge);
        assertTrue(forLargeWall.contains(Blocks.titaniumWallLarge));
        assertFalse(forLargeWall.contains(Blocks.titaniumWall), "другой размер");
    }

    @Test
    void defaultTargetFollowsPresetChain(){
        Seq<Block> all = AreaUpgrade.candidates(Blocks.copperWall);
        assertSame(Blocks.titaniumWall, AreaUpgrade.defaultTarget(Blocks.copperWall, all));

        //титановой стены в списке нет (закрыта правилами) - берётся следующая в цепочке
        Seq<Block> noTitanium = Seq.with(Blocks.thoriumWall, Blocks.surgeWall);
        assertSame(Blocks.thoriumWall, AreaUpgrade.defaultTarget(Blocks.copperWall, noTitanium));

        assertNull(AreaUpgrade.defaultTarget(Blocks.copperWall, Seq.with(Blocks.door)), "ни одного уровня цепочки");
        assertNull(AreaUpgrade.defaultTarget(Blocks.router, AreaUpgrade.candidates(Blocks.router)), "для роутера пресета нет");
    }

    @Test
    void queuePutsReplacePlansForEveryMatchingBuilding(){
        place(Blocks.copperWall, 10, 10, Team.sharded);
        place(Blocks.copperWall, 11, 10, Team.sharded);
        place(Blocks.conveyor, 12, 10, Team.sharded);
        Seq<Building> found = AreaUpgrade.buildingsIn(frame(9, 9, 13, 11), Team.sharded, new Seq<>());

        ObjectMap<Block, Seq<Building>> byType = new ObjectMap<>();
        for(Building b : found) byType.get(b.block, Seq::new).add(b);
        ObjectMap<Block, Block> chosen = new ObjectMap<>();
        chosen.put(Blocks.copperWall, Blocks.titaniumWall); //конвейер не выбран - остаётся как есть

        Unit unit = UnitTypes.alpha.create(Team.sharded);
        unit.add();
        int queued = AreaUpgrade.queue(unit, Team.sharded, byType, chosen);

        assertEquals(2, queued);
        assertEquals(2, unit.plans.size);
        for(BuildPlan plan : unit.plans){
            assertSame(Blocks.titaniumWall, plan.block);
            assertEquals(10, plan.y);
            assertTrue(plan.x == 10 || plan.x == 11);
        }
    }

    @Test
    void queueSkipsBuildingsThatChangedMeanwhile(){
        place(Blocks.copperWall, 10, 10, Team.sharded);
        Seq<Building> found = AreaUpgrade.buildingsIn(frame(9, 9, 11, 11), Team.sharded, new Seq<>());
        ObjectMap<Block, Seq<Building>> byType = new ObjectMap<>();
        byType.put(Blocks.copperWall, found);
        ObjectMap<Block, Block> chosen = new ObjectMap<>();
        chosen.put(Blocks.copperWall, Blocks.titaniumWall);

        //между выделением и подтверждением на этом месте построили другое
        place(Blocks.conveyor, 10, 10, Team.sharded);

        Unit unit = UnitTypes.alpha.create(Team.sharded);
        unit.add();
        assertEquals(0, AreaUpgrade.queue(unit, Team.sharded, byType, chosen));
        assertEquals(0, unit.plans.size);
    }

    @Test
    void totalCostMultipliesByCountAndRules(){
        place(Blocks.copperWall, 10, 10, Team.sharded);
        place(Blocks.copperWall, 11, 10, Team.sharded);
        place(Blocks.copperWall, 12, 10, Team.sharded);
        Seq<Building> found = AreaUpgrade.buildingsIn(frame(9, 9, 13, 11), Team.sharded, new Seq<>());
        ObjectMap<Block, Seq<Building>> byType = new ObjectMap<>();
        byType.put(Blocks.copperWall, found);
        ObjectMap<Block, Block> chosen = new ObjectMap<>();
        chosen.put(Blocks.copperWall, Blocks.titaniumWall);

        state.rules.buildCostMultiplier = 1f;
        int perWall = 0;
        for(ItemStack s : Blocks.titaniumWall.requirements) if(s.item == Items.titanium) perWall = s.amount;
        assertTrue(perWall > 0);
        assertEquals(perWall * 3, AreaUpgrade.totalCost(byType, chosen).get(Items.titanium, 0));

        state.rules.buildCostMultiplier = 2f;
        assertEquals(Math.round(perWall * 2f) * 3, AreaUpgrade.totalCost(byType, chosen).get(Items.titanium, 0));
        state.rules.buildCostMultiplier = 1f;
    }
}
