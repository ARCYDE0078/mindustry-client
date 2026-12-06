package sonkaextras.fd.polyai;

import arc.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.game.Teams.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import sonkaextras.fd.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Автопилот своего юнита («режим поли») на НАСТОЯЩЕМ движке (headless): фильтр игроков, очередь пересборки из плана команды и
 * то, что режим выключен по умолчанию. Движение и стрельба здесь не проверяются - для них нужен кадр с вводом.
 */
public class PolyAiTest{

    Unit poly;
    SelfBuilderAI ai;

    boolean savedTurrets, savedRes, savedPrio, savedHeal, savedClosest, savedRebuild, savedGhosts;
    int savedMin;
    boolean savedOnlyWl, savedCustom;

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
        state.rules.infiniteResources = true;
        Tiles tiles = world.resize(80, 80);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
        Core.settings.remove(PolyAi.key);

        savedTurrets = SelfBuilderAI.checkEnemyTurrets;
        savedRes = SelfBuilderAI.checkResources;
        savedPrio = SelfBuilderAI.prioritizeDefenses;
        savedHeal = SelfBuilderAI.healDamaged;
        savedClosest = SelfBuilderAI.findClosestPlan;
        savedRebuild = SelfBuilderAI.rebuildBlocks;
        savedGhosts = SelfBuilderAI.clearGhosts;
        savedMin = PolyFilter.minLevel;
        savedOnlyWl = PolyFilter.onlyWhitelist;
        savedCustom = PolyFilter.allowCustomLvl;

        //эти тесты - про очередь, а не про обход турелей: он включается отдельным тестом
        SelfBuilderAI.checkEnemyTurrets = false;
        SelfBuilderAI.checkResources = false;
        SelfBuilderAI.prioritizeDefenses = true;
        SelfBuilderAI.findClosestPlan = true;
        SelfBuilderAI.rebuildBlocks = true;
        SelfBuilderAI.healDamaged = false;
        SelfBuilderAI.clearGhosts = false;
        PolyFilter.minLevel = 0;
        PolyFilter.onlyWhitelist = false;
        PolyFilter.allowCustomLvl = true;
        PolyFilter.whitelist.clear();
        PolyFilter.blacklist.clear();

        Team.sharded.data().plans.clear();

        poly = UnitTypes.poly.create(Team.sharded);
        poly.set(30 * tilesize, 30 * tilesize);
        poly.add();

