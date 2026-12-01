package sonkaextras;

import arc.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.ItemTurret.*;
import org.junit.jupiter.api.*;
import sonkaextras.procdriver.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Снимок вражеских турелей для ролей процессоров: каждая видимая турель попадает РОВНО в один список
 * (заряженные / незаряженные), чтобы окно роли Ряби могло объяснить «нечего бить» (пустые, без питания, нет турелей).
 */
public class ProcDriverScanTest{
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
    }

    Building turret(Block block, int x, int y, Item ammo){
        world.tile(x, y).setBlock(block, Team.crux, 0);
        Building b = world.tile(x, y).build;
        if(ammo != null && b instanceof ItemTurretBuild t){
            //в живой игре эффективность обновляет тик здания; здесь тиков нет - как у питаемой турели
            t.potentialEfficiency = 1f;
            t.efficiency = 1f;
            t.handleItem(t, ammo);
        }
        return b;
    }

    @Test
    void chargedAndEmptyAreSplit(){
        var armed = turret(Blocks.duo, 20, 20, Items.copper);
        var empty = turret(Blocks.duo, 24, 20, null);
        var lancer = turret(Blocks.lancer, 28, 20, null); //без энергосети: статус питания 0

        var scan = new ProcDriver.Scan();
        scan.refresh(Team.sharded);

        assertEquals(1, scan.chargedTurrets.size);
        assertSame(armed, scan.chargedTurrets.first());
        assertEquals(2, scan.emptyTurrets.size);
        assertTrue(scan.emptyTurrets.contains(empty));
        assertTrue(scan.emptyTurrets.contains(lancer));
        assertEquals(0, scan.foggedTurrets.size);
    }

    @Test
    void ammoWithoutUpdatedEfficiencyStillCharged(){
        //клиент ещё не отработал тик здания: potentialEfficiency = 0, hasAmmo() ложно, но патроны в турели есть
        world.tile(20, 20).setBlock(Blocks.duo, Team.crux, 0);
        var t = (ItemTurretBuild)world.tile(20, 20).build;
        t.handleItem(t, Items.copper);
        t.potentialEfficiency = 0f;
        assertFalse(t.hasAmmo(), "предпосылка: расчёт потребления не обновлён");

        var scan = new ProcDriver.Scan();
        scan.refresh(Team.sharded);
        assertTrue(ProcDriver.charged(t));
        assertEquals(1, scan.chargedTurrets.size);
    }

    @Test
    void emptyTurretStaysEmptyWithoutEfficiency(){
        world.tile(20, 20).setBlock(Blocks.duo, Team.crux, 0);
        var t = world.tile(20, 20).build;
        assertFalse(ProcDriver.charged(t));
    }

    @Test
    void noEnemyTurretsAllListsEmpty(){
        var scan = new ProcDriver.Scan();
        scan.refresh(Team.sharded);
        assertEquals(0, scan.chargedTurrets.size + scan.emptyTurrets.size + scan.foggedTurrets.size);
    }

    @Test
    void ownTurretsAreNotListed(){
        world.tile(10, 10).setBlock(Blocks.duo, Team.sharded, 0);
        var scan = new ProcDriver.Scan();
        scan.refresh(Team.sharded);
        assertEquals(0, scan.chargedTurrets.size + scan.emptyTurrets.size + scan.foggedTurrets.size);
    }

    @Test
    void refreshClearsPreviousSnapshot(){
        var armed = turret(Blocks.duo, 20, 20, Items.copper);
        var scan = new ProcDriver.Scan();
        scan.refresh(Team.sharded);
        assertEquals(1, scan.chargedTurrets.size);
        armed.tile.setAir();
        scan.refresh(Team.sharded);
        assertEquals(0, scan.chargedTurrets.size + scan.emptyTurrets.size);
    }
}
