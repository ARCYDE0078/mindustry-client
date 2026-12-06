package sonkaextras.fd;

import arc.*;
import arc.files.*;
import arc.util.*;
import mindustry.client.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import java.util.*;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

/**
 * Живой HP волны ({@link WaveHealth}) и неподвижная линия пути волны ({@link WavePath}) на НАСТОЯЩЕМ движке (headless).
 * Рисование не проверяется - только то, из чего оно собрано: что войдёт в сумму, какие линии построятся и когда всё выключится.
 */
public class WaveInfoTest{
    static I18NBundle oldBundle;
    float oldSpawnTime;

    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
        oldBundle = Core.bundle;
        //настоящий бандл проекта: заодно проверяет, что строки client.sonka.wavehp.* на месте
        Fi dir = new Fi(System.getProperty("user.dir"));
        while(dir != null && !dir.child("core/assets/bundles/bundle.properties").exists()) dir = dir.parent();
        assertNotNull(dir, "не нашёл core/assets/bundles вверх от " + System.getProperty("user.dir"));
        Core.bundle = I18NBundle.createBundle(dir.child("core/assets/bundles/bundle"), Locale.ROOT);
    }

    @AfterAll
    public static void restore(){
        Core.bundle = oldBundle;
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
        state.rules.waves = true;
        state.rules.waveTeam = Team.crux;
        state.rules.spawns = arc.struct.Seq.with(new SpawnGroup(UnitTypes.dagger)); //без групп hasSpawns() = false и спавнов «нет»
        oldSpawnTime = ClientVars.spawnTime;
        ClientVars.spawnTime = 60f * 5; //не «сплошная линия» и не 0
        Core.settings.remove(WaveHealth.key);
        Core.settings.remove(WavePath.key);
        Tiles tiles = world.resize(120, 120);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
        WaveHealth.reset();
        WavePath.reset();
    }

    @AfterEach
    void cleanup(){
        ClientVars.spawnTime = oldSpawnTime;
        Core.settings.remove(WaveHealth.key);
        Core.settings.remove(WavePath.key);
    }

    Unit spawn(mindustry.type.UnitType type, Team team, float tileX, float tileY){
        Unit u = type.create(team);
        u.set(tileX * tilesize, tileY * tilesize);
        u.add();
        state.teams.updateTeamStats(); //в игре это делает логика каждый кадр; без неё data.units пуст
        return u;
    }

    // region WaveHealth

    @Test
    void sumsHealthOfWaveTeamUnitsOnly(){
        Unit a = spawn(UnitTypes.dagger, Team.crux, 10, 10);
        spawn(UnitTypes.mace, Team.crux, 12, 10);
        spawn(UnitTypes.dagger, Team.sharded, 14, 10); //чужая команда - не волна
        a.health = a.maxHealth / 2f;

        WaveHealth.update();

        assertEquals(2, WaveHealth.units());
        assertTrue(WaveHealth.active());
        float hp = UnitTypes.dagger.health / 2f + UnitTypes.mace.health;
        float max = UnitTypes.dagger.health + UnitTypes.mace.health;
        assertEquals(Core.bundle.format("client.sonka.wavehp.line", UI.formatAmount(Math.round(hp)), UI.formatAmount(Math.round(max))), WaveHealth.line());
    }

    @Test
    void shieldIsAppendedOnlyWhenPresent(){
        Unit u = spawn(UnitTypes.dagger, Team.crux, 10, 10);
        WaveHealth.update();
        assertFalse(WaveHealth.line().contains("[sky]"), "щита нет - хвоста нет");

        u.shield = 250f;
        WaveHealth.reset();
        WaveHealth.update();
        assertTrue(WaveHealth.line().endsWith(Core.bundle.format("client.sonka.wavehp.shield", UI.formatAmount(250))), WaveHealth.line());
    }

    @Test
    void emptyFieldAndSwitchesGiveNoLine(){
        WaveHealth.update();
        assertFalse(WaveHealth.active(), "на поле нет юнитов волны");

        spawn(UnitTypes.dagger, Team.crux, 10, 10);
        Core.settings.put(WaveHealth.key, false);
        WaveHealth.reset();
        WaveHealth.update();
        assertFalse(WaveHealth.active(), "тумблер выключен");

        Core.settings.put(WaveHealth.key, true);
        state.rules.waves = false;
        WaveHealth.reset();
        WaveHealth.update();
        assertFalse(WaveHealth.active(), "в карте без волн строки нет");

        state.rules.waves = true;
        WaveHealth.reset();
        WaveHealth.update();
        assertTrue(WaveHealth.active());
    }

    @Test
    void refreshIsThrottled(){
        spawn(UnitTypes.dagger, Team.crux, 10, 10);
        WaveHealth.update();
        String first = WaveHealth.line();
        spawn(UnitTypes.mace, Team.crux, 12, 10);
        WaveHealth.update(); //следующий же кадр - строка ещё старая
        assertEquals(first, WaveHealth.line());
        for(int i = 0; i < WaveHealth.refreshFrames; i++) WaveHealth.update();
        assertNotEquals(first, WaveHealth.line());
    }

    @Test
    void deadUnitsDoNotCount(){
        Unit u = spawn(UnitTypes.dagger, Team.crux, 10, 10);
        spawn(UnitTypes.dagger, Team.crux, 12, 10);
        u.health = 0f;
        state.teams.updateTeamStats();
        WaveHealth.update();
        assertEquals(1, WaveHealth.units());
    }

    // endregion

    // region WavePath

    /** Карта с ядром игрока и спавнами, как в игре: всё стоит ДО загрузки мира, иначе поле волны «прогреется» без цели. */
    void load(mindustry.world.Block floor, int coreX, int coreY, int[]... spawns){
        Tiles map = world.resize(120, 120);
        world.beginMapLoad();
        map.fill();
        if(floor != null) map.each((x, y) -> map.getn(x, y).setFloor(floor.asFloor()));
        for(int[] s : spawns) map.get(s[0], s[1]).setOverlay(Blocks.spawn);
        map.get(coreX, coreY).setBlock(Blocks.coreShard, Team.sharded);
        world.endMapLoad();
        state.teams.updateTeamStats();
        WavePath.reset();
    }

    /** Поле течения считает отдельный поток: перестраиваем, пока линия нужного вида не появится (но не вечно). */
    boolean rebuildUntil(int kind){
        for(int attempt = 0; attempt < 80; attempt++){
            WavePath.rebuild();
            for(int i = 0; i < WavePath.count(); i++){
                if(WavePath.kind(i) == kind && WavePath.line(i).size >= 4) return true;
            }
            Threads.sleep(50);
        }
        return false;
    }

    int count(int kind){
        int n = 0;
        for(int i = 0; i < WavePath.count(); i++) if(WavePath.kind(i) == kind) n++;
        return n;
    }

    @Test
    void flyerLineGoesStraightFromSpawnToTheCore(){
        state.rules.airUseSpawns = true;
        load(null, 100, 100, new int[]{10, 10});

        WavePath.rebuild();

        assertEquals(1, count(2));
        for(int i = 0; i < WavePath.count(); i++){
            if(WavePath.kind(i) != 2) continue;
            var line = WavePath.line(i);
            assertEquals(4, line.size);
            assertEquals(10 * tilesize, line.get(0), 0.01f);
            assertEquals(10 * tilesize, line.get(1), 0.01f);
            assertEquals(100 * tilesize, line.get(2), tilesize);
            assertEquals(100 * tilesize, line.get(3), tilesize);
        }
    }

    @Test
    void groundLineFollowsTheFlowFieldFromSpawnToCore(){
        load(null, 100, 100, new int[]{10, 10});

        assertTrue(rebuildUntil(0), "наземная линия так и не построилась");

        for(int i = 0; i < WavePath.count(); i++){
            if(WavePath.kind(i) != 0) continue;
            var line = WavePath.line(i);
            assertEquals(10 * tilesize, line.get(0), 0.01f, "линия начинается на спавне");
            assertTrue(line.size > 20, "путь по клеткам, а не одна прямая: " + line.size);
            float ex = line.get(line.size - 2), ey = line.get(line.size - 1);
            assertTrue(Math.abs(ex - 100 * tilesize) <= 4 * tilesize && Math.abs(ey - 100 * tilesize) <= 4 * tilesize, "конец линии у ядра: " + ex / tilesize + "," + ey / tilesize);
            return;
        }
        fail("наземная линия не найдена");
    }

    @Test
    void landSpawnsGetNoNavalLine(){
        load(null, 100, 100, new int[]{10, 10});
        assertTrue(rebuildUntil(0));
        assertEquals(0, count(1), "суша: морской путь не строится");
    }

    @Test
    void waterSpawnGetsANavalLine(){
        load(Blocks.deepwater, 100, 100, new int[]{10, 10});
        assertTrue(rebuildUntil(1), "морская линия так и не построилась");
        for(int i = 0; i < WavePath.count(); i++){
            if(WavePath.kind(i) == 1){
                var line = WavePath.line(i);
                assertEquals(10 * tilesize, line.get(0), 0.01f);
                assertTrue(line.size > 20);
                return;
            }
        }
    }

    @Test
    void spawnLimitsAreHonoured(){
        state.rules.airUseSpawns = true;
        int[][] spawns = new int[40][];
        for(int i = 0; i < 40; i++) spawns[i] = new int[]{5 + (i % 8) * 3, 5 + (i / 8) * 3};
        load(null, 110, 110, spawns);
        assertEquals(40, spawner.countSpawns());

        assertTrue(rebuildUntil(0));
        //поле готово - строим ещё раз начисто: ровно по лимиту каждого вида
        WavePath.rebuild();

        assertEquals(WavePath.maxFlyerSpawns, count(2));
        assertEquals(WavePath.maxWalkSpawns, count(0));
    }

    @Test
    void updateRebuildsAndSwitchesOff(){
        state.rules.airUseSpawns = true;
        load(null, 100, 100, new int[]{10, 10});

        WavePath.update(); //накопитель стартует «полным», строится сразу
        assertTrue(WavePath.count() > 0);

        Core.settings.put(WavePath.key, false);
        WavePath.update();
        assertEquals(0, WavePath.count(), "тумблер выключен - линий нет");
        Core.settings.put(WavePath.key, true);

        ClientVars.spawnTime = -1f; //сплошная линия уже рисуется Client.draw
        WavePath.update();
        assertEquals(0, WavePath.count(), "при сплошной линии свой путь не рисуем");
    }

    @Test
    void noWavesNoLines(){
        state.rules.airUseSpawns = true;
        load(null, 100, 100, new int[]{10, 10});
        state.rules.waves = false;
        WavePath.update();
        assertEquals(0, WavePath.count());
    }

    // endregion
}
