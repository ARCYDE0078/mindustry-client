package mindustry.input;

import arc.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import sonkaextras.fd.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * «Лесенка конвейера» ({@link ConveyorStairs}) на настоящем движке: путь A* из {@code Placement} в обоих режимах на
 * свободном поле и вокруг стены. Само рисование линии и ввод - в игре.
 */
public class ConveyorStairsTest{
    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
    }

    @BeforeEach
    @AfterEach
    void clean(){
        Core.settings.remove(ConveyorStairs.key);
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
    }

    /** Копия пути: статический список {@code Placement.points} перезаписывается следующим вызовом. */
    static Seq<Point2> path(int x1, int y1, int x2, int y2, boolean stairs){
        Seq<Point2> raw = Placement.conveyorPath(Blocks.conveyor, Team.sharded, x1, y1, x2, y2, stairs);
        assertNotNull(raw, "путь должен найтись");
        Seq<Point2> out = new Seq<>();
        for(Point2 p : raw) out.add(new Point2(p.x, p.y));
        return out;
    }

    static int turns(Seq<Point2> p){
        int n = 0;
        for(int i = 2; i < p.size; i++){
            int dx1 = p.get(i - 1).x - p.get(i - 2).x, dy1 = p.get(i - 1).y - p.get(i - 2).y;
            int dx2 = p.get(i).x - p.get(i - 1).x, dy2 = p.get(i).y - p.get(i - 1).y;
            if(dx1 != dx2 || dy1 != dy2) n++;
        }
        return n;
    }

    static void assertContiguous(Seq<Point2> p, int x1, int y1, int x2, int y2){
        assertEquals(x1, p.first().x);
        assertEquals(y1, p.first().y);
        assertEquals(x2, p.peek().x);
        assertEquals(y2, p.peek().y);
        for(int i = 1; i < p.size; i++){
            int d = Math.abs(p.get(i).x - p.get(i - 1).x) + Math.abs(p.get(i).y - p.get(i - 1).y);
            assertEquals(1, d, "соседние клетки пути - по стороне, без прыжков: шаг " + i);
        }
    }

    @Test
    void offByDefault(){
        assertFalse(ConveyorStairs.enabled());
        Core.settings.put(ConveyorStairs.key, true);
        assertTrue(ConveyorStairs.enabled());
        Core.settings.put(ConveyorStairs.key, false);
        assertFalse(ConveyorStairs.enabled());
    }

    @Test
    void stairsFollowTheDiagonalWhileVanillaTurnsOnce(){
        Seq<Point2> vanilla = path(10, 10, 20, 16, false);
        assertContiguous(vanilla, 10, 10, 20, 16);
        int vt = turns(vanilla);

        Seq<Point2> stairs = path(10, 10, 20, 16, true);
        assertContiguous(stairs, 10, 10, 20, 16);
        int st = turns(stairs);

        assertEquals(10 + 6 + 1, stairs.size, "лесенка не длиннее кратчайшего пути");
        assertTrue(vt <= 2, "ванильный путь идёт углом: поворотов " + vt);
        assertTrue(st >= 8, "лесенка поворачивает на каждой ступени: поворотов " + st + " (ванильный " + vt + ")");

        int worst = 0;
        for(Point2 p : stairs) worst = Math.max(worst, Placement.lineDeviation(p.x, p.y, 10, 10, 20, 16));
        assertTrue(worst <= 2, "лесенка держится у прямой старт-финиш (не дальше тайла): отклонение в полутайлах " + worst);
    }

    @Test
    void straightLineIsTheSameInBothModes(){
        Seq<Point2> a = path(10, 20, 25, 20, false);
        Seq<Point2> b = path(10, 20, 25, 20, true);
        assertEquals(0, turns(a));
        assertEquals(0, turns(b));
        assertEquals(a.size, b.size);
    }

    @Test
    void bothModesGoAroundAWall(){
        //стена x=15 от y=5 до y=25 - обойти можно только выше (y>=26) или ниже (y<=4)
        for(int y = 5; y <= 25; y++) world.tile(15, y).setBlock(Blocks.stoneWall);

        for(boolean stairs : new boolean[]{false, true}){
            Seq<Point2> p = path(10, 15, 20, 15, stairs);
            assertContiguous(p, 10, 15, 20, 15);
            for(Point2 q : p){
                assertNotEquals(Blocks.stoneWall, world.tile(q.x, q.y).block(), (stairs ? "лесенка" : "ваниль") + " прошла через стену в " + q);
            }
            //старт посередине стены, поэтому обход сверху и снизу равны по длине - годится любой конец
            assertTrue(p.contains(q -> q.y >= 26 || q.y <= 4), (stairs ? "лесенка" : "ваниль") + " должна обогнуть стену с одного из концов");
        }
    }

    @Test
    void lineDeviationMeasuresDistanceFromTheLine(){
        assertEquals(0, Placement.lineDeviation(15, 10, 10, 10, 20, 10), "точка на прямой");
        assertEquals(6, Placement.lineDeviation(15, 13, 10, 10, 20, 10), "3 тайла от прямой = 6 полутайлов");
        assertEquals(0, Placement.lineDeviation(5, 5, 5, 5, 5, 5), "вырожденная прямая (старт = финиш) не ломает расчёт");
        assertEquals(255, Placement.lineDeviation(15, 400, 10, 10, 20, 10), "потолок 255");
    }
}
