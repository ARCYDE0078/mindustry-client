package qol.controlhelper;

import arc.*;
import arc.math.*;
import arc.util.*;
import mindustry.ai.types.*;
import mindustry.client.utils.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import org.junit.jupiter.api.*;
import qol.controlhelper.core.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Приоритизатор очереди стройки (Control Helper) против самого движка на настоящем движке (headless). Кадр = как в
 * {@code Logic.update}: сначала юниты (BuilderComp игрока, ИИ помощника), потом {@code Trigger.update} (приоритизатор).
 * <p>
 * Баг 2026-12-11 (sonka: «юнит дёргается, когда строит», «юниты с командой помогать игроку просто стоят рядом»): узел,
 * который сейчас не построить (не хватает ресурса / далеко), движок каждый кадр уводит в конец очереди, а «силовые узлы
 * первыми» каждый кадр возвращал его вперёд (и в обратном порядке) - первый план скакал каждый кадр.
 */
public class PlansPrioritizerTest{
    static boolean active;
    static final int frames = 120;

    Player owner;
    Unit builder;

    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
        //в клиенте зовётся на ClientLoadEvent; без неё стройка чужим юнитом падает NPE в handleBlockWarning
        ConstructBlock.updateWarnBlocks();
        //слушатель Trigger.update регистрируется один раз на JVM; гасится флагом, чтобы не трогать чужие тесты
        new PlansPrioritizer(() -> active).Init();
    }

    @AfterAll
    public static void off(){
        active = false;
        BlockPriorities.resetAll();
    }

    @BeforeEach
    void setup(){
        Time.setDeltaProvider(() -> 1f);
        logic.reset();
        state.set(State.playing);
        state.rules.limitMapArea = false;
        Tiles tiles = world.resize(80, 80);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();

        Tile core = world.tile(10, 10);
        core.setBlock(Blocks.coreShard, Team.sharded, 0);
        core.build.items.set(Items.copper, 3000); //свинца нет: силовой узел (медь 1, свинец 3) не по карману

        owner = Player.create();
        owner.team(Team.sharded);
        builder = UnitTypes.poly.create(Team.sharded);
        builder.set(30 * tilesize, 30 * tilesize);
        builder.add();
        owner.unit(builder);
        owner.add();
        player = owner;

        active = true;
        Core.settings.put("prioritizePlans", true);
        Core.settings.put("prioritizePowerNodes", true);
        Core.settings.put(BlockPriorities.ENABLED_KEY, true);
        Core.settings.put(PlansPrioritizer.BREAK_FIRST_KEY, true);
        BlockPriorities.resetAll();
    }

    @AfterEach
    void cleanup(){
        active = false;
        Groups.unit.clear();
        Groups.player.clear();
    }

    /** Очередь игрока: 4 конвейера, потом 3 силовых узла (схема с узлами, поставленная после линии). */
    void queueConveyorsThenNodes(){
        for(int x = 30; x < 34; x++) builder.plans.addLast(new BuildPlan(x, 33, 0, Blocks.conveyor));
        for(int x = 30; x < 36; x += 2) builder.plans.addLast(new BuildPlan(x, 26, 0, Blocks.powerNode));
    }

    Unit helper(){
        Unit u = UnitTypes.poly.create(Team.sharded);
        u.set(31 * tilesize, 30 * tilesize);
        u.add();
        //ровно то, что ставит ванильная команда «помогать» (UnitCommand.assistCommand)
        BuilderAI ai = new BuilderAI();
        ai.onlyAssist = true;
        u.controller(ai);
        return u;
    }

    static class Stats{
        int firstChanges, rotationFlips, helperBuilding;
    }

    /**
     * Гоняет кадры и считает: смены первого плана, скачки «куда смотреть» (prefRotation) больше 30°, кадры, где помощник
     * реально строит (держит конвейер - узел ему тоже не по карману/не достать).
     * @param helperFirst помощник раньше игрока в Groups.unit - так после респавна юнита игрока (новый юнит в конце)
     */
    Stats run(Unit helper, boolean helperFirst){
        Stats s = new Stats();
        BuildPlan lastFirst = null;
        float lastPref = Float.NaN;
        for(int i = 0; i < frames; i++){
            //без этого Time.time стоит на 0, и таймеры ИИ (поиск, кому помогать - раз в 20 тиков) срабатывают как повезёт
            Time.update();
            if(helper != null && helperFirst) helper.update();
            builder.update();
            if(helper != null && !helperFirst) helper.update();
            Events.fire(Trigger.update);

            BuildPlan first = builder.buildPlan();
            if(i > 5 && first != lastFirst) s.firstChanges++;
            lastFirst = first;
            float pref = builder.prefRotation();
            if(i > 5 && !Float.isNaN(lastPref) && Angles.angleDist(pref, lastPref) > 30f) s.rotationFlips++;
            lastPref = pref;
            if(helper != null && helper.activelyBuilding() && helper.buildPlan().block == Blocks.conveyor) s.helperBuilding++;
        }
        return s;
    }

    /** Схема с узлами дальше радиуса стройки: конвейеры рядом, узлы в 40 клетках. */
    void queueConveyorsThenFarNodes(){
        for(int x = 30; x < 34; x++) builder.plans.addLast(new BuildPlan(x, 33, 0, Blocks.conveyor));
        for(int x = 30; x < 36; x += 2) builder.plans.addLast(new BuildPlan(x, 72, 0, Blocks.powerNode));
        builder.core().items.add(Items.lead, 3000);
    }

    @Test
    void unaffordableNodesDoNotFlipTheQueue(){
        queueConveyorsThenNodes();
        state.rules.buildSpeedMultiplier = 0.001f; //конвейеры строятся долго: смотрим именно на очередь
        Stats s = run(null, false);
        Log.info("[PlansPrioritizerTest] unaffordable: first changes=@, rotation flips=@", s.firstChanges, s.rotationFlips);
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges + " смен за " + frames + " кадров");
        assertTrue(s.rotationFlips <= 1, "юнит дёргается: " + s.rotationFlips + " разворотов");
    }

    @Test
    void farNodesDoNotFlipTheQueue(){
        queueConveyorsThenFarNodes();
        state.rules.buildSpeedMultiplier = 0.001f;
        Stats s = run(null, false);
        Log.info("[PlansPrioritizerTest] far: first changes=@, rotation flips=@", s.firstChanges, s.rotationFlips);
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges + " смен за " + frames + " кадров");
        assertTrue(s.rotationFlips <= 1, "юнит дёргается: " + s.rotationFlips + " разворотов");
    }

    void assistCase(String name, boolean far, boolean helperFirst){
        Unit h = helperFirst ? helper() : null;
        if(far) queueConveyorsThenFarNodes(); else queueConveyorsThenNodes();
        if(!helperFirst) h = helper();
        state.rules.buildSpeedMultiplier = 0.001f;
        Stats s = run(h, helperFirst);
        Log.info("[PlansPrioritizerTest] assist @: helper building frames=@/@", name, s.helperBuilding, frames);
        //первые ~20 кадров ИИ ищет, кому помогать (timerTarget2 = 20 тиков)
        assertTrue(s.helperBuilding > frames / 2, name + ": помощник стоит - строил " + s.helperBuilding + " из " + frames + " кадров");
    }

    @Test
    void assistUnaffordableHelperAfter(){ assistCase("unaffordable/helper-after", false, false); }

    @Test
    void assistUnaffordableHelperFirst(){ assistCase("unaffordable/helper-first", false, true); }

    @Test
    void assistFarHelperAfter(){ assistCase("far/helper-after", true, false); }

    @Test
    void assistFarHelperFirst(){ assistCase("far/helper-first", true, true); }

    /** Апгрейд стоящих конвейеров в титановые без титана: на клетке плана замены уже стоит готовое здание. */
    @Test
    void unaffordableReplacePlansDoNotFlipTheQueue(){
        for(int x = 30; x < 34; x++) world.tile(x, 33).setBlock(Blocks.conveyor, Team.sharded, 0);
        for(int x = 30; x < 34; x++) builder.plans.addLast(new BuildPlan(x, 33, 0, Blocks.titaniumConveyor));
        for(int x = 30; x < 34; x++) builder.plans.addLast(new BuildPlan(x, 36, 0, Blocks.conveyor));
        state.rules.buildSpeedMultiplier = 0.001f;
        Unit h = helper();
        Stats s = run(h, true);
        Log.info("[PlansPrioritizerTest] replace: first changes=@, flips=@, helper=@", s.firstChanges, s.rotationFlips, s.helperBuilding);
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges + " смен за " + frames + " кадров");
        assertTrue(s.rotationFlips <= 1, "юнит дёргается: " + s.rotationFlips + " разворотов");
        assertTrue(s.helperBuilding > frames / 2, "помощник стоит - строил " + s.helperBuilding + " из " + frames + " кадров");
    }

    /** Тот же апгрейд, но титана хватает: недостроенные замены не должны переворачиваться каждый кадр. */
    @Test
    void affordableReplacePlansDoNotFlipTheQueue(){
        builder.core().items.add(Items.titanium, 3000);
        builder.core().items.add(Items.lead, 3000);
        for(int x = 26; x < 36; x++) world.tile(x, 33).setBlock(Blocks.conveyor, Team.sharded, 0);
        for(int x = 26; x < 36; x++) builder.plans.addLast(new BuildPlan(x, 33, 0, Blocks.titaniumConveyor));
        state.rules.buildSpeedMultiplier = 0.001f;
        Stats s = run(null, false);
        Log.info("[PlansPrioritizerTest] affordable replace: first changes=@, flips=@", s.firstChanges, s.rotationFlips);
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges + " смен за " + frames + " кадров");
        assertTrue(s.rotationFlips <= 1, "юнит дёргается: " + s.rotationFlips + " разворотов");
    }

    /** Сама фича жива: узлы, которые можно строить, встают перед конвейерами в своём порядке и так и стоят. */
    @Test
    void buildableNodesGoFirstInOrder(){
        for(int x = 30; x < 34; x++) builder.plans.addLast(new BuildPlan(x, 33, 0, Blocks.conveyor));
        state.rules.buildSpeedMultiplier = 0.001f;
        run(null, false); //конвейеры уже «свои» для приоритизатора
        builder.core().items.add(Items.lead, 3000);
        BuildPlan n1 = new BuildPlan(30, 26, 0, Blocks.powerNode), n2 = new BuildPlan(32, 26, 0, Blocks.powerNode), n3 = new BuildPlan(34, 26, 0, Blocks.powerNode);
        builder.plans.addLast(n1);
        builder.plans.addLast(n2);
        builder.plans.addLast(n3);
        Stats s = run(null, false);
        Log.info("[PlansPrioritizerTest] buildable nodes: first changes=@, queue head=@,@,@", s.firstChanges,
            builder.plans.get(0).block.name, builder.plans.get(1).block.name, builder.plans.get(2).block.name);
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges);
        assertTrue(isNode(builder.plans.get(0)) && isNode(builder.plans.get(1)) && isNode(builder.plans.get(2)), "узлы не впереди");
    }

    /** Узел без свинца ждёт в хвосте, а когда свинец привезли - встаёт вперёд. */
    @Test
    void nodeJumpsAheadOnceAffordable(){
        queueConveyorsThenNodes();
        state.rules.buildSpeedMultiplier = 0.001f;
        run(null, false);
        assertFalse(isNode(builder.buildPlan()), "некупленный узел впереди");
        builder.core().items.add(Items.lead, 3000);
        Stats s = run(null, false);
        assertTrue(isNode(builder.buildPlan()), "узел не поднялся, когда стал по карману");
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges);
    }

    static boolean isNode(BuildPlan plan){
        return plan != null && plan.block == Blocks.powerNode;
    }

    /** Контроль: без приоритизатора та же очередь спокойна, а помощник строит. */
    @Test
    void baselineWithoutPrioritizer(){
        Core.settings.put("prioritizePlans", false);
        Unit h = helper();
        queueConveyorsThenFarNodes();
        state.rules.buildSpeedMultiplier = 0.001f;
        Stats s = run(h, true);
        Log.info("[PlansPrioritizerTest] baseline: first changes=@, flips=@, helper=@", s.firstChanges, s.rotationFlips, s.helperBuilding);
        assertTrue(s.firstChanges <= 2);
        assertTrue(s.helperBuilding > frames / 2);
    }

    // ───────────── приоритеты блоков 1..5 (BlockPriorities) ─────────────

    /** Чистая семантика приоритетов: старый приоритизатор выключен, чтобы новые планы не прыгали вперёд сами по себе. */
    void onlyBlockPriorities(){
        Core.settings.put("prioritizePlans", false);
    }

    void queueConveyors(){
        for(int x = 30; x < 34; x++) builder.plans.addLast(new BuildPlan(x, 33, 0, Blocks.conveyor));
    }

    /** Приоритет 1 по карману и в радиусе - встаёт вперёд; из двух равных - тот, что раньше в очереди; и так и стоит. */
    @Test
    void highPriorityGoesFirstInQueueOrder(){
        onlyBlockPriorities();
        BlockPriorities.set(Blocks.junction, 1);
        queueConveyors();
        BuildPlan j1 = new BuildPlan(30, 36, 0, Blocks.junction), j2 = new BuildPlan(32, 36, 0, Blocks.junction);
        builder.plans.addLast(j1);
        builder.plans.addLast(j2);
        state.rules.buildSpeedMultiplier = 0.001f;
        Stats s = run(null, false);
        Log.info("[PlansPrioritizerTest] prio 1: first=@ changes=@", builder.buildPlan().block.name, s.firstChanges);
        assertSame(j1, builder.buildPlan(), "впереди не первый из планов с приоритетом 1");
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges);
        assertTrue(s.rotationFlips <= 1, "юнит дёргается: " + s.rotationFlips);
    }

    /** Приоритет 5 уступает обычным: стены в начале очереди пропускают конвейер вперёд. */
    @Test
    void lowPriorityYieldsToNormal(){
        onlyBlockPriorities();
        BlockPriorities.set(Blocks.copperWall, 5);
        for(int x = 30; x < 34; x++) builder.plans.addLast(new BuildPlan(x, 36, 0, Blocks.copperWall));
        BuildPlan conveyor = new BuildPlan(30, 33, 0, Blocks.conveyor);
        builder.plans.addLast(conveyor);
        state.rules.buildSpeedMultiplier = 0.001f;
        Stats s = run(null, false);
        assertSame(conveyor, builder.buildPlan(), "приоритет 5 не уступил обычному");
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges);
    }

    /** Приоритет 1 не по карману (регенератору нужен свинец) - не дёргает очередь, помощник строит. Всё включено. */
    @Test
    void unaffordableHighPriorityDoesNotFlip(){
        BlockPriorities.set(Blocks.mender, 1);
        Unit h = helper();
        queueConveyors();
        for(int x = 30; x < 36; x += 2) builder.plans.addLast(new BuildPlan(x, 26, 0, Blocks.mender));
        state.rules.buildSpeedMultiplier = 0.001f;
        Stats s = run(h, true);
        Log.info("[PlansPrioritizerTest] prio unaffordable: changes=@ flips=@ helper=@", s.firstChanges, s.rotationFlips, s.helperBuilding);
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges);
        assertTrue(s.rotationFlips <= 1, "юнит дёргается: " + s.rotationFlips);
        assertTrue(s.helperBuilding > frames / 2, "помощник стоит - строил " + s.helperBuilding + " из " + frames);
    }

    /** Приоритет 1 вне радиуса стройки - то же: ждёт, не мешая. Помощник обновляется после игрока. */
    @Test
    void farHighPriorityDoesNotFlip(){
        BlockPriorities.set(Blocks.junction, 1);
        queueConveyors();
        for(int x = 30; x < 36; x += 2) builder.plans.addLast(new BuildPlan(x, 72, 0, Blocks.junction));
        Unit h = helper();
        state.rules.buildSpeedMultiplier = 0.001f;
        Stats s = run(h, false);
        Log.info("[PlansPrioritizerTest] prio far: changes=@ flips=@ helper=@", s.firstChanges, s.rotationFlips, s.helperBuilding);
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges);
        assertTrue(s.rotationFlips <= 1, "юнит дёргается: " + s.rotationFlips);
        assertTrue(s.helperBuilding > frames / 2, "помощник стоит - строил " + s.helperBuilding + " из " + frames);
    }

    /** Неисполнимый приоритет 1 ждёт в очереди, а как только привезли ресурс - встаёт вперёд. */
    @Test
    void highPriorityJumpsOnceAffordable(){
        onlyBlockPriorities();
        BlockPriorities.set(Blocks.mender, 1);
        queueConveyors();
        for(int x = 30; x < 36; x += 2) builder.plans.addLast(new BuildPlan(x, 26, 0, Blocks.mender));
        state.rules.buildSpeedMultiplier = 0.001f;
        run(null, false);
        assertNotSame(Blocks.mender, builder.buildPlan().block, "некупленный регенератор впереди");
        builder.core().items.add(Items.lead, 3000);
        builder.core().items.add(Items.silicon, 3000);
        Stats s = run(null, false);
        assertSame(Blocks.mender, builder.buildPlan().block, "регенератор не поднялся, когда стал по карману");
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges);
    }

    /** «Силовые узлы первыми» важнее любого приоритета, и два шага друг друга не перебивают. Всё включено. */
    @Test
    void powerNodesStayAheadOfPriorities(){
        BlockPriorities.set(Blocks.junction, 1);
        builder.core().items.add(Items.lead, 3000);
        queueConveyors();
        for(int x = 30; x < 34; x++) builder.plans.addLast(new BuildPlan(x, 36, 0, Blocks.junction));
        for(int x = 30; x < 36; x += 2) builder.plans.addLast(new BuildPlan(x, 26, 0, Blocks.powerNode));
        state.rules.buildSpeedMultiplier = 0.001f;
        Stats s = run(null, false);
        Log.info("[PlansPrioritizerTest] nodes vs prio: first=@ changes=@", builder.buildPlan().block.name, s.firstChanges);
        assertTrue(isNode(builder.buildPlan()), "впереди не узел");
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges);
    }

    /** Без «снос вперёд» приоритет блока снос не трогает: снос перекрёстка (приоритет 1) не обгоняет обычные стены. */
    @Test
    void breakingPlansIgnorePriority(){
        onlyBlockPriorities();
        Core.settings.put(PlansPrioritizer.BREAK_FIRST_KEY, false);
        BlockPriorities.set(Blocks.junction, 1);
        world.tile(32, 36).setBlock(Blocks.junction, Team.sharded, 0);
        for(int x = 30; x < 34; x++) builder.plans.addLast(new BuildPlan(x, 33, 0, Blocks.copperWall));
        builder.plans.addLast(new BuildPlan(32, 36));
        state.rules.buildSpeedMultiplier = 0.001f;
        run(null, false);
        assertFalse(builder.buildPlan().breaking, "снос с приоритетом блока 1 обогнал стены");
    }

    // ───────────── снос вперёд стройки (planBreakFirst) ─────────────

    /** Медная стена на клетке и план её сноса в конце очереди. */
    BuildPlan demolish(int x, int y){
        world.tile(x, y).setBlock(Blocks.copperWall, Team.sharded, 0);
        BuildPlan plan = new BuildPlan(x, y);
        builder.plans.addLast(plan);
        return plan;
    }

    /** Снос, поставленный после стройки, встаёт вперёд в том же порядке. Всё включено. */
    @Test
    void demolishGoesFirstInOrder(){
        queueConveyors();
        BuildPlan first = demolish(30, 36), second = demolish(32, 36);
        state.rules.buildSpeedMultiplier = 0.001f;
        Stats s = run(null, false);
        assertSame(first, builder.plans.get(0), "снос не впереди");
        assertSame(second, builder.plans.get(1), "порядок сноса нарушен");
        assertEquals(6, builder.plans.size);
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges);
        assertTrue(s.rotationFlips <= 1, "юнит дёргается: " + s.rotationFlips);
    }

    /** Пока не снесено всё, стройка не начинается (снос поднимают разом, а не по одному). */
    @Test
    void allDemolishedBeforeBuildingStarts(){
        queueConveyors();
        for(int x = 30; x < 36; x += 2) demolish(x, 36);
        Events.fire(Trigger.update);
        int frame = 0;
        for(; frame < 2000 && (world.build(30, 36) != null || world.build(32, 36) != null || world.build(34, 36) != null); frame++){
            Time.update();
            builder.update();
            if(world.build(30, 36) != null || world.build(32, 36) != null || world.build(34, 36) != null){
                for(int x = 30; x < 34; x++) assertNull(world.build(x, 33), "конвейер начат до конца сноса, кадр " + frame);
            }
            Events.fire(Trigger.update);
        }
        assertTrue(frame < 2000, "не снесли");
    }

    /** Снос вне радиуса ждёт на месте, очередь не скачет, помощник строит. */
    @Test
    void farDemolishDoesNotFlip(){
        queueConveyors();
        demolish(30, 72);
        Unit h = helper();
        state.rules.buildSpeedMultiplier = 0.001f;
        Stats s = run(h, false);
        assertFalse(builder.buildPlan().breaking, "далёкий снос впереди");
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges);
        assertTrue(s.helperBuilding > frames / 2, "помощник стоит - строил " + s.helperBuilding + " из " + frames);
    }

    /** Снос впереди и узлов, и приоритета 1, и они не меняются местами каждый кадр. */
    @Test
    void demolishBeatsNodesAndPriorities(){
        BlockPriorities.set(Blocks.junction, 1);
        builder.core().items.add(Items.lead, 3000);
        queueConveyors();
        for(int x = 30; x < 34; x++) builder.plans.addLast(new BuildPlan(x, 38, 0, Blocks.junction));
        for(int x = 30; x < 36; x += 2) builder.plans.addLast(new BuildPlan(x, 26, 0, Blocks.powerNode));
        BuildPlan breaking = demolish(30, 36);
        state.rules.buildSpeedMultiplier = 0.001f;
        Stats s = run(null, false);
        assertSame(breaking, builder.buildPlan(), "впереди не снос");
        assertTrue(isNode(builder.plans.get(1)), "за сносом не узел");
        assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges);
    }

    /** Выключенная настройка - очередь как была. */
    @Test
    void demolishFirstCanBeTurnedOff(){
        onlyBlockPriorities();
        Core.settings.put(PlansPrioritizer.BREAK_FIRST_KEY, false);
        queueConveyors();
        demolish(30, 36);
        state.rules.buildSpeedMultiplier = 0.001f;
        run(null, false);
        assertFalse(builder.buildPlan().breaking);
    }

    /** Перенос узла из-под линии: старый узел сносится после постройки нового, «снос вперёд» этот порядок не ломает. */
    @Test
    void lineRebuildDemolishKeepsItsPlace() throws Exception{
        builder.core().items.add(Items.lead, 3000);
        world.tile(32, 36).setBlock(Blocks.powerNode, Team.sharded, 0);
        //ровно то, что делает flushPlans для плана переноса: снос с отложенным конвейером в config
        BuildPlan marker = new BuildPlan(32, 36);
        marker.config = new BuildPlan(32, 36, 0, Blocks.conveyor);
        PlastaniumCrossings.flushed(marker);
        try{
            builder.plans.addLast(new BuildPlan(32, 36));
            builder.plans.addLast(new BuildPlan(32, 38, 0, Blocks.powerNode));
            state.rules.buildSpeedMultiplier = 0.001f;
            Stats s = run(null, false);
            assertFalse(builder.buildPlan().breaking, "старый узел сносится раньше нового");
            assertTrue(isNode(builder.buildPlan()), "впереди не новый узел");
            assertTrue(s.firstChanges <= 2, "первый план скачет: " + s.firstChanges);
        }finally{
            var pending = PlastaniumCrossings.class.getDeclaredField("pending");
            pending.setAccessible(true);
            ((arc.struct.Seq<?>)pending.get(null)).clear();
        }
    }
}
