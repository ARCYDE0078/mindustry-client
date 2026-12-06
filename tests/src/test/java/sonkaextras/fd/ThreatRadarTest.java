package sonkaextras.fd;

import arc.math.geom.*;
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
 * Группировка врагов и геометрия стрелок радара угроз на НАСТОЯЩЕМ движке (headless). Рисование и чат здесь не
 * проверяются - только то, из чего они собраны: кто попадает в группу, где центр, кто «самый крупный» и куда
 * ставится стрелка на краю экрана.
 */
public class ThreatRadarTest{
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
        state.rules.unitCap = 1000; //без ядра лимит юнитов = 0, и add() сразу убивает юнита
        Tiles tiles = world.resize(200, 200);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
        ThreatRadar.reset();
    }

    Unit spawn(mindustry.type.UnitType type, Team team, float tileX, float tileY){
        Unit u = type.create(team);
        u.set(tileX * tilesize, tileY * tilesize);
        u.add();
        return u;
    }

    @Test
    void enemiesInOneCellFormOneGroup(){
        spawn(UnitTypes.dagger, Team.crux, 5, 5);
        spawn(UnitTypes.dagger, Team.crux, 6, 6);
        spawn(UnitTypes.mace, Team.crux, 7, 5);
        spawn(UnitTypes.dagger, Team.crux, 150, 150); //другая ячейка

        ThreatRadar.refresh(Team.sharded);

        assertEquals(2, ThreatRadar.groups.size);
        var near = ThreatRadar.groups.find(g -> g.count == 3);
        assertNotNull(near);
        assertSame(UnitTypes.mace, near.top, "самый крупный по здоровью - булава");
        //центр между юнитами и ближе к булаве (она здоровее), но внутри ячейки
        assertTrue(near.x > 5 * tilesize && near.x < 7 * tilesize);
        assertTrue(near.y >= 5 * tilesize && near.y <= 6 * tilesize);
    }

    @Test
    void ownAndDerelictAreIgnored(){
        spawn(UnitTypes.dagger, Team.sharded, 5, 5);
        spawn(UnitTypes.dagger, Team.derelict, 6, 6);
        spawn(UnitTypes.dagger, Team.malis, 7, 7); //чужая команда - тоже враг

        ThreatRadar.refresh(Team.sharded);

        assertEquals(1, ThreatRadar.groups.size);
        assertEquals(1, ThreatRadar.groups.first().count);
    }

    @Test
    void fogHidesUnits(){
        state.rules.fog = true;
        spawn(UnitTypes.dagger, Team.crux, 5, 5); //у sharded нет ни одного здания - клетка в тумане

        ThreatRadar.refresh(Team.sharded);

        assertEquals(0, ThreatRadar.groups.size, "юнит в тумане войны радаром не виден");
    }

    @Test
    void deadUnitIsNotCounted(){
        Unit u = spawn(UnitTypes.dagger, Team.crux, 5, 5);
        u.health = 0f;
        u.dead = true;

        ThreatRadar.refresh(Team.sharded);

        assertEquals(0, ThreatRadar.groups.size);
    }

    @Test
    void edgePointLiesOnTheRectangleAlongTheRay(){
        Rect edge = new Rect().set(-100f, -50f, 200f, 100f); //x -100..100, y -50..50
        Vec2 out = new Vec2();

        assertTrue(ThreatRadar.edgePoint(edge, 0f, 0f, 1000f, 0f, out));
        assertEquals(100f, out.x, 0.01f);
        assertEquals(0f, out.y, 0.01f);

        assertTrue(ThreatRadar.edgePoint(edge, 0f, 0f, 0f, -300f, out));
        assertEquals(0f, out.x, 0.01f);
        assertEquals(-50f, out.y, 0.01f);

        //диагональ упирается в ближайшую сторону: по y (50) раньше, чем по x (100)
        assertTrue(ThreatRadar.edgePoint(edge, 0f, 0f, 400f, 400f, out));
        assertEquals(50f, out.x, 0.01f);
        assertEquals(50f, out.y, 0.01f);

        assertFalse(ThreatRadar.edgePoint(edge, 5f, 5f, 5f, 5f, out), "цель в центре - направления нет");
    }
}
