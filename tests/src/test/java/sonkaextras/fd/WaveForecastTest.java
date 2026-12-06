package sonkaextras.fd;

import arc.*;
import arc.files.*;
import arc.util.*;
import mindustry.client.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.ItemTurret.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import java.util.*;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Прогноз волны ({@link WaveForecast}) на НАСТОЯЩЕМ движке (headless): расчёт нагрузки по маршрутам, вердикт, дыра без огня,
 * учёт брони, тумблеры и разовое предупреждение. Рисование не проверяется - только то, из чего оно собрано.
 */
public class WaveForecastTest{
    static I18NBundle oldBundle;
    float oldSpawnTime;
    Player oldPlayer;

    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
        oldBundle = Core.bundle;
        //настоящий бандл проекта: заодно проверяет, что строки client.sonka.forecast.* на месте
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
        state.rules.airUseSpawns = true;
        state.wave = 1; //getSpawned(wave - 1): в первой волне идёт ровно один юнит группы
        oldSpawnTime = ClientVars.spawnTime;
        ClientVars.spawnTime = 60f * 5;
        Core.settings.remove(WaveForecast.key);
        Core.settings.remove(WaveForecast.warnKey);

        oldPlayer = player;
        Player p = Player.create();
        p.team(Team.sharded);
        p.unit(UnitTypes.alpha.create(Team.sharded));
        player = p;
        WaveForecast.reset();
    }

    @AfterEach
    void cleanup(){
        ClientVars.spawnTime = oldSpawnTime;
        player = oldPlayer;
        Core.settings.remove(WaveForecast.key);
        Core.settings.remove(WaveForecast.warnKey);
    }

    /** Карта с ядром игрока и спавном, как в игре: всё стоит ДО загрузки мира, иначе поле волны «прогреется» без цели. */
    void load(mindustry.type.UnitType type){
        state.rules.spawns = arc.struct.Seq.with(new SpawnGroup(type));
        Tiles map = world.resize(120, 120);
        world.beginMapLoad();
        map.fill();
        map.get(10, 10).setOverlay(Blocks.spawn);
        map.get(100, 100).setBlock(Blocks.coreShard, Team.sharded);
        world.endMapLoad();
        state.teams.updateTeamStats();
        WaveForecast.reset();
    }

    Building duo(int x, int y){
        world.tile(x, y).setBlock(Blocks.duo, Team.sharded, 0);
        Building b = world.tile(x, y).build;
        if(b instanceof ItemTurretBuild t){
            //в живой игре эффективность обновляет тик здания; здесь тиков нет - как у питаемой турели
            t.potentialEfficiency = 1f;
            t.efficiency = 1f;
            t.handleItem(t, Items.copper);
        }
        return b;
    }

    /** Дюжина заряженных дюо вдоль диагонали спавн-ядро: огонь на всём пути. */
    void coverWholeDiagonal(){
        for(int k = 0; k <= 9; k++) duo(15 + 9 * k, 12 + 9 * k);
    }

    @Test
    void noTurretsMeansTheWaveBreaksThrough(){
        load(UnitTypes.flare);

        WaveForecast.refresh();

        assertTrue(WaveForecast.load > 1f, "без турелей оборона не держит: " + WaveForecast.load);
        assertEquals(Core.bundle.format("client.sonka.forecast.breaks", 99), WaveForecast.verdict);
        assertEquals(1f, WaveForecast.waveCount, 0.01f);
        assertEquals(UnitTypes.flare.health, WaveForecast.waveHp, 0.01f);
    }

    @Test
    void armedDefenseAlongTheRouteHolds(){
        load(UnitTypes.flare);
        coverWholeDiagonal();

        WaveForecast.refresh();

        assertEquals(1, WaveForecast.routes.size, "один воздушный маршрут от спавна к ядру");
        assertTrue(WaveForecast.routes.first().air);
        assertTrue(WaveForecast.load > 0f && WaveForecast.load <= 1f, "оборона держит: " + WaveForecast.load);
        assertTrue(WaveForecast.verdict.contains("Holds"), WaveForecast.verdict);
        assertEquals(-1, WaveForecast.routes.first().gapFrom, "огонь на всём пути - дыры нет");
        assertEquals("", WaveForecast.weakText());
    }

    @Test
    void emptyTurretsDoNotCount(){
        load(UnitTypes.flare);
        for(int k = 0; k <= 9; k++){
            world.tile(15 + 9 * k, 12 + 9 * k).setBlock(Blocks.duo, Team.sharded, 0); //без патронов
        }

        WaveForecast.refresh();

        assertTrue(WaveForecast.load > 1f, "турели без патронов не стреляют: " + WaveForecast.load);
    }

    @Test
    void longestUncoveredStretchIsMarked(){
        load(UnitTypes.flare);
        duo(15 + 9 * 4, 12 + 9 * 4); //одна турель посередине: до неё и после неё пусто

        WaveForecast.refresh();

        var r = WaveForecast.routes.first();
        assertTrue(r.gapFrom >= 0 && r.gapTo - r.gapFrom + 1 >= 4, "дыра отмечена: " + r.gapFrom + ".." + r.gapTo);
        String weak = WaveForecast.weakText();
        assertTrue(weak.contains("Weak spot"), weak);
        assertTrue(weak.contains(String.valueOf(r.gapTo - r.gapFrom + 1)), weak);
    }

    @Test
    void armorReducesTheDamageTheDefenseCanDeal(){
        load(UnitTypes.flare);
        coverWholeDiagonal();
        WaveForecast.refresh();

        var r = WaveForecast.routes.first();
        float plain = WaveForecast.damageAlong(r, 0f, 2f);
        float armored = WaveForecast.damageAlong(r, 8f, 2f);
        assertTrue(plain > 0f);
        assertTrue(armored < plain, "броня режет урон: " + armored + " < " + plain);
        assertTrue(armored > 0f, "но не до нуля - действует минимальный урон");
        assertEquals(plain / 2f, WaveForecast.damageAlong(r, 0f, 4f), plain * 0.001f, "вдвое быстрее - вдвое меньше времени под огнём");
    }

    @Test
    void groundRouteFollowsTheFlowFieldAndShowsAGap(){
        load(UnitTypes.dagger);

        //поле течения считает отдельный поток: пересчитываем, пока наземный маршрут не появится (но не вечно)
        boolean found = false;
        for(int attempt = 0; attempt < 80 && !found; attempt++){
            WaveForecast.refresh();
            found = WaveForecast.routes.contains(r -> !r.air && r.points.size > 40);
            if(!found) Threads.sleep(50);
        }
        assertTrue(found, "наземный маршрут так и не построился");
        var route = WaveForecast.routes.find(r -> !r.air);
        assertEquals(10 * tilesize, route.points.get(0), 0.01f, "маршрут начинается на спавне");

        //одна турель у середины маршрута: остальная дорога без огня
        int mid = route.points.size / 4;
        duo((int)(route.points.get(mid * 2) / tilesize) + 3, (int)(route.points.get(mid * 2 + 1) / tilesize));
        WaveForecast.refresh();
        assertTrue(WaveForecast.routes.contains(r -> !r.air && r.gapFrom >= 0), "есть участок без огня");
        //медленный кинжал (130 HP) под одним дюо около семи секунд - по этой модели такая волна ещё держится, важно другое:
        float one = WaveForecast.load;
        assertTrue(one > 0f && one < 99f, "нагрузка считается по реальному огню: " + one);
        duo((int)(route.points.get(mid * 2) / tilesize) + 3, (int)(route.points.get(mid * 2 + 1) / tilesize) + 2);
        WaveForecast.refresh();
        assertTrue(WaveForecast.load < one, "вторая турель на той же дороге снижает нагрузку: " + WaveForecast.load + " < " + one);
    }

    @Test
    void noWaveGroupsGiveNothingToForecast(){
        load(UnitTypes.flare);
        state.rules.spawns = arc.struct.Seq.with(new SpawnGroup(UnitTypes.flare){{ begin = 50; end = 60; }});

        WaveForecast.refresh();

        assertEquals(-1f, WaveForecast.load);
        assertEquals(Core.bundle.get("client.sonka.forecast.none"), WaveForecast.summary());
    }

    @Test
    void summaryShowsWaveNumberCountAndVerdict(){
        load(UnitTypes.flare);
        coverWholeDiagonal();
        WaveForecast.refresh();

        String s = WaveForecast.summary();
        assertTrue(s.startsWith(Core.bundle.format("client.sonka.forecast.head", 1, 1, "70")), s);
        assertTrue(s.endsWith(WaveForecast.verdict), s);
    }

    @Test
    void switchedOffDoesNotCompute(){
        load(UnitTypes.flare);

        WaveForecast.update(); //тумблер и предупреждение выключены

        assertEquals(-1f, WaveForecast.load);
        assertEquals(0, WaveForecast.routes.size);
    }

    @Test
    void enabledForecastComputesOnUpdateAndThrottles(){
        load(UnitTypes.flare);
        Core.settings.put(WaveForecast.key, true);

        WaveForecast.update();
        assertTrue(WaveForecast.load > 1f);

        coverWholeDiagonal();
        WaveForecast.update(); //следующий же кадр - ещё старый результат
        assertTrue(WaveForecast.load > 1f, "пересчёт не чаще раза в 120 тиков");
    }

    @Test
    void toggleFlipsTheSettingAndComputesRightAway(){
        load(UnitTypes.flare);
        coverWholeDiagonal();

        assertFalse(WaveForecast.enabled());
        WaveForecast.toggle();
        assertTrue(WaveForecast.enabled());
        assertTrue(WaveForecast.load > 0f && WaveForecast.load <= 1f, "результат есть сразу: " + WaveForecast.load);
        WaveForecast.toggle();
        assertFalse(WaveForecast.enabled());
    }

    @Test
    void warningFiresOncePerWaveAndOnlyWhenTheDefenseBreaks(){
        load(UnitTypes.flare);
        Core.settings.put(WaveForecast.warnKey, true);
        state.rules.waveTimer = true;

        state.wavetime = 25f * 60f; //ещё рано: даже не считаем
        WaveForecast.update();
        assertEquals(-1f, WaveForecast.load);
        assertEquals(-1, WaveForecast.warnedWave);

        state.wavetime = 10f * 60f; //меньше 15 с - предупреждение
        WaveForecast.update();
        assertTrue(WaveForecast.load > 1f);
        assertEquals(state.wave, WaveForecast.warnedWave);

        WaveForecast.warnedWave = state.wave; //на эту волну уже предупредили - повторов нет
        WaveForecast.update();
        assertEquals(state.wave, WaveForecast.warnedWave);

        //оборона держит - предупреждения нет
        WaveForecast.reset();
        coverWholeDiagonal();
        WaveForecast.update();
        assertTrue(WaveForecast.load <= 1f);
        assertEquals(-1, WaveForecast.warnedWave, "держится - не тревожим");
    }

    @Test
    void worldReloadClearsTheForecast(){
        load(UnitTypes.flare);
        Core.settings.put(WaveForecast.key, true);
        WaveForecast.update();
        assertTrue(WaveForecast.routes.size > 0);

        WaveForecast.reset();

        assertEquals(0, WaveForecast.routes.size);
        assertEquals(-1f, WaveForecast.load);
    }
}
