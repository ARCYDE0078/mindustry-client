package qol.bridgetocore;

import arc.struct.*;
import arc.util.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link BridgeToCoreFeature#applyLinePattern} на прямых линиях во все 4 стороны (headless-движок).
 * Главное: у перекрёстка {@code BuildPlan.rotation} всегда 0 (Block.planRotation), раньше из-за этого концевой
 * сортировщик появлялся только при движении вверх/вниз/влево. Буквы: J - перекрёсток (или конвейер), I - инверт.
 * сортировщик, S - обычный сортировщик. Направления: 0 вправо, 1 вверх, 2 влево, 3 вниз.
 */
public class LinePatternTest{
    static final int[] DX = {1, 0, -1, 0}, DY = {0, 1, 0, -1};
    static final int X0 = 30, Y0 = 30;
    BridgeToCoreFeature feature;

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
        feature = new BridgeToCoreFeature();
    }

    /** Прямая линия длиной len от (X0,Y0) в направлении dir, как её отдаёт игра: у блоков без поворота rotation = 0. */
    Seq<BuildPlan> line(Block block, int dir, int len){
        Seq<BuildPlan> run = new Seq<>();
        for(int i = 0; i < len; i++){
            run.add(new BuildPlan(X0 + DX[dir] * i, Y0 + DY[dir] * i, dir, block));
        }
        return run;
    }

    static String letters(Seq<BuildPlan> run){
        StringBuilder sb = new StringBuilder();
        for(BuildPlan p : run){
            sb.append(p.block == Blocks.sorter ? 'S' : p.block == Blocks.invertedSorter ? 'I' : p.block == Blocks.junction ? 'J' : 'C');
        }
        return sb.toString();
    }

    /** Подряд идущих мгновенных блоков (S/I) не больше двух: три подряд игра не пропускает. */
    static void assertNoTripleInstant(String s, String msg){
        assertFalse(s.contains("III") || s.contains("IIS") || s.contains("ISI") || s.contains("ISS") || s.contains("SII")
            || s.contains("SIS") || s.contains("SSI") || s.contains("SSS"), msg + ": 3+ мгновенных подряд: " + s);
    }

    @Test
    void junctionLineEndsWithPlainSorterInAllDirections(){
        for(int dir = 0; dir < 4; dir++){
            for(int len = 2; len <= 12; len++){
                Seq<BuildPlan> run = line(Blocks.junction, dir, len);
                feature.applyLinePattern(run, Blocks.junction);
                String s = letters(run);
                String msg = "dir=" + dir + " len=" + len + " -> " + s;
                assertEquals('S', s.charAt(s.length() - 1), msg);
                assertEquals('J', s.charAt(0), "первый тайл - перекрёсток: " + msg);
                assertNoTripleInstant(s, msg);
                //сортировщик в конце один: в прямой линии других поворотов нет
                assertEquals(1, s.chars().filter(c -> c == 'S').count(), msg);
            }
        }
    }

    @Test
    void sameResultInEveryDirection(){
        for(int len = 2; len <= 12; len++){
            String ref = null;
            for(int dir = 0; dir < 4; dir++){
                Seq<BuildPlan> run = line(Blocks.junction, dir, len);
                feature.applyLinePattern(run, Blocks.junction);
                String s = letters(run);
                if(ref == null) ref = s;
                assertEquals(ref, s, "len=" + len + " dir=" + dir);
            }
        }
    }

    @Test
    void singleJunctionStaysJunction(){
        for(int dir = 0; dir < 4; dir++){
            Seq<BuildPlan> run = line(Blocks.junction, dir, 1);
            feature.applyLinePattern(run, Blocks.junction);
            assertEquals("J", letters(run));
        }
    }

    @Test
    void noEndSorterWhenLineRunsIntoABlock(){
        for(int dir = 0; dir < 4; dir++){
            //во что упирается линия: построенный блок / план в очереди
            for(int kind = 0; kind < 2; kind++){
                setup();
                int ax = X0 + DX[dir] * 6, ay = Y0 + DY[dir] * 6;
                if(kind == 0) world.tile(ax, ay).setBlock(Blocks.copperWall, Team.sharded, 0);
                else player.unit().addBuild(new BuildPlan(ax, ay, 0, Blocks.copperWall));
                Seq<BuildPlan> run = line(Blocks.junction, dir, 6);
                feature.applyLinePattern(run, Blocks.junction);
                String s = letters(run);
                String msg = "dir=" + dir + " kind=" + kind + " -> " + s;
                assertNotEquals('S', s.charAt(s.length() - 1), msg);
                assertFalse(s.contains("S"), msg);
                assertNoTripleInstant(s, msg);
            }
        }
    }

    @Test
    void conveyorAndTitaniumLinesAreUnchanged(){
        for(Block b : new Block[]{Blocks.conveyor, Blocks.titaniumConveyor}){
            for(int dir = 0; dir < 4; dir++){
                Seq<BuildPlan> run = line(b, dir, 8);
                feature.applyLinePattern(run, b);
                assertEquals("CIICIICI", letters(run), b.name + " dir=" + dir);
            }
        }
    }

    @Test
    void junctionLineWithATurnStillHasOnlyPairs(){
        //Г-образная линия: вправо 5, потом вверх 5 - поворот остаётся угловым сортировщиком + концевой сортировщик
        Seq<BuildPlan> run = new Seq<>();
        for(int i = 0; i < 5; i++) run.add(new BuildPlan(X0 + i, Y0, 0, Blocks.junction));
        for(int i = 1; i <= 5; i++) run.add(new BuildPlan(X0 + 4, Y0 + i, 1, Blocks.junction));
        feature.applyLinePattern(run, Blocks.junction);
        String s = letters(run);
        assertEquals('S', s.charAt(s.length() - 1), s);
        assertEquals('S', s.charAt(4), "угол: " + s);
        assertNoTripleInstant(s, s);
    }
}