        ai = new SelfBuilderAI();
        ai.unit(poly);
        //Interval.get при Time.time = 0 ещё ничего не отдаёт: уводим время вперёд
        Time.time = 1000f;
    }

    @AfterEach
    void cleanup(){
        Core.settings.remove(PolyAi.key);
        SelfBuilderAI.checkEnemyTurrets = savedTurrets;
        SelfBuilderAI.checkResources = savedRes;
        SelfBuilderAI.prioritizeDefenses = savedPrio;
        SelfBuilderAI.healDamaged = savedHeal;
        SelfBuilderAI.findClosestPlan = savedClosest;
        SelfBuilderAI.rebuildBlocks = savedRebuild;
        SelfBuilderAI.clearGhosts = savedGhosts;
        PolyFilter.minLevel = savedMin;
        PolyFilter.onlyWhitelist = savedOnlyWl;
        PolyFilter.allowCustomLvl = savedCustom;
        PolyFilter.whitelist.clear();
        PolyFilter.blacklist.clear();
        Team.sharded.data().plans.clear();
        player = null;
    }

    /** Один кадр мозга: время уходит вперёд, чтобы сработали все таймеры. */
    void step(){
        Time.time += 100f;
        ai.updateMovement();
    }

    void lost(Block block, int x, int y){
        Team.sharded.data().plans.addLast(new BlockPlan(x, y, (short)0, block, null));
    }

    Player named(String name){
        Player p = Player.create();
        p.team(Team.sharded);
        p.name = name;
        return p;
    }

    // region фильтр игроков

    @Test
    void offByDefault(){
        assertFalse(PolyAi.enabled());
        assertFalse(PolyAi.drive(poly), "пока режим выключен, обычный ввод юнитом не трогается");
        Core.settings.put(PolyAi.key, true);
        assertTrue(PolyAi.enabled());
    }

    @Test
    void driveStepsAsideWhenThereIsNoPlayerOrNoBuilder(){
        Core.settings.put(PolyAi.key, true);
        player = null;
        assertFalse(PolyAi.drive(poly), "без игрока вести некого");

        Unit mono = UnitTypes.mono.create(Team.sharded);
        player = named("me");
        assertFalse(PolyAi.drive(mono), "юнит без стройки (моно) остаётся на обычном вводе");
    }

    @Test
    void levelTagsAreParsedFromTheName(){
        assertEquals(12, PolyFilter.parsePlayer(named("[red]Bob <12>")).level);
        PolyFilter.PlayerInfo afk = PolyFilter.parsePlayer(named("Bob <AFK>"));
        assertTrue(afk.isAfk);
        assertEquals(0, afk.level);
        PolyFilter.PlayerInfo custom = PolyFilter.parsePlayer(named("Bob <vip>"));
        assertTrue(custom.isCustomLevel);
        assertEquals("vip", custom.customTag);
        assertEquals(50, custom.level);
        assertEquals("Bob", PolyFilter.getKey(named("[red]Bob[]")), "ключ - ник без цветов");
    }

    @Test
    void filterHonoursListsLevelAndCustomTags(){
        Player low = named("Low <3>");
        Player high = named("High <30>");
        Player vip = named("Vip <staff>");

        assertTrue(PolyFilter.canAssist(low), "по умолчанию помогаем всем");

        PolyFilter.minLevel = 10;
        assertFalse(PolyFilter.canAssist(low));
        assertTrue(PolyFilter.canAssist(high));
        assertTrue(PolyFilter.canAssist(vip), "особый тег = доверенный, пока разрешён");
        PolyFilter.allowCustomLvl = false;
        assertFalse(PolyFilter.canAssist(vip));

        PolyFilter.whitelist.add("Low <3>");
        assertTrue(PolyFilter.canAssist(low), "избранный проходит мимо порога уровня");
        PolyFilter.blacklist.add("Low <3>");
        assertFalse(PolyFilter.canAssist(low), "чёрный список сильнее белого");

        PolyFilter.blacklist.clear();
        PolyFilter.onlyWhitelist = true;
        assertTrue(PolyFilter.canAssist(low));
        assertFalse(PolyFilter.canAssist(high), "в режиме «только избранным» остальные не проходят");
    }

    @Test
    void neverAssistsYourselfOrNobody(){
        assertFalse(PolyFilter.canAssist(null));
        Player me = named("me");
        player = me;
        assertFalse(PolyFilter.canAssist(me), "себе помогать незачем");
    }

    // endregion

    // region очередь пересборки

    @Test
    void rebuildsDestroyedBlocksNearestFirst(){
        SelfBuilderAI.prioritizeDefenses = false;
        lost(Blocks.conveyor, 50, 30); //20 клеток
        lost(Blocks.conveyor, 36, 30); //6 клеток
        lost(Blocks.conveyor, 42, 30); //12 клеток

        step();

        assertEquals(3, poly.plans.size);
        assertEquals(36, poly.plans.get(0).x, "ближайший идёт первым");
        assertEquals(42, poly.plans.get(1).x);
        assertEquals(50, poly.plans.get(2).x);
    }

    @Test
    void defensesAndWallsBeatDistance(){
        lost(Blocks.conveyor, 38, 30); //8 клеток, вес 64
        lost(Blocks.duo, 42, 30); //12 клеток: 144 * 0,3 = 43,2 - легче

        step();

        assertEquals(Blocks.duo, poly.plans.get(0).block, "турель впереди конвейера, хоть и дальше");

        poly.plans.clear();
        Team.sharded.data().plans.clear();
        SelfBuilderAI.prioritizeDefenses = false;
        lost(Blocks.conveyor, 38, 30);
        lost(Blocks.duo, 42, 30);
        step();
        assertEquals(Blocks.conveyor, poly.plans.get(0).block, "без приоритета обороны - просто ближайший");
    }

    @Test
    void withoutClosestModeTheTeamQueueOrderIsKept(){
        SelfBuilderAI.findClosestPlan = false;
        SelfBuilderAI.prioritizeDefenses = false;
        lost(Blocks.conveyor, 50, 30);
        lost(Blocks.conveyor, 36, 30);

        step();

        assertEquals(50, poly.plans.get(0).x, "порядок общей очереди команды");
        assertEquals(36, poly.plans.get(1).x);
    }

    @Test
    void scrapWallsAndMinesAreNotRebuilt(){
        lost(Blocks.scrapWall, 36, 30);
        lost(Blocks.shockMine, 37, 30);
        lost(Blocks.conveyor, 38, 30);

        step();

        assertEquals(1, poly.plans.size);
        assertEquals(Blocks.conveyor, poly.plans.get(0).block);
        assertTrue(SelfBuilderAI.ignored(Blocks.scrapWallLarge), "и большие стены из лома тоже");
    }

    @Test
    void alreadyBuiltBlocksLeaveTheTeamQueue(){
        world.tile(36, 30).setBlock(Blocks.conveyor, Team.sharded, 0);
        lost(Blocks.conveyor, 36, 30);

        step();

        assertEquals(0, poly.plans.size);
        assertTrue(Team.sharded.data().plans.isEmpty(), "уже стоящий блок выпадает из очереди команды");
    }

    @Test
    void nothingIsBuiltWithoutResources(){
        state.rules.infiniteResources = false;
        SelfBuilderAI.checkResources = true;
        lost(Blocks.conveyor, 36, 30);

        step();
        assertEquals(0, poly.plans.size, "в ядре (его нет) ничего не лежит - строить не из чего");

        SelfBuilderAI.checkResources = false;
        step();
        assertEquals(1, poly.plans.size, "а с выключенной проверкой план берётся");
    }

    @Test
    void turretCheckOnWithoutEnemiesStillQueues(){
        //проверка зон турелей идёт через дерево Navigation: в headless оно должно собираться без вылета
        SelfBuilderAI.checkEnemyTurrets = true;
        lost(Blocks.conveyor, 36, 30);

        step();

        assertEquals(1, poly.plans.size);
    }

    @Test
    void disabledRebuildQueuesNothing(){
        SelfBuilderAI.rebuildBlocks = false;
        lost(Blocks.conveyor, 36, 30);

        step();

        assertEquals(0, poly.plans.size);
        assertEquals(1, Team.sharded.data().plans.size, "очередь команды не тронута");
    }

    @Test
    void playersOwnPlanStaysAndBlocksTheAiQueue(){
        poly.addBuild(new BuildPlan(31, 31, 0, Blocks.conveyor));
        lost(Blocks.conveyor, 36, 30);

        step();

        assertEquals(1, poly.plans.size, "пока есть свой план игрока, ИИ ничего не добавляет");
        assertEquals(31, poly.plans.first().x);
    }

    @Test
    void clearAiPlansKeepsOnlyThePlayers(){
        lost(Blocks.conveyor, 36, 30);
        lost(Blocks.conveyor, 37, 30);
        step();
        assertEquals(2, poly.plans.size);

        poly.plans.addFirst(new BuildPlan(31, 31, 0, Blocks.conveyor));
        ai.clearAiPlans();

        assertEquals(1, poly.plans.size, "планы ИИ сняты, свой остался");
        assertEquals(31, poly.plans.first().x);
    }

    @Test
    void turningTheModeOffDropsAiPlans(){
        lost(Blocks.conveyor, 36, 30);
        PolyAi.ai.unit(poly);
        Core.settings.put(PolyAi.key, true);
        Time.time += 100f;
        PolyAi.ai.updateMovement();
        assertEquals(1, poly.plans.size);

        PolyAi.set(false);

        assertFalse(PolyAi.enabled());
        assertEquals(0, poly.plans.size, "выключили режим - запланированное им из очереди ушло");
    }

    // endregion
}
