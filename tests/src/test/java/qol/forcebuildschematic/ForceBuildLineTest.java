package qol.forcebuildschematic;

import arc.struct.*;
import arc.util.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.input.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Принудительная постройка линии (Ctrl на отпускании): снос только под самими блоками линии, а не по прямоугольнику
 * вокруг неё (на диагонали он накрывал чужие постройки), и конфликт клавиши с диагональным режимом.
 */
public class ForceBuildLineTest{
    ForceBuildSchematicFeature feature;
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
        Tiles tiles = world.resize(40, 40);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();

        Player p = Player.create();
        p.team(Team.sharded);
        unit = UnitTypes.alpha.create(Team.sharded);
        p.unit(unit);
        unit.controller(new GroundAI()); //не «локальный» игрок: addBuild не лезет в control.input (его в headless нет)
        player = p;

        feature = new ForceBuildSchematicFeature();
    }

    Seq<BuildPlan> diagonal(){
        Seq<BuildPlan> line = new Seq<>();
        for(int i = 0; i < 4; i++) line.add(new BuildPlan(10 + i, 10 + i, 0, Blocks.conveyor));
        return line;
    }

    void wall(int x, int y){
        world.tile(x, y).setBlock(Blocks.copperWall, Team.sharded, 0);
    }

    Seq<String> demolished(){
        Seq<String> out = new Seq<>();
        for(BuildPlan q : unit.plans){
            if(q.breaking) out.add(q.x + "," + q.y);
        }
        out.sort();
        return out;
    }

    @Test
    void lineDemolishesOnlyWhatStandsUnderItsBlocks(){
        wall(12, 12);          //под линией
        wall(12, 10);          //в прямоугольнике вокруг диагонали, но не на ней
        wall(10, 13);          //то же самое
        feature.start(diagonal(), unit, false);
        assertEquals(Seq.with("12,12"), demolished(), "снесена только постройка на пути линии");
        assertNotNull(feature.pending);
    }

    @Test
    void schematicStillClearsItsWholeRectangle(){
        wall(12, 12);
        wall(12, 10);
        wall(10, 13);
        feature.start(diagonal(), unit, true);
        assertEquals(Seq.with("10,13", "12,10", "12,12"), demolished(), "схема - площадка: сносится всё внутри рамки");
    }

    @Test
    void emptyPathBuildsAtOnceWithoutDemolition(){
        wall(12, 10);
        feature.start(diagonal(), unit, false);
        assertTrue(demolished().isEmpty());
        assertNull(feature.pending, "сносить нечего - сразу строим");
        assertEquals(4, unit.plans.size, "все блоки линии в очереди сборки");
    }

    @Test
    void diagonalLineIsNotStraightButRowsAndColumnsAre(){
        assertFalse(ForceBuildSchematicFeature.straight(diagonal()));
        Seq<BuildPlan> row = new Seq<>(), col = new Seq<>();
        for(int i = 0; i < 4; i++){
            row.add(new BuildPlan(10 + i, 10, 0, Blocks.conveyor));
            col.add(new BuildPlan(10, 10 + i, 0, Blocks.conveyor));
        }
        assertTrue(ForceBuildSchematicFeature.straight(row));
        assertTrue(ForceBuildSchematicFeature.straight(col));
        assertTrue(ForceBuildSchematicFeature.straight(Seq.with(new BuildPlan(1, 1, 0, Blocks.conveyor))), "один блок - прямая");
    }

    @Test
    void defaultForceAndDiagonalKeysAreTheSameKey(){
        assertTrue(Binding.sameKey(Binding.forceBuildSchematicModifier, Binding.diagonalPlacement), "оба по умолчанию на Ctrl - отсюда и конфликт");
        assertFalse(Binding.sameKey(Binding.forceBuildSchematicModifier, Binding.forcePlaceModifier), "Alt - другая клавиша");
        assertTrue(Binding.sameKey(Binding.diagonalPlacement, Binding.diagonalPlacement));
    }
}
